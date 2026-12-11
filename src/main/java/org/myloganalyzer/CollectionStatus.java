package org.myloganalyzer;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
class CollectionStatus {
    private final WorkspaceData data;
    CollectionStatus(WorkspaceData data) { this.data=data; }

    List<Row> rows(List<WorkspaceData.Device> devices, boolean samples) {
        Instant now=Instant.now();
        Map<String, Stats> metrics=new HashMap<>();
        if (data.jdbc()!=null) {
            data.jdbc().query("""
                select e.target_id,e.source,count(*) filter(where e.received_at>=now()-interval '24 hours'),
                  coalesce(sum(octet_length(e.message)) filter(where e.received_at>=now()-interval '24 hours'),0),
                  max(e.received_at), count(*) filter(where e.received_at>=now()-interval '60 seconds')
                from mla.log_event e join mla.target t on t.id=e.target_id
                where not t.synthetic and t.archived_at is null
                group by e.target_id,e.source
                """, row -> {
                    var last=row.getObject(5,OffsetDateTime.class);
                    metrics.put(row.getString(1)+"~"+row.getString(2),
                        new Stats(row.getLong(3),row.getLong(4),last == null ? null : last.toInstant(),row.getLong(6)));
                });
        }
        if (samples) {
            for (var event:data.sampleEvents()) {
                Stats old=metrics.getOrDefault(event.key(),new Stats(0,0,null,0));
                Instant later=old.last()==null || old.last().isBefore(event.received()) ? event.received() : old.last();
                metrics.put(event.key(), new Stats(old.count()+1,old.bytes()+event.message().getBytes(java.nio.charset.StandardCharsets.UTF_8).length,
                    later,old.lines60()+(event.received().isAfter(now.minusSeconds(60)) ? 1 : 0)));
            }
        }
        var output=new ArrayList<Row>();
        for (var device:devices) {
            for (var input:device.sources()) {
                Stats m=metrics.getOrDefault(device.id()+"~"+input.code(),new Stats(0,0,null,0));
                String state;
                if (!device.enabled() || !input.enabled()) state="OFF";
                else if (m.last()==null) state="WAITING";
                else if (m.last().isBefore(now.minusSeconds(900))) state="CRITICAL";
                else if (m.last().isBefore(now.minusSeconds(300))) state="STALE";
                else state="RECEIVING";
                output.add(new Row(device,input,m.count(),WorkspaceData.size(m.bytes()),m.last()==null ? "—" : WorkspaceData.time(m.last()),
                    m.lines60()/60.0,state));
            }
        }
        output.sort(Comparator.comparingLong(Row::count).reversed());
        return List.copyOf(output);
    }

    record Stats(long count,long bytes,Instant last,long lines60) {}
    record Row(WorkspaceData.Device device,WorkspaceData.Source source,long count,String bytes,
               String last,double rate,String state) {}
}
