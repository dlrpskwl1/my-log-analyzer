package org.myloganalyzer;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Saved report snapshots plus the narrative, severity and trend views derived from them.
 *
 * <p>Every number shown in a report view comes from the stored snapshot. Snapshots created before
 * trend storage existed (no {@code trend} object in {@code summary}) are shown with an explicit
 * "trend unavailable" state; their trend is never recomputed from current data, because the stored
 * totals may no longer match what is in the database now.</p>
 */
@Service
class WorkspaceReports {
    static final int TREND_VERSION = 2;
    static final String COMPLETE = "COMPLETE", PARTIAL = "PARTIAL", NOT_ELAPSED = "NOT_ELAPSED";
    /** Interpretation thresholds, also printed in the report so the reader can judge them. */
    static final double ERROR_WATCH_RATIO = 0.05, WARN_WATCH_RATIO = 0.20, PEAK_CONCENTRATION = 0.5;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(WorkspaceData.KST);
    private static final Map<String,String> LEVEL_NAMES = Map.of("DEBUG","진단","INFO","정상","WARN","주의",
        "ERROR","실패","CRITICAL","심각");

    private final WorkspaceData data;
    private final ObjectMapper json;
    private final Map<UUID, Report> memory = new ConcurrentHashMap<>();

    WorkspaceReports(WorkspaceData data,ObjectMapper json) {
        this.data=data; this.json=json;
    }

    Report create(ReportPeriod period, String title, ReportPeriod.Window range, boolean samples) {
        String name=title.strip();
        if (name.isEmpty() || name.length()>120) throw new IllegalArgumentException("Enter a title of up to 120 characters");
        Instant generated=Instant.now();
        Trend trend=measure(range.from(),range.to(),samples,generated);
        Report report = new Report(UUID.randomUUID(),period.name(),name,range.from(),range.to(),samples,
            trend.totals(),"DRAFT","",generated,trend);
        JdbcTemplate db=data.jdbc();
        if (db == null) memory.put(report.id(),report);
        else db.update("""
            insert into mla.saved_report(id,kind,title,period_start,period_end,include_samples,summary) values(?,?,?,?,?,?,?::jsonb)
            """,report.id(),report.kind(),report.title(),WorkspaceData.offset(report.from()),WorkspaceData.offset(report.to()),
            samples,json.writeValueAsString(summary(report.counts(),trend)));
        return report;
    }

    List<Report> list(boolean samples) {
        JdbcTemplate db=data.jdbc();
        if (db == null) return memory.values().stream().filter(r -> samples || !r.includesSamples())
            .sorted(Comparator.comparing(Report::created).reversed()).limit(100).toList();
        return db.query("select * from mla.saved_report where (? or not include_samples) order by created_at desc limit 100",
            this::map,samples);
    }

    Report get(UUID id, boolean samples) {
        JdbcTemplate db=data.jdbc();
        if(db==null) {
            Report item=memory.get(id);
            if(item==null || (!samples && item.includesSamples())) throw new IllegalArgumentException("Report not found in current data mode");
            return item;
        }
        return db.query("select * from mla.saved_report where id=? and (? or not include_samples)",this::map,id,samples)
            .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Report not found in current data mode"));
    }

    Report move(UUID id, String comment, boolean samples) {
        if(comment.length()>1000) throw new IllegalArgumentException("Comment limit is 1,000 characters");
        Report old=get(id,samples);
        String next=switch(old.stage()){
            case "DRAFT" -> "REVIEW";
            case "REVIEW" -> "APPROVED";
            default -> throw new IllegalArgumentException("The report is already approved");
        };
        Report updated=new Report(id,old.kind(),old.title(),old.from(),old.to(),old.includesSamples(),
            old.counts(),next,comment,old.created(),old.trend());
        JdbcTemplate db=data.jdbc();
        if (db==null) {
            if(!memory.replace(id,old,updated)) throw new IllegalArgumentException("Report changed; reload");
        } else if(db.update("update mla.saved_report set stage=?,comment=? where id=? and stage=?",next,comment,id,old.stage())!=1) {
            throw new IllegalArgumentException("Report changed; reload");
        }
        return updated;
    }

    List<Change> compare(Report before,Report after) {
        return WorkspaceData.LEVELS.stream().map(level -> {
            long a=before.counts().getOrDefault(level,0L),b=after.counts().getOrDefault(level,0L);
            return new Change(level,a,b,b-a);
        }).toList();
    }

    // ---------------------------------------------------------------- trend capture

