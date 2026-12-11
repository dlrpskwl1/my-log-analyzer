package org.myloganalyzer;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnProperty(name = "mla.collector.enabled", havingValue = "true")
class CollectorControls {
    static final String DEFAULT_SOURCE = "gitlab-access";
    private final JdbcTemplate db;

    CollectorControls(JdbcTemplate db) {
        this.db = db;
    }

    List<Target> list(boolean synthetic) {
        var sources = db.query("""
            select s.target_id,s.source,s.enabled from mla.target_source s join mla.target t on t.id=s.target_id
            where t.archived_at is null and t.synthetic=? order by s.source
            """, (row, i) -> Map.entry(row.getObject("target_id", UUID.class),
                new Source(row.getString("source"),row.getBoolean("enabled"))), synthetic);
        return db.query("""
            select t.id,t.name,t.host,t.enabled,max(e.received_at),count(e.id) from mla.target t
            left join mla.log_event e on e.target_id=t.id
            where t.archived_at is null and t.synthetic=? group by t.id order by t.created_at desc
            """, (row, i) -> {
                UUID id = row.getObject(1, UUID.class);
                return new Target(id, row.getString(2), row.getString(3), row.getBoolean(4),
                    row.getObject(5, OffsetDateTime.class), row.getLong(6),
                    sources.stream().filter(s -> s.getKey().equals(id)).map(Map.Entry::getValue).toList());
            }, synthetic);
    }

    boolean setTarget(UUID target, boolean enabled) {
        return db.update("update mla.target set enabled=? where id=? and archived_at is null", enabled,target) == 1;
    }

    boolean setSource(UUID target, String source, boolean enabled) {
        return db.update("""
            update mla.target_source s set enabled=? from mla.target t
            where s.target_id=t.id and t.id=? and s.source=? and t.archived_at is null
            """, enabled, target, source) == 1;
    }

    boolean archive(UUID target) {
        return db.update("update mla.target set enabled=false,archived_at=now() where id=? and archived_at is null", target) == 1;
    }

    record Source(String name, boolean enabled) {}
    record Target(UUID id, String name, String host, boolean enabled, OffsetDateTime lastReceived,
                  long eventCount, List<Source> sources) {}
}
