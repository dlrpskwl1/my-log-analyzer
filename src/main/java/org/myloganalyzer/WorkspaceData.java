package org.myloganalyzer;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class WorkspaceData {
    static final List<String> LEVELS = List.of("DEBUG", "INFO", "WARN", "ERROR", "CRITICAL");
    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(KST);
    private static final List<String> NAMES = List.of("edge", "dns", "firewall", "api", "worker", "database",
        "cache", "gateway", "storage", "hypervisor", "mail", "identity", "batch", "backup", "metrics");
    private static final List<String> TEXT = List.of("request completed in", "DNS upstream timeout for zone",
        "disk queue depth exceeded", "backup completed in", "TLS session established in",
        "database pool saturation at", "scheduler job finished in", "packet ticket dropped at",
        "replica lag above threshold", "configuration reload returned code", "token validation expired at",
        "volume allocator queue is", "health probe returned status", "startup check completed in");
    private final ObjectProvider<JdbcTemplate> database;
    private final Map<UUID, Device> samples = new ConcurrentHashMap<>();
    private final List<Event> seed;
    private final Instant sampleAnchor;
    private final Map<String, String> sampleGroups = new ConcurrentHashMap<>();

    WorkspaceData(ObjectProvider<JdbcTemplate> database) {
        this.database = database;
        var rows = new ArrayList<Event>();
        sampleAnchor = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        Instant base = sampleAnchor.minusSeconds(3 * 3600);
        for (int index = 0; index < NAMES.size(); index++) {
            String label = NAMES.get(index) + "-lab";
            UUID id = UUID.nameUUIDFromBytes(label.getBytes(StandardCharsets.UTF_8));
            String network = index < 3 ? "DMZ" : index < 9 ? "Services" : "Management";
            String group = index < 3 ? "Network" : index < 9 ? "Application" : "Infrastructure";
            var inputs = List.of(new Source("access", "Access", "/var/log/service", "access.log*", "\\d{8}", "AUTO", true),
                new Source("system", "System", "/var/log", "messages*", "\\d{8}", "SYSLOG", index != 14));
            samples.put(id, new Device(id, label, label + ".example.test", "192.0.2." + (20 + index),
                network, group, true, true, inputs));
            for (int channel = 0; channel < inputs.size(); channel++) {
                for (int event = 0; event < 64; event++) {
                    int delta = (int)(event * (10_800L - index * 70L) / 63);
                    if (index == 13) delta -= 1_500;
                    if (index == 14) delta -= 3_600;
                    int cycle = (event + 3 * index + channel) % 28;
                    String severity = cycle == 0 ? "CRITICAL" : cycle < 4 ? "ERROR" : cycle < 9 ? "WARN" : cycle == 27 ? "DEBUG" : "INFO";
                    Instant at = base.plusSeconds(Math.max(0, delta));
                    Source source = inputs.get(channel);
                    rows.add(new Event(1_000_000_000_000L + index * 128L + channel * 64L + event,
                        id, source.code(), label, at, at, severity,
                        TEXT.get((event + index + channel * 3) % TEXT.size()) + " " + (35 + (event * 127) % 995), true));
                }
            }
        }
        seed = List.copyOf(rows);
    }

    JdbcTemplate jdbc() { return database.getIfAvailable(); }

    List<Device> devices(boolean includeSamples) {
        List<Device> result = new ArrayList<>();
        JdbcTemplate db = jdbc();
        if (db != null) {
            Map<UUID,List<Source>> sources = new LinkedHashMap<>();
            db.query("""
                select target_id,source,label,log_path,file_glob,rotation_regex,log_format,enabled
                from mla.target_source where log_format<>'REMOVED' order by source
                """, row -> {
                UUID id = row.getObject(1, UUID.class);
                String code = row.getString(2);
                String label = row.getString(3);
                sources.computeIfAbsent(id, key -> new ArrayList<>()).add(new Source(code,label.isBlank()?code:label,
                    row.getString(4), row.getString(5), row.getString(6), row.getString(7), row.getBoolean(8)));
            });
            result.addAll(db.query("""
                select id,name,host,ip_address,network_group,device_group,enabled
                from mla.target where not synthetic and archived_at is null order by name
                """, (row, i) -> {
                UUID id = row.getObject(1, UUID.class);
                String hostname=row.getString(3);
                String ip=row.getString(4);
                if(ip.isBlank() && hostname.matches("\\d{1,3}(?:\\.\\d{1,3}){3}")) ip=hostname;
                return new Device(id,row.getString(2),hostname,ip,row.getString(5),
                    row.getString(6),row.getBoolean(7),false,List.copyOf(sources.getOrDefault(id,List.of())));
            }));
        }
        if (includeSamples) result.addAll(samples.values().stream().sorted(Comparator.comparing(Device::name)).toList());
        return result;
    }

    List<Event> search(Instant from, Instant to, List<String> keys, String severity, boolean withSamples, int scanLimit) {
        JdbcTemplate db = jdbc();
        ArrayList<Event> events = new ArrayList<>();
        if (db != null) {
            List<Object> args = new ArrayList<>();
            String criteria = scope("e.event_time",from,to,keys,severity,args);
            args.add(scanLimit);
            events.addAll(db.query("""
                select e.id,t.id,e.source,t.name,e.event_time,e.received_at,e.severity,e.message
                from mla.log_event e join mla.target t on t.id=e.target_id
                where not t.synthetic
                """ + criteria + " order by e.event_time desc,e.id desc limit ?", WorkspaceData::event,args.toArray()));
        }
        if (withSamples) {
            events.addAll(sampleEvents().stream().filter(e -> samples.containsKey(e.target()) && !e.time().isBefore(from) && e.time().isBefore(to)
                && (keys.isEmpty() || keys.contains(e.key())) && (severity.isBlank() || severity.equals(e.severity()))).toList());
        }
        events.sort(Comparator.comparing(Event::time).thenComparingLong(Event::id).reversed());
        return events;
    }

    List<Event> live(UUID target, String source, long after, boolean includeSamples) {
        Device demo = samples.get(target);
        if (demo != null && includeSamples) {
            Source input = demo.sources().stream().filter(s -> s.code().equals(source) && s.enabled()).findFirst().orElse(null);
            if (input == null || !demo.enabled()) return List.of();
            Instant now = Instant.now();
            long id = 3_000_000_000_000L + now.getEpochSecond()/5;
            return after < id ? List.of(new Event(id,target,source,demo.name(),now,now,
                id % 18 == 0 ? "WARN" : "INFO",TEXT.get((int)(id % TEXT.size()))+" "+(id % 186),true)) : List.of();
        }
        JdbcTemplate db = jdbc();
        if (db == null) return List.of();
        return db.query("""
            select * from (
              select e.id,t.id as target_id,e.source,t.name,e.event_time,e.received_at,e.severity,e.message
              from mla.log_event e join mla.target t on t.id=e.target_id
              where not t.synthetic and e.target_id=? and e.source=? and e.id>?
              order by e.id desc limit 60
            ) newest order by id
            """, WorkspaceData::event,target,source,after);
    }

    Map<String,Long> counts(Instant from, Instant to, boolean includeSamples) {
        var counts = new LinkedHashMap<String,Long>();
        LEVELS.forEach(level -> counts.put(level,0L));
        JdbcTemplate db = jdbc();
        if (db != null) {
            db.query("""
                select e.severity,count(*) from mla.log_event e join mla.target t on t.id=e.target_id
                where not t.synthetic and e.event_time>=? and e.event_time<? group by e.severity
                """, r -> {counts.put(r.getString(1),r.getLong(2));},offset(from),offset(to));
        }
        if (includeSamples) sampleEvents().stream().filter(e -> samples.containsKey(e.target()) && !e.time().isBefore(from) && e.time().isBefore(to))
            .forEach(e -> counts.merge(e.severity(),1L,Long::sum));
        return counts;
    }

    private static String scope(String timestamp, Instant from, Instant to, List<String> keys,
                                String severity, List<Object> args) {
        StringBuilder sql = new StringBuilder(" and ").append(timestamp).append(">=? and ").append(timestamp).append("<?");
        args.add(offset(from)); args.add(offset(to));
        if (!severity.isBlank()) { sql.append(" and e.severity=?"); args.add(severity); }
        if (!keys.isEmpty()) {
            sql.append(" and (t.id::text || '~' || e.source) in (")
               .append(String.join(",",java.util.Collections.nCopies(keys.size(),"?"))).append(")");
            args.addAll(keys);
        }
        return sql.toString();
    }

    private static Event event(java.sql.ResultSet row,int i) throws java.sql.SQLException {
        return new Event(row.getLong(1),row.getObject(2,UUID.class),row.getString(3),row.getString(4),
            row.getObject(5,OffsetDateTime.class).toInstant(), row.getObject(6,OffsetDateTime.class).toInstant(),
            row.getString(7),row.getString(8),false);
    }
    static OffsetDateTime offset(Instant time) {return time.atOffset(java.time.ZoneOffset.UTC);}
    static String time(Instant time) {return TIME.format(time);}
    static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1_048_576) return String.format(Locale.ROOT,"%.1f KB",bytes/1024.0);
        if (bytes < 1_073_741_824) return String.format(Locale.ROOT,"%.1f MB",bytes/1048576.0);
        return String.format(Locale.ROOT,"%.1f GB",bytes/1073741824.0);
    }

    Map<UUID,Device> samples() {return samples;}
    List<Event> sampleEvents() {
        var elapsed=java.time.Duration.between(sampleAnchor,Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES));
        return seed.stream().map(e -> new Event(e.id(),e.target(),e.source(),e.host(),
            e.time().plus(elapsed),e.received().plus(elapsed),e.severity(),e.message(),true)).toList();
    }
    Map<String,String> sampleGroups() {return sampleGroups;}

    record Device(UUID id,String name,String host,String ip,String network,String group,boolean enabled,
                  boolean synthetic,List<Source> sources) {}
    record Source(String code,String label,String path,String glob,String rotation,String format,boolean enabled) {}
    record Event(long id,UUID target,String source,String host,Instant time,Instant received,String severity,
                 String message,boolean synthetic) {
        public String key() {return target+"~"+source;}
        public String displayedTime() {return WorkspaceData.time(time);}
    }
}