    /** Chooses a KST-aligned bucket unit that keeps at most ~62 columns for any allowed period. */
    static String unitFor(Instant from,Instant to) {
        long hours=Duration.between(from,to).toHours();
        if (hours<=48) return "HOUR";
        if (hours<=62*24) return "DAY";
        if (hours<=190*24) return "WEEK";
        return "MONTH";
    }

    /** Half-open buckets [from,b1),[b1,b2)...[bn,to) whose inner boundaries are KST calendar boundaries. */
    static List<Instant[]> slices(Instant from,Instant to,String unit) {
        List<Instant[]> result=new ArrayList<>();
        ZonedDateTime start=from.atZone(WorkspaceData.KST);
        ZonedDateTime floor=switch(unit){
            case "HOUR" -> start.truncatedTo(ChronoUnit.HOURS);
            case "DAY" -> start.truncatedTo(ChronoUnit.DAYS);
            case "WEEK" -> start.truncatedTo(ChronoUnit.DAYS).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case "MONTH" -> start.truncatedTo(ChronoUnit.DAYS).withDayOfMonth(1);
            default -> throw new IllegalArgumentException("Unknown trend unit");
        };
        Instant left=from;
        ZonedDateTime cursor=floor;
        while (result.size()<400) {
            cursor=switch(unit){
                case "HOUR" -> cursor.plusHours(1);
                case "DAY" -> cursor.plusDays(1);
                case "WEEK" -> cursor.plusWeeks(1);
                default -> cursor.plusMonths(1);
            };
            Instant right=cursor.toInstant();
            if (!right.isBefore(to)) { result.add(new Instant[]{left,to}); break; }
            if (right.isAfter(left)) { result.add(new Instant[]{left,right}); left=right; }
        }
        return result;
    }

    private Trend measure(Instant from,Instant to,boolean samples,Instant generated) {
        String unit=unitFor(from,to);
        List<Instant[]> ranges=slices(from,to,unit);
        List<Map<String,Long>> counts=new ArrayList<>();
        for (int i=0;i<ranges.size();i++) counts.add(zeroCounts());
        Instant observedUntil=to.isBefore(generated)?to:generated;
        JdbcTemplate db=data.jdbc();
        if (db != null && from.isBefore(observedUntil)) {
            db.query("""
                select date_trunc('hour', e.event_time at time zone 'UTC') as slot,e.severity,count(*)
                from mla.log_event e join mla.target t on t.id=e.target_id
                where not t.synthetic and e.event_time>=? and e.event_time<? group by 1,2
                """, row -> {
                Instant slot=row.getObject(1,LocalDateTime.class).toInstant(ZoneOffset.UTC);
                add(counts,ranges,slot.isBefore(from)?from:slot,row.getString(2),row.getLong(3));
            },WorkspaceData.offset(from),WorkspaceData.offset(observedUntil));
        }
        if (samples) data.sampleEvents().stream()
            .filter(e -> data.samples().containsKey(e.target()) && !e.time().isBefore(from) && e.time().isBefore(observedUntil))
            .forEach(e -> add(counts,ranges,e.time(),e.severity(),1L));
        List<Bucket> buckets=new ArrayList<>();
        for (int i=0;i<ranges.size();i++) {
            Instant a=ranges.get(i)[0],b=ranges.get(i)[1];
            String status=!b.isAfter(generated)?COMPLETE:a.isBefore(generated)?PARTIAL:NOT_ELAPSED;
            buckets.add(new Bucket(a,b,status,counts.get(i)));
        }
        return new Trend(TREND_VERSION,unit,generated,List.copyOf(buckets));
    }

    private static void add(List<Map<String,Long>> counts,List<Instant[]> ranges,Instant at,String level,long amount) {
        if (!WorkspaceData.LEVELS.contains(level)) return;
        int low=0,high=ranges.size()-1;
        while (low<high) {
            int mid=(low+high+1)>>>1;
            if (ranges.get(mid)[0].isAfter(at)) high=mid-1; else low=mid;
        }
        counts.get(low).merge(level,amount,Long::sum);
    }

    private static Map<String,Long> zeroCounts() {
        var map=new LinkedHashMap<String,Long>();
        WorkspaceData.LEVELS.forEach(level -> map.put(level,0L));
        return map;
    }

