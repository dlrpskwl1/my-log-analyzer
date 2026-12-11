package org.myloganalyzer;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeMap;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class DashboardData {
    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("MM-dd HH:mm")
        .withZone(ZoneId.of("Asia/Seoul"));
    private final ObjectProvider<JdbcTemplate> jdbc;
    private final WorkspaceData workspace;
    private final View demo;
    private final JsonNode metrics;
    private final JsonNode demoAnalysis;

    DashboardData(ObjectProvider<JdbcTemplate> jdbc, ObjectMapper json, WorkspaceData workspace) throws IOException {
        this.jdbc = jdbc;
        this.workspace = workspace;
        List<Event> rows = new ArrayList<>();
        try (var input = new BufferedReader(new InputStreamReader(
                new ClassPathResource("demo/quick.ndjson").getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = input.readLine()) != null;) {
                JsonNode event = json.readTree(line);
                rows.add(new Event(OffsetDateTime.parse(event.path("timestamp").asText()).toInstant(),
                    event.path("host").asText(), event.path("severity").asText(), event.path("message").asText()));
            }
        }
        demo = summarize(rows);
        try (var stream = new ClassPathResource("demo/quick-metrics.json").getInputStream();
             var analysis = new ClassPathResource("demo/quick-analysis.json").getInputStream()) {
            metrics = json.readTree(stream);
            demoAnalysis = json.readTree(analysis);
        }
    }

    View view(boolean synthetic, boolean administrator) {
        View live = live(administrator);
        if (!synthetic) return live;
        View sample = summarize(workspace.sampleEvents().stream().filter(row -> workspace.samples().containsKey(row.target()))
            .map(row -> new Event(row.time(), row.host(), row.severity(), row.message())).toList());
        var trends = new TreeMap<String,Point>();
        for (Point point : java.util.stream.Stream.concat(live.trend().stream(),sample.trend().stream()).toList()) {
            trends.merge(point.label(),point,(a,b) -> new Point(a.label(),a.total()+b.total(),a.errors()+b.errors()));
        }
        var levels = new TreeMap<String,Long>();
        java.util.stream.Stream.concat(live.severity().stream(),sample.severity().stream())
            .forEach(item -> levels.merge(item.label(),item.count(),Long::sum));
        var rows = java.util.stream.Stream.concat(live.recent().stream(),sample.recent().stream())
            .sorted(java.util.Comparator.comparing(Event::time).reversed()).limit(30).toList();
        return new View(live.total()+sample.total(),live.errors()+sample.errors(),live.hosts()+sample.hosts(),
            List.copyOf(trends.values()),levels.entrySet().stream().map(e -> new Count(e.getKey(),e.getValue())).toList(),rows);
    }

    private View live(boolean administrator) {
        JdbcTemplate db = jdbc.getIfAvailable();
        if (db == null) {
            return new View(0, 0, 0, List.of(), List.of(), List.of());
        }
        var totals = db.queryForObject("""
            select count(*) as total, count(*) filter(where e.severity in ('ERROR','CRITICAL')) as errors,
              count(distinct e.target_id) as hosts
            from mla.log_event e join mla.target t on t.id=e.target_id
            where not t.synthetic and e.event_time between now() - interval '24 hours' and now()
            """, (rs, i) -> new long[]{rs.getLong(1), rs.getLong(2), rs.getLong(3)});
        var trend = db.query("""
            select date_bin(interval '15 minutes',e.event_time,'2000-01-01'::timestamptz) as bucket,
              count(*), count(*) filter(where e.severity in ('ERROR','CRITICAL'))
            from mla.log_event e join mla.target t on t.id=e.target_id
            where not t.synthetic and e.event_time between now() - interval '24 hours' and now()
            group by bucket order by bucket
            """, (rs, i) -> new Point(display(rs.getObject(1, OffsetDateTime.class).toInstant()), rs.getLong(2), rs.getLong(3)));
        var severity = db.query("""
            select e.severity,count(*) from mla.log_event e join mla.target t on t.id=e.target_id
            where not t.synthetic and e.event_time between now() - interval '24 hours' and now()
            group by e.severity order by e.severity
            """, (rs, i) -> new Count(rs.getString(1), rs.getLong(2)));
        List<Event> recent = administrator ? db.query("""
            select e.event_time,t.name,e.severity,e.message from mla.log_event e join mla.target t on t.id=e.target_id
            where not t.synthetic and e.event_time between now() - interval '24 hours' and now()
            order by e.event_time desc, e.id desc limit 30
            """, (rs, i) -> new Event(rs.getObject(1, OffsetDateTime.class).toInstant(), rs.getString(2),
                    rs.getString(3), rs.getString(4))) : List.of();
        return new View(totals[0],totals[1],totals[2],trend,severity,recent);
    }

    JsonNode metrics() { return metrics; }
    JsonNode demoAnalysis() { return demoAnalysis; }

    private static View summarize(List<Event> rows) {
        var severity = new TreeMap<String, Long>();
        var minutes = new TreeMap<Long, long[]>();
        for (var event : rows) {
            severity.merge(event.severity(), 1L, Long::sum);
            long minute = Math.floorDiv(event.time().getEpochSecond(), 900) * 900;
            long[] counts = minutes.computeIfAbsent(minute, key -> new long[2]);
            counts[0]++;
            if (event.severity().equals("ERROR") || event.severity().equals("CRITICAL")) {
                counts[1]++;
            }
        }
        var points = minutes.entrySet().stream().map(e -> new Point(display(Instant.ofEpochSecond(e.getKey())),
            e.getValue()[0], e.getValue()[1])).toList();
        var levels = severity.entrySet().stream().map(e -> new Count(e.getKey(), e.getValue())).toList();
        var recent = new ArrayList<>(rows.subList(Math.max(0, rows.size() - 30), rows.size()));
        Collections.reverse(recent);
        long errors = severity.getOrDefault("ERROR",0L) + severity.getOrDefault("CRITICAL",0L);
        return new View(rows.size(), errors, rows.stream().map(Event::host).distinct().count(), points, levels, List.copyOf(recent));
    }

    private static String display(Instant time) { return DISPLAY.format(time); }

    record View(long total, long errors, long hosts, List<Point> trend, List<Count> severity, List<Event> recent) {}
    record Point(String label, long total, long errors) {}
    record Count(String label, long count) {}
    record Event(Instant time, String host, String severity, String message) {
        public String displayedTime() { return display(time); }
    }
}
