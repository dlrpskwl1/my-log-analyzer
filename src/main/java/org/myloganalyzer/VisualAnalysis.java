package org.myloganalyzer;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Read-only aggregates for the two visual analysis tools:
 * heatmap = time bucket x severity, sources = severity mix per collection source.
 */
@RestController
@RequestMapping("/ops")
class VisualAnalysis {
    /** Newest events counted per request; matches the search/analysis scan limit. */
    static final int CAP = 20_000;
    /** Sources drawn individually before the remainder folds into one "기타" row. */
    static final int MAX_SOURCES = 12;
    /** Every window is split into 24 columns. */
    private static final Map<Integer,Integer> BUCKET_MINUTES = Map.of(6, 15, 24, 60, 72, 180);
    private static final DateTimeFormatter BUCKET = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(WorkspaceData.KST);
    private static final String SOURCE_KEY = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}~[a-z0-9][a-z0-9-]{0,39}";
    private static final List<String> LEVELS = WorkspaceData.LEVELS;

    private final WorkspaceData data;

    VisualAnalysis(WorkspaceData data) { this.data = data; }

    @GetMapping("/visual-summary")
    Map<String,Object> summary(@RequestParam String kind, @RequestParam(defaultValue = "24") int hours,
                               @RequestParam(defaultValue = "") String source, HttpServletRequest request) {
        if (!kind.equals("heatmap") && !kind.equals("sources")) throw new IllegalArgumentException("알 수 없는 분석 도구입니다");
        Integer minutes = BUCKET_MINUTES.get(hours);
        if (minutes == null) throw new IllegalArgumentException("기간은 6, 24, 72시간 중 하나를 선택하세요");
        boolean samples = DataMode.dummy(request);
        Map<String,String> labels = sourceLabels(samples);
        List<String> keys = selectedSource(source, labels);

        long bucket = minutes * 60L;
        long now = Instant.now().getEpochSecond();
        Instant to = Instant.ofEpochSecond(Math.floorDiv(now, bucket) * bucket + bucket);
        Instant from = to.minusSeconds(hours * 3600L);
        List<WorkspaceData.Event> events = data.search(from, to, keys, "", samples, CAP);
        boolean capped = events.size() >= CAP;
        if (events.size() > CAP) events = events.subList(0, CAP);

        var result = new LinkedHashMap<String,Object>();
        result.put("kind", kind);
        result.put("hours", hours);
        result.put("bucketMinutes", minutes);
        result.put("from", WorkspaceData.time(from));
        result.put("to", WorkspaceData.time(to));
        result.put("source", keys.isEmpty() ? "전체 수집원" : labels.get(keys.getFirst()));
        result.put("samples", samples);
        result.put("cap", CAP);
        result.put("counted", events.size());
        result.put("capped", capped);
        result.put("unknownSeverity", events.stream().filter(e -> !LEVELS.contains(e.severity())).count());
        result.put("levels", LEVELS);
        if (kind.equals("heatmap")) result.put("heatmap", heatmap(events, from, bucket, hours * 60 / minutes));
        else result.put("sources", sources(events, labels));
        return result;
    }

    /** Validates an optional "targetId~sourceCode" key against the sources visible in the current data mode. */
    static List<String> selectedSource(String source, Map<String,String> labels) {
        String key = source == null ? "" : source.strip();
        if (key.isEmpty()) return List.of();
        if (key.length() > 77 || !key.matches(SOURCE_KEY) || !labels.containsKey(key))
            throw new IllegalArgumentException("선택한 수집원을 찾을 수 없습니다");
        return List.of(key);
    }

    private Map<String,String> sourceLabels(boolean samples) {
        var labels = new HashMap<String,String>();
        for (var device : data.devices(samples))
            for (var input : device.sources()) labels.put(device.id() + "~" + input.code(), device.name() + " / " + input.label());
        return labels;
    }

    static Map<String,Object> heatmap(List<WorkspaceData.Event> events, Instant from, long bucketSeconds, int columns) {
        long[][] counts = new long[columns][LEVELS.size()];
        for (var event : events) {
            int level = LEVELS.indexOf(event.severity());
            long offset = Duration.between(from, event.time()).getSeconds();
            if (level < 0 || offset < 0) continue;
            long column = offset / bucketSeconds;
            if (column < columns) counts[(int) column][level]++;
        }
        List<String> buckets = new ArrayList<>(columns);
        for (int i = 0; i < columns; i++) buckets.add(BUCKET.format(from.plusSeconds(i * bucketSeconds)));
        return Map.of("buckets", buckets, "counts", counts);
    }

    static Map<String,Object> sources(List<WorkspaceData.Event> events, Map<String,String> labels) {
        Map<String,Tally> tallies = new HashMap<>();
        for (var event : events) {
            int level = LEVELS.indexOf(event.severity());
            if (level < 0) continue;
            tallies.computeIfAbsent(event.key(), key -> new Tally(
                labels.getOrDefault(key, event.host() + " / " + event.source()), new long[LEVELS.size()])).counts()[level]++;
        }
        List<Tally> ranked = tallies.values().stream()
            .sorted(Comparator.comparingLong(Tally::total).reversed().thenComparing(Tally::label)).toList();
        List<Map<String,Object>> rows = new ArrayList<>();
        ranked.stream().limit(MAX_SOURCES).forEach(tally -> rows.add(row(tally.label(), tally.counts(), false)));
        if (ranked.size() > MAX_SOURCES) {
            long[] rest = new long[LEVELS.size()];
            for (var tally : ranked.subList(MAX_SOURCES, ranked.size()))
                for (int i = 0; i < rest.length; i++) rest[i] += tally.counts()[i];
            rows.add(row("기타 " + (ranked.size() - MAX_SOURCES) + "개 수집원", rest, true));
        }
        return Map.of("rows", rows, "sourceCount", ranked.size());
    }

    private static Map<String,Object> row(String label, long[] counts, boolean other) {
        return Map.of("label", label, "counts", counts, "total", Arrays.stream(counts).sum(), "other", other);
    }

    private record Tally(String label, long[] counts) {
        long total() { return Arrays.stream(counts).sum(); }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String,String>> invalid(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(Map.of("error", error.getMessage() == null ? "잘못된 요청입니다" : error.getMessage()));
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    ResponseEntity<Map<String,String>> malformed() {
        return ResponseEntity.badRequest().body(Map.of("error", "조회 조건 형식이 올바르지 않습니다"));
    }
}
