package org.myloganalyzer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.csv.CSVFormat;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Controller
@ConditionalOnProperty(name = "mla.collector.enabled", havingValue = "true")
class CollectorController {
    private static final int MAX_BYTES = 4_194_304;
    private static final int MAX_EVENTS = 10_000;
    private static final Pattern SENSITIVE = Pattern.compile(
        "(?i)(bearer\\s+|[\"']?(?:password|passwd|api[_-]?key|token|authorization)[\"']?\\s*[:=]\\s*)"
            + "(?:\"[^\"\\r\\n]*\"|'[^'\\r\\n]*'|[^\\s,;}]+)");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern HTTP_REQUEST_QUERY = Pattern.compile(
        "(\"(?:GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS|CONNECT|TRACE) [^\\s\"?]+)"
            + "\\?[^\\s\"]*( HTTP/\\d(?:\\.\\d)?\")");
    private static final Pattern QUOTED_URL_QUERY = Pattern.compile("(\"https?://[^\\s\"?]+)\\?[^\\s\"]*(\")");
    private static final Pattern ERROR_TEXT = Pattern.compile("(?i)\\b(error|fatal|exception)\\b");
    private static final Pattern SYSLOG = Pattern.compile("^<(\\d{1,3})>(?:1 (\\S+) )?(.*)$");
    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final AnalysisJobs analysis;
    private final CollectorControls controls;

    CollectorController(JdbcTemplate db, ObjectMapper json, AnalysisJobs analysis, CollectorControls controls) {
        this.db = db;
        this.json = json;
        this.analysis = analysis;
        this.controls = controls;
    }

    @GetMapping("/collector")
    String collection(@RequestParam(defaultValue = "") String query,
                      @RequestParam(defaultValue = "false") boolean synthetic, Model model) {
        populateTargets(model, synthetic);
        String filter = query.length() > 120 ? query.substring(0, 120) : query;
        model.addAttribute("query", filter);
        model.addAttribute("synthetic", synthetic);
        model.addAttribute("events", recent(filter, synthetic));
        model.addAttribute("analysis", analysis.current(synthetic));
        return "collector";
    }

    void populateTargets(Model model, boolean synthetic) {
        model.addAttribute("targets", controls.list(synthetic));
    }