    private static Map<String,Object> summary(Map<String,Long> counts,Trend trend) {
        var root=new LinkedHashMap<String,Object>(counts);
        var buckets=new ArrayList<Map<String,Object>>();
        for (Bucket bucket:trend.buckets()) {
            var item=new LinkedHashMap<String,Object>();
            item.put("from",bucket.from().toString());
            item.put("to",bucket.to().toString());
            item.put("status",bucket.status());
            item.put("counts",bucket.counts());
            buckets.add(item);
        }
        var stored=new LinkedHashMap<String,Object>();
        stored.put("version",trend.version());
        stored.put("unit",trend.unit());
        stored.put("generatedAt",trend.generated().toString());
        stored.put("buckets",buckets);
        root.put("trend",stored);
        return root;
    }

    /** Reads a stored trend; returns null for legacy snapshots or anything that does not validate. */
    private static Trend readTrend(JsonNode node,Instant from,Instant to) {
        if (node==null || !node.isObject() || node.path("version").asInt()!=TREND_VERSION || !node.path("buckets").isArray()) return null;
        try {
            String unit=node.path("unit").asText();
            if (!List.of("HOUR","DAY","WEEK","MONTH").contains(unit)) return null;
            Instant generated=Instant.parse(node.path("generatedAt").asText());
            List<Bucket> buckets=new ArrayList<>();
            Instant expected=from;
            for (JsonNode item:node.path("buckets")) {
                Instant a=Instant.parse(item.path("from").asText()),b=Instant.parse(item.path("to").asText());
                String status=item.path("status").asText();
                if (!a.equals(expected) || !b.isAfter(a) || !List.of(COMPLETE,PARTIAL,NOT_ELAPSED).contains(status)) return null;
                var counts=new LinkedHashMap<String,Long>();
                for (String level:WorkspaceData.LEVELS) {
                    long value=item.path("counts").path(level).asLong();
                    if (value<0) return null;
                    counts.put(level,value);
                }
                buckets.add(new Bucket(a,b,status,counts));
                expected=b;
            }
            if (buckets.isEmpty() || !expected.equals(to)) return null;
            return new Trend(TREND_VERSION,unit,generated,List.copyOf(buckets));
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private Report map(java.sql.ResultSet row,int i) throws java.sql.SQLException {
        JsonNode stored=json.readTree(row.getString("summary"));
        var counts=new LinkedHashMap<String,Long>();
        WorkspaceData.LEVELS.forEach(level -> counts.put(level,stored.path(level).asLong()));
        Instant from=row.getObject("period_start",OffsetDateTime.class).toInstant();
        Instant to=row.getObject("period_end",OffsetDateTime.class).toInstant();
        return new Report(row.getObject("id",UUID.class),row.getString("kind"),row.getString("title"),
            from,to,row.getBoolean("include_samples"),counts,row.getString("stage"),row.getString("comment"),
            row.getObject("created_at",OffsetDateTime.class).toInstant(),readTrend(stored.path("trend"),from,to));
    }

    // ---------------------------------------------------------------- narrative

    Detail detail(Report report) { return detail(report,0L); }

    /** @param sharedMax when positive, the trend chart uses this y maximum so two reports can be compared visually. */
    Detail detail(Report report,long sharedMax) {
        Map<String,Long> counts=report.counts();
        long total=sum(counts);
        double hours=Duration.between(report.from(),report.to()).toMinutes()/60.0;
        long errors=counts.getOrDefault("ERROR",0L)+counts.getOrDefault("CRITICAL",0L);
        long critical=counts.getOrDefault("CRITICAL",0L), warn=counts.getOrDefault("WARN",0L);
        List<Share> shares=shares(counts,total);
        Assessment assessment=assess(counts,total);

        List<String> findings=new ArrayList<>(), actions=new ArrayList<>(), notes=new ArrayList<>();
        String period=range(report.from(),report.to());
        if (total==0) {
            findings.add("보고 기간("+period+")에 저장된 이벤트가 없습니다.");
            actions.add("Targets와 Connection Status에서 수집 대상 등록, 토큰, 마지막 수신 시각을 확인한 뒤 기간을 다시 지정하세요.");
        } else {
            findings.add("보고 기간("+period+", "+duration(hours)+") 동안 이벤트 "+number(total)+"건이 저장되었습니다. 일평균 환산 "
                +rate(total,hours)+"건입니다.");
            findings.add("ERROR·CRITICAL은 "+number(errors)+"건으로 전체의 "+percent(errors,total)+"이고, WARN은 "
                +number(warn)+"건("+percent(warn,total)+")입니다.");
            if (critical>0) {
                findings.add("CRITICAL "+number(critical)+"건이 기록되었습니다. 서비스 중단이나 데이터 손상 가능성이 있는 수준으로 분류된 이벤트입니다.");
                actions.add("상세검색에서 기간을 "+period+"로, 심각도를 CRITICAL로 지정해 원문을 확인하고 원인과 조치 결과를 결재 코멘트에 기록하세요.");
            }
            if (critical==0 && errors>0 && (double)errors/total>=ERROR_WATCH_RATIO)
                actions.add("상세검색에서 ERROR 원문을 메시지 그룹화로 묶어 반복 원인을 확인하세요.");
            if ((double)warn/total>=WARN_WATCH_RATIO)
                actions.add("WARN 비중이 "+percent(warn,total)+"입니다. 임계치 경고가 반복되는 수집원을 확인하고 기준값 조정 또는 용량 조치를 검토하세요.");
        }

        Chart chart=null;
        List<TrendRow> rows=List.of();
        String trendState;
        Trend trend=report.trend();
        if (trend==null) {
            trendState="이 보고서는 시간대별 추이 저장 기능 이전에 생성되었거나 저장된 추이 데이터를 검증할 수 없어 기간 내 추이를 표시하지 않습니다. "
                +"심각도 합계는 생성 당시 저장된 값입니다. 현재 데이터로 추이를 재구성하지 않습니다.";
            actions.add("기간 내 추이가 필요하면 같은 기간으로 새 보고서를 생성하세요. 새 보고서는 생성 시점의 현재 데이터를 기준으로 하므로 이 보고서의 합계와 다를 수 있습니다.");
        } else {
            trendState=unitName(trend.unit())+" 단위 "+trend.buckets().size()+"개 구간 · 보고서 생성 시점("
                +STAMP.format(trend.generated())+" KST)에 저장된 집계";
            rows=trend.buckets().stream().map(b -> new TrendRow(label(b,trend.unit()),range(b.from(),b.to()),b.status(),
                statusName(b.status()),b.counts(),sum(b.counts()))).toList();
            chart=chart(trend,sharedMax);
            interpretTrend(trend,findings,actions,notes);
        }
        if (report.includesSamples())
            notes.add("이 보고서에는 더미데이터(합성 로그)가 포함되어 있습니다. 운영 판단 근거로 사용하지 마세요.");
        notes.add("판정 기준: CRITICAL 1건 이상이면 '위험', ERROR·CRITICAL 비중 "+(int)(ERROR_WATCH_RATIO*100)+"% 이상 또는 WARN 비중 "
            +(int)(WARN_WATCH_RATIO*100)+"% 이상이면 '주의', 그 외 '안정', 이벤트가 없으면 '데이터 없음'입니다. 이 기준은 도구의 해석 규칙이며 서비스 수준 목표를 대체하지 않습니다.");
        notes.add("이 보고서는 저장된 스냅샷만 사용합니다. 보고 기간 이전의 추이나 다른 보고서의 값은 추정하지 않습니다.");
        if (actions.isEmpty())
            actions.add("기준을 넘는 지표가 없습니다. 현 수집 범위를 유지하고 다음 주기 보고서와 비교해 변화를 확인하세요.");
        return new Detail(report,kindName(report.kind()),stageName(report.stage()),period,duration(hours),
            STAMP.format(report.created())+" KST",total,errors,shares,assessment,findings,actions,notes,
            trend!=null,trendState,chart,rows);
    }

    private static void interpretTrend(Trend trend,List<String> findings,List<String> actions,List<String> notes) {
        List<Bucket> observed=trend.buckets().stream().filter(b -> !NOT_ELAPSED.equals(b.status())).toList();
        long pending=trend.buckets().size()-observed.size();
        if (pending>0) {
            notes.add("보고서 생성 시점에 아직 경과하지 않은 구간 "+pending+"개는 추이 해석에서 제외했습니다.");
            actions.add("보고 기간이 끝난 뒤 같은 기간으로 보고서를 다시 생성하면 전체 구간이 반영됩니다.");
        }
        if (observed.stream().anyMatch(b -> PARTIAL.equals(b.status())))
            notes.add("생성 시점에 진행 중이던 구간은 '부분'으로 표시되며 그 구간의 건수는 생성 시점까지의 값입니다.");
        boolean uneven=trend.buckets().stream().map(b -> Duration.between(b.from(),b.to())).distinct().count()>1;
        if (uneven) notes.add("구간 길이가 서로 다릅니다(달력 경계 또는 사용자 지정 시작·종료 시각). 구간 간 건수를 비교할 때 길이를 함께 고려하세요.");
        if (observed.isEmpty()) return;
        long total=observed.stream().mapToLong(b -> sum(b.counts())).sum();
        if (total==0) return;
        String unit=trend.unit();
        Bucket busiest=observed.stream().max(Comparator.comparingLong(b -> sum(b.counts()))).orElseThrow();
        findings.add("이벤트가 가장 많은 구간은 "+label(busiest,unit)+"("+range(busiest.from(),busiest.to())+")으로 "
            +number(sum(busiest.counts()))+"건, 관측 구간 전체의 "+percent(sum(busiest.counts()),total)+"입니다.");
        long errors=observed.stream().mapToLong(WorkspaceReports::errors).sum();
        if (errors>0) {
            Bucket peak=observed.stream().max(Comparator.comparingLong(WorkspaceReports::errors)).orElseThrow();
            long peakErrors=errors(peak);
            findings.add("ERROR·CRITICAL이 가장 많은 구간은 "+label(peak,unit)+"으로 "+number(peakErrors)+"건("
                +percent(peakErrors,errors)+")입니다.");
            if (observed.size()>1 && errors>=3 && (double)peakErrors/errors>=PEAK_CONCENTRATION)
                actions.add("오류의 절반 이상이 "+range(peak.from(),peak.to())+"에 집중되었습니다. 이상 구간·버스트 비교 도구로 같은 시간대의 장비와 수집원을 확인하세요.");
        }
        long empty=observed.stream().filter(b -> sum(b.counts())==0).count();
        if (empty>0) {
            findings.add("관측 구간 "+observed.size()+"개 중 "+empty+"개 구간에는 이벤트가 없습니다.");
            actions.add("이벤트가 없는 구간이 실제 무활동인지 수집 중단인지 Connection Status와 수집기 로그로 확인하세요.");
        }
        if (observed.size()>=4) {
            int half=observed.size()/2;
            long early=observed.subList(0,half).stream().mapToLong(WorkspaceReports::errors).sum();
            long late=observed.subList(observed.size()-half,observed.size()).stream().mapToLong(WorkspaceReports::errors).sum();
            String head=observed.size()%2==0?"전반 "+half+"개 구간":"앞 "+half+"개 구간";
            String tail=observed.size()%2==0?"후반 "+half+"개 구간":"뒤 "+half+"개 구간";
            if (late>=early+3 && late>=early*1.5) {
                findings.add("보고 기간 안에서 ERROR·CRITICAL이 "+head+" "+number(early)+"건에서 "+tail+" "+number(late)+"건으로 증가했습니다.");
                actions.add("기간 후반의 변경·배포·작업 이력과 오류 증가 시점을 대조하세요.");
            } else if (early>=late+3 && early>=late*1.5) {
                findings.add("보고 기간 안에서 ERROR·CRITICAL이 "+head+" "+number(early)+"건에서 "+tail+" "+number(late)+"건으로 감소했습니다.");
            } else if (errors>0) {
                findings.add("보고 기간 안에서 ERROR·CRITICAL의 전후반 차이는 뚜렷하지 않습니다("+head+" "+number(early)+"건, "+tail+" "+number(late)+"건).");
            }
        }
    }

    Comparison comparison(Report base,Report other) {
        long max=0;
        for (Report report:List.of(base,other)) if (report.trend()!=null)
            for (Bucket bucket:report.trend().buckets()) max=Math.max(max,sum(bucket.counts()));
        Detail a=detail(base,Math.max(1,max)), b=detail(other,Math.max(1,max));
        double hoursA=Duration.between(base.from(),base.to()).toMinutes()/60.0, hoursB=Duration.between(other.from(),other.to()).toMinutes()/60.0;
        long top=1;
        for (String level:WorkspaceData.LEVELS) top=Math.max(top,Math.max(base.counts().getOrDefault(level,0L),other.counts().getOrDefault(level,0L)));
        List<Delta> deltas=new ArrayList<>();
        for (String level:WorkspaceData.LEVELS) {
            long before=base.counts().getOrDefault(level,0L), after=other.counts().getOrDefault(level,0L);
            deltas.add(new Delta(level,LEVEL_NAMES.get(level),before,after,after-before,change(before,after),
                rate(before,hoursA),rate(after,hoursB),fixed(perDay(after,hoursB)-perDay(before,hoursA)),
                fixed(before*100.0/top),fixed(after*100.0/top)));
        }
        long totalA=a.total(), totalB=b.total();
        List<String> findings=new ArrayList<>(), notes=new ArrayList<>();
        boolean chronological=!other.from().isBefore(base.from());
        String order=base.from().equals(other.from())?"두 보고서는 같은 시점에 시작합니다."
            :chronological?"기준 보고서가 앞선 기간입니다.":"비교 보고서가 앞선 기간입니다(기준이 더 최근).";
        findings.add("기준 보고서는 "+a.period()+"("+a.duration()+"), 비교 보고서는 "+b.period()+"("+b.duration()+")입니다. 기간 시작 기준으로 "+order);
        findings.add("전체 이벤트는 "+number(totalA)+"건에서 "+number(totalB)+"건으로 "+signed(totalB-totalA)+"건("+change(totalA,totalB)
            +") 변했고, 일평균 환산으로는 "+rate(totalA,hoursA)+"건에서 "+rate(totalB,hoursB)+"건입니다.");
        findings.add("ERROR·CRITICAL은 "+number(a.errors())+"건에서 "+number(b.errors())+"건으로 "+signed(b.errors()-a.errors())+"건("
            +change(a.errors(),b.errors())+") 변했습니다.");
        findings.add("판정은 기준 '"+a.assessment().label()+"', 비교 '"+b.assessment().label()+"'입니다.");
        long critA=base.counts().getOrDefault("CRITICAL",0L), critB=other.counts().getOrDefault("CRITICAL",0L);
        List<String> actions=new ArrayList<>();
        if (critB>critA) actions.add("비교 보고서에서 CRITICAL이 "+signed(critB-critA)+"건 늘었습니다. 비교 기간의 CRITICAL 원문을 우선 검토하세요.");
        if (perDay(b.errors(),hoursB)>perDay(a.errors(),hoursA)*1.5 && b.errors()-a.errors()>=3)
            actions.add("일평균 오류가 50% 이상 늘었습니다. 두 기간 사이의 변경 이력과 새로 등록·중지된 수집원을 확인하세요.");
        if (actions.isEmpty()) actions.add("심각도 증가 기준을 넘는 변화가 없습니다. 다음 주기 보고서와 계속 비교하세요.");
        if (Math.abs(hoursA-hoursB)>0.01)
            notes.add("두 보고서의 기간 길이가 다릅니다. 건수 차이는 발생률 차이와 같지 않으므로 일평균 환산 값을 함께 보세요.");
        if (base.from().isBefore(other.to()) && other.from().isBefore(base.to()))
            notes.add("두 보고 기간이 겹칩니다. 겹치는 구간의 이벤트는 양쪽 합계에 모두 포함됩니다.");
        if (base.id().equals(other.id())) notes.add("같은 보고서를 선택했습니다.");
        if (base.includesSamples()!=other.includesSamples())
            notes.add("한쪽 보고서만 더미데이터를 포함합니다. 데이터 구성이 달라 직접 비교에 한계가 있습니다.");
        else if (base.includesSamples()) notes.add("두 보고서 모두 더미데이터를 포함합니다. 운영 판단 근거로 사용하지 마세요.");
        if (!a.trendAvailable() || !b.trendAvailable())
            notes.add("추이가 저장되지 않은 보고서가 있어 해당 쪽은 합계만 비교합니다. 추이를 추정해 채우지 않습니다.");
        else notes.add("두 추이 차트는 같은 세로축 최댓값("+number(max)+"건)을 사용합니다.");
        notes.add("두 보고서는 각자 생성 시점의 스냅샷입니다. 두 기간 사이 또는 이전의 추이는 저장된 값이 없으므로 표시하지 않습니다.");
        return new Comparison(a,b,deltas,findings,actions,notes,chronological);
    }

    // ---------------------------------------------------------------- presentation helpers

    private static Assessment assess(Map<String,Long> counts,long total) {
        if (total==0) return new Assessment("NO_DATA","데이터 없음","보고 기간에 저장된 이벤트가 없습니다.");
        long critical=counts.getOrDefault("CRITICAL",0L), errors=critical+counts.getOrDefault("ERROR",0L), warn=counts.getOrDefault("WARN",0L);
        if (critical>0) return new Assessment("ALERT","위험","CRITICAL "+number(critical)+"건이 기록되었습니다.");
        if ((double)errors/total>=ERROR_WATCH_RATIO) return new Assessment("WATCH","주의","ERROR 비중 "+percent(errors,total)+"가 기준 "
            +(int)(ERROR_WATCH_RATIO*100)+"% 이상입니다.");
        if ((double)warn/total>=WARN_WATCH_RATIO) return new Assessment("WATCH","주의","WARN 비중 "+percent(warn,total)+"가 기준 "
            +(int)(WARN_WATCH_RATIO*100)+"% 이상입니다.");
        return new Assessment("STABLE","안정","CRITICAL이 없고 ERROR·WARN 비중이 기준 미만입니다.");
    }

    private static List<Share> shares(Map<String,Long> counts,long total) {
        List<Share> result=new ArrayList<>();
        double x=0;
        for (String level:WorkspaceData.LEVELS) {
            long count=counts.getOrDefault(level,0L);
            double width=total==0?0:count*100.0/total;
            result.add(new Share(level,LEVEL_NAMES.get(level),count,total==0?"—":percent(count,total),fixed(x),fixed(width)));
            x+=width;
        }
        return result;
    }

    /** Stacked-column geometry in a 640×220 viewBox; values are preformatted for SVG attributes. */
    private static Chart chart(Trend trend,long sharedMax) {
        final double left=44,right=8,top=10,bottom=34,width=640,height=220;
        double plotW=width-left-right, plotH=height-top-bottom;
        long max=sharedMax>0?sharedMax:trend.buckets().stream().mapToLong(b -> sum(b.counts())).max().orElse(0);
        long scale=niceCeiling(Math.max(1,max));
        int n=trend.buckets().size();
        double slot=plotW/n, gap=Math.min(6,slot*0.25), barW=Math.max(1,slot-gap);
        int every=Math.max(1,(int)Math.ceil(n/12.0));
        List<Column> columns=new ArrayList<>();
        for (int i=0;i<n;i++) {
            Bucket bucket=trend.buckets().get(i);
            double x=left+i*slot+gap/2, base=top+plotH;
            List<Segment> segments=new ArrayList<>();
            for (String level:WorkspaceData.LEVELS) {
                long count=bucket.counts().getOrDefault(level,0L);
                if (count==0) continue;
                double h=count*plotH/scale;
                double drawn=segments.isEmpty()?h:Math.max(0.5,h-1);   // 1px surface gap between stacked fills
                base-=h;
                segments.add(new Segment(level,fixed(base+(h-drawn)),fixed(drawn)));
            }
            String tip=label(bucket,trend.unit())+" · "+range(bucket.from(),bucket.to())+" · "+statusName(bucket.status())+" · 합계 "
                +number(sum(bucket.counts()))+WorkspaceData.LEVELS.stream().map(l -> " · "+l+" "+bucket.counts().getOrDefault(l,0L)).reduce("",String::concat);
            columns.add(new Column(fixed(x),fixed(barW),fixed(x+barW/2),i%every==0?shortLabel(bucket,trend.unit()):"",
                bucket.status(),NOT_ELAPSED.equals(bucket.status()),fixed(top),fixed(plotH),segments,tip));
        }
        List<Tick> ticks=new ArrayList<>();
        for (int i=0;i<=4;i++) {
            long value=scale*i/4;
            ticks.add(new Tick(fixed(top+plotH-plotH*i/4),number(value)));
        }
        return new Chart(fixed(left),fixed(left-6),fixed(width-right),fixed(top+plotH),fixed(height-12),ticks,columns,
            unitName(trend.unit()),number(scale));
    }

    private static long niceCeiling(long value) {
        long magnitude=1;
        while (magnitude*10<=value) magnitude*=10;
        for (long step:new long[]{1,2,4,5,10}) if (step*magnitude>=value) return Math.max(4,step*magnitude);
        return Math.max(4,10*magnitude);
    }

    private static long errors(Bucket bucket) {
        return bucket.counts().getOrDefault("ERROR",0L)+bucket.counts().getOrDefault("CRITICAL",0L);
    }
    private static long sum(Map<String,Long> counts) {
        return WorkspaceData.LEVELS.stream().mapToLong(level -> counts.getOrDefault(level,0L)).sum();
    }
    static String range(Instant from,Instant to) { return STAMP.format(from)+" ~ "+STAMP.format(to)+" KST"; }
    private static String label(Bucket bucket,String unit) {
        ZonedDateTime at=bucket.from().atZone(WorkspaceData.KST);
        return switch(unit){
            case "HOUR" -> at.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
            case "DAY" -> at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
            case "WEEK" -> at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))+" 주";
            default -> at.format(DateTimeFormatter.ofPattern("yyyy-MM"));
        };
    }
    private static String shortLabel(Bucket bucket,String unit) {
        ZonedDateTime at=bucket.from().atZone(WorkspaceData.KST);
        return switch(unit){
            case "HOUR" -> at.format(DateTimeFormatter.ofPattern("HH시"));
            case "DAY", "WEEK" -> at.format(DateTimeFormatter.ofPattern("MM-dd"));
            default -> at.format(DateTimeFormatter.ofPattern("yy-MM"));
        };
    }
    private static String unitName(String unit) {
        return switch(unit){case "HOUR" -> "시간"; case "DAY" -> "일"; case "WEEK" -> "주(월요일 시작)"; default -> "월";};
    }
    static String kindName(String kind) {
        return switch(kind){case "DAILY" -> "일간"; case "WEEKLY" -> "주간"; case "MONTHLY" -> "월간"; case "QUARTERLY" -> "분기";
            case "YEARLY" -> "연간"; case "CUSTOM" -> "비주기"; default -> kind;};
    }
    static String stageName(String stage) {
        return switch(stage){case "DRAFT" -> "초안"; case "REVIEW" -> "검토"; case "APPROVED" -> "승인"; default -> stage;};
    }
    private static String statusName(String status) {
        return switch(status){case COMPLETE -> "완료"; case PARTIAL -> "부분(생성 시점까지)"; default -> "미경과";};
    }
    private static String duration(double hours) {
        if (hours>=24 && Math.abs(hours/24-Math.rint(hours/24))<1e-9) return (long)Math.rint(hours/24)+"일";
        if (hours>=24) return String.format(Locale.ROOT,"%.1f일",hours/24);
        return String.format(Locale.ROOT,hours==Math.rint(hours)?"%.0f시간":"%.1f시간",hours);
    }
    private static double perDay(long count,double hours) { return hours<=0?0:count*24.0/hours; }
    private static String rate(long count,double hours) { return String.format(Locale.ROOT,"%,.1f",perDay(count,hours)); }
    static String number(long value) { return String.format(Locale.ROOT,"%,d",value); }
    private static String signed(long value) { return (value>0?"+":"")+number(value); }
    private static String percent(long part,long whole) {
        return whole==0?"—":String.format(Locale.ROOT,"%.1f%%",part*100.0/whole);
    }
    private static String change(long before,long after) {
        if (before==0) return after==0?"변화 없음":"기준 0건 · 비율 산출 불가";
        return String.format(Locale.ROOT,"%+.1f%%",(after-before)*100.0/before);
    }
    private static String fixed(double value) { return String.format(Locale.ROOT,"%.1f",value); }

    record Report(UUID id,String kind,String title,Instant from,Instant to,boolean includesSamples,Map<String,Long> counts,
                  String stage,String comment,Instant created,Trend trend) {}
    record Trend(int version,String unit,Instant generated,List<Bucket> buckets) {
        Map<String,Long> totals() {
            var totals=zeroCounts();
            buckets.forEach(b -> b.counts().forEach((level,count) -> totals.merge(level,count,Long::sum)));
            return totals;
        }
    }
    record Bucket(Instant from,Instant to,String status,Map<String,Long> counts) {}
    record Change(String severity,long before,long after,long delta) {}

    record Assessment(String code,String label,String reason) {}
    record Share(String level,String name,long count,String percent,String x,String width) {}
    record TrendRow(String label,String range,String status,String statusName,Map<String,Long> counts,long total) {}
    record Segment(String level,String y,String height) {}
    record Column(String x,String width,String center,String label,String status,boolean pending,String top,String plotHeight,
                  List<Segment> segments,String tooltip) {}
    record Tick(String y,String label) {}
    record Chart(String left,String tickX,String right,String baseline,String labelY,List<Tick> ticks,List<Column> columns,String unit,String max) {}
    record Detail(Report report,String kindName,String stageName,String period,String duration,String created,long total,long errors,
                  List<Share> shares,Assessment assessment,List<String> findings,List<String> actions,List<String> notes,
                  boolean trendAvailable,String trendState,Chart chart,List<TrendRow> rows) {}
    record Delta(String level,String name,long before,long after,long delta,String change,String beforeRate,String afterRate,
                 String rateDelta,String beforeWidth,String afterWidth) {}
    record Comparison(Detail before,Detail after,List<Delta> deltas,List<String> findings,List<String> actions,List<String> notes,
                      boolean chronological) {}
}