    @PostMapping("/collector/targets/{target}/state")
    String targetState(@PathVariable UUID target, @RequestParam boolean enabled) {
        if (!controls.setTarget(target, enabled)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return "redirect:/console/collection/targets#view-status";
    }

    @PostMapping("/collector/targets/{target}/sources/{source}/state")
    String sourceState(@PathVariable UUID target, @PathVariable String source, @RequestParam boolean enabled) {
        if (!controls.setSource(target, source, enabled)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return "redirect:/console/collection/targets#view-status";
    }

    @PostMapping("/collector/targets/{target}/archive")
    String archiveTarget(@PathVariable UUID target) {
        if (!controls.archive(target)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return "redirect:/console/collection/targets#view-status";
    }

    private List<Event> recent(String filter, boolean synthetic) {
        return db.query("""
            select e.event_time, t.name, e.severity, e.message from mla.log_event e
            join mla.target t on t.id = e.target_id
            where t.synthetic = ? and (strpos(lower(e.message), lower(?)) > 0 or ? = '')
            order by e.event_time desc, e.id desc limit 100
            """, (rs, row) -> new Event(rs.getObject("event_time", OffsetDateTime.class),
                rs.getString("name"), rs.getString("severity"), rs.getString("message")), synthetic, filter, filter);
    }

    @GetMapping("/collector/logs.csv")
    ResponseEntity<String> exportLogs(@RequestParam(defaultValue = "") String query,
                                      @RequestParam(defaultValue = "false") boolean synthetic) {
        String filter = query.length() > 120 ? query.substring(0, 120) : query;
        StringBuilder csv = new StringBuilder("Timestamp (UTC),Target,Severity,Message\r\n");
        for (Event event : recent(filter, synthetic)) {
            csv.append(csvCell(event.time().toString())).append(',').append(csvCell(event.target())).append(',')
                .append(csvCell(event.severity())).append(',').append(csvCell(event.message())).append("\r\n");
        }
        return download("myla-recent-logs.csv", "text", "csv", csv.toString());
    }

    @GetMapping("/collector/analysis.md")
    ResponseEntity<String> exportAnalysis(@RequestParam(defaultValue = "false") boolean synthetic) {
        AnalysisJobs.Result result = analysis.current(synthetic);
        if (result.data() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        StringBuilder report = new StringBuilder("# MY Log Analyzer\n\n")
            .append(synthetic ? "Data set: Synthetic test\n\n" : "Data set: Live logs\n\n")
            .append("Analyzed events: ").append(result.data().path("eventCount").asInt()).append("\n\n")
            .append("| Minute (UTC) | Events | Errors | Methods |\n|---|---:|---:|---|\n");
        for (JsonNode anomaly : result.data().path("anomalies")) {
            List<String> methods = new ArrayList<>();
            anomaly.path("methods").forEach(method -> methods.add(method.asText()));
            report.append("| ").append(anomaly.path("minute").asText()).append(" | ")
                .append(anomaly.path("events").asInt()).append(" | ").append(anomaly.path("errors").asInt())
                .append(" | ").append(String.join(", ", methods)).append(" |\n");
        }
        return download("myla-analysis.md", "text", "markdown", report.toString());
    }

    private static ResponseEntity<String> download(String name, String type, String subtype, String body) {
        return ResponseEntity.ok().contentType(new MediaType(type, subtype, StandardCharsets.UTF_8))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
            .body(body);
    }

    static String csvCell(String value) {
        String stripped = value.stripLeading();
        if (!stripped.isEmpty() && "=+-@".indexOf(stripped.charAt(0)) >= 0) {
            value = "'" + value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    @PostMapping("/collector/targets")
    String register(@RequestParam String name, @RequestParam String host,
                    @RequestParam(defaultValue = "false") boolean synthetic, Model model) {
        name = name.trim();
        host = host.trim();
        if (!name.matches("[\\p{L}\\p{N}_. -]{1,80}") || !host.matches("[A-Za-z0-9][A-Za-z0-9.:_-]{0,252}")) {
            model.addAttribute("error", "Enter a target name and a hostname or IP address.");
            return collection("", synthetic, model);
        }
        UUID id = UUID.randomUUID();
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random.generateSeed(32));
        try {
            db.update("insert into mla.target(id,name,host,token_hash,synthetic) values (?,?,?,?,?)",
                id, name, host, digest(token), synthetic);
        } catch (DuplicateKeyException error) {
            model.addAttribute("error", "A target with this name already exists.");
            return collection("", synthetic, model);
        }
        model.addAttribute("createdId", id);
        model.addAttribute("createdToken", token);
        return collection("", synthetic, model);
    }

    @PostMapping("/collector/analysis")
    String runAnalysis(@RequestParam(defaultValue = "false") boolean synthetic) {
        analysis.submit(synthetic);
        return synthetic ? "redirect:/collector?synthetic=true" : "redirect:/collector";
    }

    @PostMapping("/collector/upload")
    String upload(@RequestParam UUID target, @RequestParam String format, @RequestParam MultipartFile file,
                  @RequestParam(defaultValue = "false") boolean synthetic, Model model) throws IOException {
        Boolean authorized = db.queryForObject("select exists(select from mla.target where id=? and synthetic=?)",
            Boolean.class, target, synthetic);
        if (!Boolean.TRUE.equals(authorized)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        int accepted = store(target, decodeUpload(new String(file.getBytes(), StandardCharsets.UTF_8), format));
        model.addAttribute("notice", "Imported " + accepted + " events.");
        return collection("", synthetic, model);
    }

    @PostMapping("/api/v1/ingest/{target}")
    @ResponseBody
    ResponseEntity<Map<String, Integer>> ingest(@PathVariable UUID target,
            @RequestParam(name = "source", defaultValue = CollectorControls.DEFAULT_SOURCE) String source,
            @RequestHeader(value = "Authorization", defaultValue = "") String authorization,
            HttpServletRequest request) throws IOException {
        if (!authorization.matches("Bearer [A-Za-z0-9_-]{43}")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        List<byte[]> keys = db.query("select token_hash from mla.target where id=?", (rs, row) -> rs.getBytes(1), target);
        if (keys.isEmpty() || !MessageDigest.isEqual(keys.getFirst(), digest(authorization.substring(7)))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        byte[] bytes = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        List<Map<String, String>> events = decodeBatch(new String(bytes, StandardCharsets.UTF_8));
        int accepted = db.update("""
            insert into mla.log_event(target_id,source,event_time,severity,message)
            select ?, ?, (event->>'timestamp')::timestamptz, event->>'severity', event->>'message'
            from jsonb_array_elements(?::jsonb) event
            where exists (select 1 from mla.target t join mla.target_source s on s.target_id=t.id
                          where t.id=? and t.enabled and t.archived_at is null and s.source=? and s.enabled)
            """, target, source, json.writeValueAsString(events), target, source);
        return ResponseEntity.accepted().body(Map.of("accepted", accepted));
    }

    private int store(UUID target, List<Map<String, String>> events) {
        return db.update("""
            insert into mla.log_event(target_id,event_time,severity,message)
            select ?, (event->>'timestamp')::timestamptz, event->>'severity', event->>'message'
            from jsonb_array_elements(?::jsonb) event
            """, target, json.writeValueAsString(events));
    }

    List<Map<String, String>> decodeUpload(String body, String format) {
        String text = body.replaceFirst("^\uFEFF", "").strip();
        List<Map<String, String>> events = new ArrayList<>();
        try {
            switch (format) {
                case "ndjson", "gitlab" -> { return decodeBatch(text); }
                case "json" -> {
                    JsonNode root = json.readTree(text);
                    if (root != null && root.isArray()) {
                        root.forEach(node -> addEvent(events, node));
                    } else {
                        addEvent(events, root);
                    }
                }
                case "csv" -> {
                    try (var rows = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true)
                            .setIgnoreHeaderCase(true).get().parse(new java.io.StringReader(text))) {
                        for (var row : rows) {
                            var node = json.createObjectNode();
                            for (String column : List.of("timestamp", "severity", "message")) {
                                if (row.isSet(column)) {
                                    node.put(column, row.get(column));
                                }
                            }
                            addEvent(events, node);
                        }
                    }
                }
                case "syslog" -> text.lines().filter(line -> !line.isBlank()).forEach(line -> {
                    var node = json.createObjectNode();
                    var parts = SYSLOG.matcher(line);
                    if (parts.matches()) {
                        int priority = Integer.parseInt(parts.group(1)) % 8;
                        node.put("severity", priority <= 2 ? "CRITICAL" : priority == 3 ? "ERROR"
                            : priority == 4 ? "WARN" : priority == 7 ? "DEBUG" : "INFO");
                        node.put("timestamp", parts.group(2));
                        node.put("message", parts.group(3));
                    } else {
                        node.put("message", line);
                    }
                    addEvent(events, node);
                });
                default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        } catch (IOException | java.io.UncheckedIOException | tools.jackson.core.JacksonException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (events.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return events;
    }

    List<Map<String, String>> decodeBatch(String body) {
        List<Map<String, String>> events = new ArrayList<>();
        String text = body.strip();
        try {
            if (text.startsWith("[")) {
                for (JsonNode record : json.readTree(text)) {
                    addEvent(events, record);
                }
            } else {
                text.lines().filter(line -> !line.isBlank()).forEach(line -> addEvent(events, json.readTree(line)));
            }
        } catch (tools.jackson.core.JacksonException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (events.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return events;
    }

    private void addEvent(List<Map<String, String>> events, JsonNode node) {
        if (events.size() >= MAX_EVENTS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        if (node == null || !node.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String message = node.path("message").asText("");
        if (message.isBlank()) {
            message = node.path("log").asText("");
        }
        if (message.isBlank()) {
            message = node.path("msg").asText("");
        }
        if (message.isBlank() && node.hasNonNull("method") && node.hasNonNull("path")) {
            message = node.path("method").asText() + " " + node.path("path").asText().split("\\?", 2)[0];
        }
        if (message.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        message = mask(message);
        String level = node.path("severity").asText(node.path("level").asText("")).toUpperCase(Locale.ROOT);
        String severity = switch (level) {
            case "ERROR", "ERR" -> "ERROR";
            case "CRITICAL", "FATAL", "ALERT", "EMERG" -> "CRITICAL";
            case "WARN", "WARNING" -> "WARN";
            case "DEBUG", "TRACE" -> "DEBUG";
            default -> ERROR_TEXT.matcher(message).find() ? "ERROR" : "INFO";
        };
        events.add(Map.of("timestamp", eventTime(node).toString(), "severity", severity, "message", message));
    }

    static String mask(String message) {
        String requestMasked = HTTP_REQUEST_QUERY.matcher(message).replaceAll("$1?[redacted]$2");
        String urlMasked = QUOTED_URL_QUERY.matcher(requestMasked).replaceAll("$1?[redacted]$2");
        String masked = EMAIL.matcher(SENSITIVE.matcher(urlMasked).replaceAll("$1[redacted]")).replaceAll("[email]");
        return masked.substring(0, Math.min(masked.length(), 4096)).replace("\u0000", "");
    }

    private static OffsetDateTime eventTime(JsonNode node) {
        JsonNode value = node.path("timestamp");
        if (value.isMissingNode()) {
            value = node.path("date");
        }
        try {
            return value.isNumber() ? Instant.ofEpochSecond(value.asLong()).atOffset(ZoneOffset.UTC)
                : OffsetDateTime.parse(value.asText());
        } catch (java.time.DateTimeException error) {
            return OffsetDateTime.now(ZoneOffset.UTC);
        }
    }

    static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Void> requestError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).build();
    }

    record Event(OffsetDateTime time, String target, String severity, String message) {}
}
