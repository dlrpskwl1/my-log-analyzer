package org.myloganalyzer;

import com.google.re2j.Pattern;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.commons.csv.CSVFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.ModelAndView;

@RestController
@RequestMapping("/ops")
class WorkspaceOperations {
    private final WorkspaceData data;
    private final WorkspaceReports reports;
    private static final SecureRandom RANDOM = new SecureRandom();

    WorkspaceOperations(WorkspaceData data,WorkspaceReports reports) {
        this.data=data; this.reports=reports;
    }

    @PostMapping("/search")
    Object search(@RequestBody Query q,HttpServletRequest request) {
        List<WorkspaceData.Event> rows=select(q,DataMode.dummy(request));
        return Map.of("matched",rows.size(),"scanLimit",20000,"rows",rows.stream().limit(500).toList());
    }

    @PostMapping("/search.csv")
    ResponseEntity<String> export(@RequestBody Query q,HttpServletRequest request) {
        StringBuilder text=new StringBuilder("Date (KST),Target,Source,Severity,Message,Dataset\r\n");
        for(var row:select(q,DataMode.dummy(request))) {
            text.append(String.join(",",List.of(row.displayedTime(),row.host(),row.source(),row.severity(),row.message(),
                row.synthetic()?"Synthetic":"Live").stream().map(CollectorController::csvCell).toList())).append("\r\n");
        }
        return attachment("myla-search.csv","text/csv",text.toString());
    }

    @PostMapping("/live")
    Object live(@RequestBody List<Cursor> cursors,HttpServletRequest request) {
        if (cursors.size()>4) throw new IllegalArgumentException("Select at most four sources");
        var batches=new ArrayList<Object>();
        for(Cursor cursor:cursors) {
            sourceCode(cursor.source());
            batches.add(data.live(cursor.target(),cursor.source(),Math.max(0,cursor.after()),DataMode.dummy(request)));
        }
        return batches;
    }

    @PostMapping("/analyse")
    Object analyze(@RequestBody Query q,HttpServletRequest request) {
        return WorkspaceAnalysis.analyze(select(q,DataMode.dummy(request)),q.tool());
    }

    @PostMapping("/analyse/file")
    Object analyzeFile(@RequestParam MultipartFile file,@RequestParam(defaultValue="BURST") String tool) throws java.io.IOException {
        if (file.isEmpty() || file.getSize()>2_097_152) throw new IllegalArgumentException("Upload a text or CSV file up to 2 MB");
        String filename=file.getOriginalFilename()==null?"":file.getOriginalFilename().toLowerCase(java.util.Locale.ROOT);
        List<WorkspaceData.Event> rows=new ArrayList<>();
        String content=new String(file.getBytes(),StandardCharsets.UTF_8).replaceFirst("^\uFEFF","");
        Instant start=Instant.now().minusSeconds(3600);
        UUID id=UUID.randomUUID();
        if (filename.endsWith(".csv")) {
            try(var csv=CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setIgnoreHeaderCase(true).get()
                    .parse(new java.io.StringReader(content))) {
                if(!csv.getHeaderMap().containsKey("message")) throw new IllegalArgumentException("CSV requires a message header");
                for(var line:csv) {
                    if(rows.size()>=5000) break;
                    rows.add(uploaded(id,rows.size(),start,line.get("message"),line.isSet("timestamp")?line.get("timestamp"):"",
                        line.isSet("severity")?line.get("severity"):""));
                }
            } catch(java.io.UncheckedIOException error) {
                throw new IllegalArgumentException("Invalid CSV");
            }
        } else if (filename.endsWith(".txt") || filename.endsWith(".log")) {
            for(String line:content.lines().filter(line -> !line.isBlank()).limit(5000).toList()) {
                rows.add(uploaded(id,rows.size(),start,line,"",""));
            }
        } else throw new IllegalArgumentException("Choose .txt, .log or .csv");
        return WorkspaceAnalysis.analyze(rows,tool);
    }

    private WorkspaceData.Event uploaded(UUID id,int index,Instant start,String message,String stamp,String severity) {
        Instant time=start.plusSeconds(index);
        if(!stamp.isBlank()) {
            try {time=Instant.parse(stamp);} catch(java.time.DateTimeException error) {
                throw new IllegalArgumentException("CSV timestamps must use ISO-8601 with an offset");
            }
        }
        String level=severity.toUpperCase(java.util.Locale.ROOT);
        if(!WorkspaceData.LEVELS.contains(level)) {
            String upper=message.toUpperCase(java.util.Locale.ROOT);
            level=upper.contains("FATAL") || upper.contains("CRITICAL") ? "CRITICAL" :
                  upper.contains("ERROR") ? "ERROR" : upper.contains("WARN") ? "WARN" : "INFO";
        }
        return new WorkspaceData.Event(index,id,"upload","External file",time,time,level,CollectorController.mask(message),false);
    }

    @GetMapping("/reports")
    Object reports(HttpServletRequest request) { return reports.list(DataMode.dummy(request)); }

    @PostMapping("/reports")
    Object createReport(@RequestBody CreateReport form,HttpServletRequest request) {
        ReportPeriod period=ReportPeriod.valueOf(form.kind());
        ReportPeriod.Window range=period==ReportPeriod.CUSTOM ? reportWindow(form.from(),form.to()) :
            period.calendar(form.anchor()==null || form.anchor().isBlank() ? LocalDate.now(WorkspaceData.KST) : LocalDate.parse(form.anchor()));
        return reports.create(period,form.title(),range,DataMode.dummy(request));
    }

    @PostMapping("/reports/{id}/advance")
    Object advance(@PathVariable UUID id,@RequestBody Approval approval,HttpServletRequest request) {
        return reports.move(id,approval.comment()==null?"":approval.comment(),DataMode.dummy(request));
    }

    @GetMapping("/reports/compare")
    Object compare(@RequestParam UUID before,@RequestParam UUID after,HttpServletRequest request) {
        boolean samples=DataMode.dummy(request);
        return reports.compare(reports.get(before,samples),reports.get(after,samples));
    }

    @GetMapping("/reports/{id}/detail")
    Object reportDetail(@PathVariable UUID id,HttpServletRequest request) {
        return reports.detail(reports.get(id,DataMode.dummy(request)));
    }

    @GetMapping("/reports/comparison")
    Object comparison(@RequestParam UUID before,@RequestParam UUID after,HttpServletRequest request) {
        boolean samples=DataMode.dummy(request);
        return reports.comparison(reports.get(before,samples),reports.get(after,samples));
    }

    /** Printable A4 narrative for one saved report (templates/report-detail.html, all values escaped by th:text). */
    @GetMapping("/reports/{id}/view")
    ModelAndView reportView(@PathVariable UUID id,HttpServletRequest request) {
        var view=new ModelAndView("report-detail");
        view.addObject("mode","report");
        view.addObject("detail",reports.detail(reports.get(id,DataMode.dummy(request))));
        view.addObject("levels",WorkspaceData.LEVELS);
        view.addObject("contextPath",request.getContextPath());
        return view;
    }

    /** Printable A4 side-by-side comparison of two saved reports. */
    @GetMapping("/reports/compare/view")
    ModelAndView comparisonView(@RequestParam UUID before,@RequestParam UUID after,HttpServletRequest request) {
        boolean samples=DataMode.dummy(request);
        var view=new ModelAndView("report-detail");
        view.addObject("mode","comparison");
        view.addObject("comparison",reports.comparison(reports.get(before,samples),reports.get(after,samples)));
        view.addObject("levels",WorkspaceData.LEVELS);
        view.addObject("contextPath",request.getContextPath());
        return view;
    }

    @GetMapping("/reports/{id}.md")
    ResponseEntity<String> reportFile(@PathVariable UUID id,HttpServletRequest request) {
        var detail=reports.detail(reports.get(id,DataMode.dummy(request)));
        var report=detail.report();
        StringBuilder out=new StringBuilder("# MY Log Analyzer\n\n")
            .append("## ").append(markdown(report.title())).append("\n\n")
            .append("Period (KST): ").append(detail.period()).append(" (").append(detail.duration()).append(")\n\n")
            .append("Period (UTC): ").append(report.from()).append(" to ").append(report.to())
            .append("\n\nType: ").append(report.kind()).append("\n\nStage: ").append(report.stage())
            .append("\n\nAssessment: ").append(detail.assessment().label()).append(" - ").append(markdown(detail.assessment().reason()))
            .append("\n\n| Severity | Events | Share |\n|---|---:|---:|\n");
        detail.shares().forEach(share -> out.append("| ").append(share.level()).append(" | ")
            .append(share.count()).append(" | ").append(share.percent()).append(" |\n"));
        out.append("\n### Findings\n\n");
        detail.findings().forEach(line -> out.append("- ").append(markdown(line)).append('\n'));
        out.append("\n### Actions\n\n");
        detail.actions().forEach(line -> out.append("- ").append(markdown(line)).append('\n'));
        out.append("\n### Trend\n\n").append(markdown(detail.trendState())).append("\n\n");
        if (detail.trendAvailable()) {
            out.append("| Interval (KST) | Status | ").append(String.join(" | ",WorkspaceData.LEVELS)).append(" | Total |\n|---|---|")
                .append("---:|".repeat(WorkspaceData.LEVELS.size()+1)).append('\n');
            for (var row:detail.rows()) {
                out.append("| ").append(row.range()).append(" | ").append(row.statusName()).append(" | ");
                WorkspaceData.LEVELS.forEach(level -> out.append(row.counts().getOrDefault(level,0L)).append(" | "));
                out.append(row.total()).append(" |\n");
            }
        }
        out.append("\n### Notes\n\n");
        detail.notes().forEach(line -> out.append("- ").append(markdown(line)).append('\n'));
        return attachment("myla-"+report.id()+".md","text/markdown",out.toString());
    }

    /** Neutralises Markdown/HTML syntax in user-controlled text so exports cannot inject links, tables or markup. */
    private static String markdown(String value) {
        return value.replaceAll("[\\r\\n\\t\\x00-\\x1f]"," ").replaceAll("([\\\\`*_\\[\\]<>|~])","\\\\$1");
    }

    @PostMapping("/devices")
    Object device(@RequestBody DeviceForm form,HttpServletRequest request) {
        String name=required(form.name(),80), host=required(form.host(),253);
        String ip=optional(form.ip(),64), net=required(form.network(),80), kind=required(form.group(),80);
        if(!host.matches("[A-Za-z0-9][A-Za-z0-9._:-]*")) throw new IllegalArgumentException("Invalid hostname");
        if(!ip.isBlank()) java.net.InetAddress.ofLiteral(ip);
        if(form.sources()==null || form.sources().isEmpty() || form.sources().size()>24)
            throw new IllegalArgumentException("Add 1 to 24 log sources");
        var seen=new HashSet<String>();
        List<WorkspaceData.Source> sources=form.sources().stream().map(source -> {
            sourceCode(source.code());
            if(!seen.add(source.code())) throw new IllegalArgumentException("Source codes must be unique");
            String rotation=optional(source.rotation(),250);
            if(!rotation.isBlank()) Pattern.compile(rotation);
            String format=required(source.format(),40);
            if(!List.of("AUTO","TEXT","SYSLOG","CSV","JSON","NDJSON").contains(format))
                throw new IllegalArgumentException("Unsupported format");
            return new WorkspaceData.Source(source.code(),required(source.label(),80),optional(source.path(),500),
                optional(source.glob(),200),rotation,format,source.enabled());
        }).toList();
        UUID id=form.id()==null?UUID.randomUUID():form.id();
        var prior=data.samples().get(id);
        if(data.jdbc()==null || prior!=null) {
            if(!DataMode.dummy(request)) throw new IllegalArgumentException("Enable sample data to manage lab devices");
            if(prior==null && data.samples().size()>=100) throw new IllegalArgumentException("Demo device limit reached");
            data.samples().put(id,new WorkspaceData.Device(id,name,host,ip,net,kind,prior==null||prior.enabled(),true,sources));
            return Map.of("id",id,"sample",true);
        }

        String token=token();
        new TransactionTemplate(new JdbcTransactionManager(data.jdbc().getDataSource())).executeWithoutResult(status -> {
            if(form.id()==null) {
                data.jdbc().update("""
                    insert into mla.target(id,name,host,ip_address,network_group,device_group,token_hash,synthetic)
                    values(?,?,?,?,?,?,?,false)
                    """,id,name,host,ip,net,kind,CollectorController.digest(token));
                data.jdbc().update("update mla.target_source set enabled=false,log_format='REMOVED' where target_id=?",id);
            } else if(data.jdbc().update("""
                update mla.target set name=?,host=?,ip_address=?,network_group=?,device_group=?
                where id=? and not synthetic and archived_at is null
                """,name,host,ip,net,kind,id)!=1) throw new IllegalArgumentException("Device not found");
            List<Object> keys=new ArrayList<>();
            keys.add(id);
            sources.forEach(source -> keys.add(source.code()));
            String placeholders=String.join(",",java.util.Collections.nCopies(sources.size(),"?"));
            data.jdbc().update("update mla.target_source set enabled=false,log_format='REMOVED' where target_id=? and source not in ("
                +placeholders+")",keys.toArray());
            for(var source:sources) data.jdbc().update("""
                insert into mla.target_source(target_id,source,label,log_path,file_glob,rotation_regex,log_format,enabled)
                values(?,?,?,?,?,?,?,?) on conflict(target_id,source) do update set
                label=excluded.label, log_path=excluded.log_path, file_glob=excluded.file_glob,
                rotation_regex=excluded.rotation_regex,log_format=excluded.log_format,enabled=excluded.enabled
                """,id,source.code(),source.label(),source.path(),source.glob(),source.rotation(),source.format(),source.enabled());
        });
        return form.id()==null ? Map.of("id",id,"token",token,"path",request.getContextPath()+"/api/v1/ingest/"+id) : Map.of("id",id);
    }

    @PostMapping("/devices/state")
    Object toggle(@RequestBody State form,HttpServletRequest request) {
        var sample=data.samples().get(form.target());
        boolean source=form.source()!=null && !form.source().isBlank();
        if(source) sourceCode(form.source());
        boolean delete=Boolean.TRUE.equals(form.remove());
        if(sample!=null) {
            if(!DataMode.dummy(request)) throw new IllegalArgumentException("Sample data is hidden");
            if(!source && delete) data.samples().remove(form.target());
            else {
                List<WorkspaceData.Source> sources=sample.sources();
                if(source) sources=sample.sources().stream().filter(s -> !delete || !s.code().equals(form.source())).map(s ->
                    s.code().equals(form.source()) ? new WorkspaceData.Source(s.code(),s.label(),s.path(),s.glob(),s.rotation(),s.format(),form.enabled()) : s).toList();
                data.samples().put(sample.id(),new WorkspaceData.Device(sample.id(),sample.name(),sample.host(),sample.ip(),
                    sample.network(),sample.group(),source?sample.enabled():form.enabled(),true,sources));
            }
        } else if(data.jdbc()==null) throw new IllegalArgumentException("Device not found");
        else {
            int changes=source ? data.jdbc().update("""
                update mla.target_source s set enabled=?,log_format=case when ? then 'REMOVED' else s.log_format end
                from mla.target t where t.id=s.target_id and t.id=? and not t.synthetic and t.archived_at is null
                and s.source=? and s.log_format<>'REMOVED'
                """,!delete && form.enabled(),delete,form.target(),form.source()) : data.jdbc().update("""
                update mla.target set enabled=?,archived_at=case when ? then now() else archived_at end
                where id=? and not synthetic and archived_at is null
                """,!delete && form.enabled(),delete,form.target());
            if(changes!=1) throw new IllegalArgumentException("Device or source not found");
        }
        return Map.of("saved",true);
    }

    @PostMapping("/classifications")
    Object classify(@RequestBody Classification form) {
        if(!List.of("NETWORK","DEVICE").contains(form.kind())) throw new IllegalArgumentException("Invalid classification");
        String label=required(form.label(),80);
        if(data.jdbc()==null) {
            if(data.sampleGroups().size()>=100) throw new IllegalArgumentException("Demo category limit reached");
            data.sampleGroups().put(form.kind()+"~"+label,label);
        } else data.jdbc().update("insert into mla.classification(kind,label) values(?,?) on conflict do nothing",form.kind(),label);
        return Map.of("saved",true);
    }

    private List<WorkspaceData.Event> select(Query query,boolean samples) {
        var window=reportWindow(query.from(),query.to());
        List<String> keys=query.sources()==null?List.of():query.sources();
        if(keys.size()>120 || keys.stream().anyMatch(key -> !key.matches("[0-9a-fA-F-]{36}~[a-z0-9][a-z0-9-]{0,39}")))
            throw new IllegalArgumentException("Invalid log source selection");
        String term=optional(query.term(),256);
        String severity=optional(query.severity(),16);
        if(!severity.isBlank() && !WorkspaceData.LEVELS.contains(severity)) throw new IllegalArgumentException("Invalid severity");
        Pattern regex=term.isBlank()?null:Pattern.compile(Boolean.TRUE.equals(query.regex()) ? term : Pattern.quote(term),Pattern.CASE_INSENSITIVE);
        return data.search(window.from(),window.to(),keys,severity,samples,20000).stream()
            .filter(row -> regex==null || regex.matcher(row.message()).find()).toList();
    }

    private static ReportPeriod.Window reportWindow(String from,String to) {
        Instant now=Instant.now();
        Instant end=to==null||to.isBlank()?now:LocalDateTime.parse(to).atZone(WorkspaceData.KST).toInstant();
        Instant begin=from==null||from.isBlank()?end.minus(Duration.ofHours(24)):LocalDateTime.parse(from).atZone(WorkspaceData.KST).toInstant();
        if(Duration.between(begin,end).compareTo(Duration.ofDays(366))>0) throw new IllegalArgumentException("Select at most 366 days");
        return new ReportPeriod.Window(begin,end);
    }
    private static String required(String value,int max) {
        String result=optional(value,max);
        if(result.isBlank()) throw new IllegalArgumentException("Required value missing");
        return result;
    }
    private static String optional(String value,int max) {
        String result=value==null?"":value.strip();
        if(result.length()>max || result.indexOf(0)>=0) throw new IllegalArgumentException("Invalid input length or characters");
        return result;
    }
    private static void sourceCode(String code) {
        if(code==null || !code.matches("[a-z0-9][a-z0-9-]{0,39}")) throw new IllegalArgumentException("Enter a lowercase log code");
    }
    private static String token() {
        byte[] secret=new byte[32];
        RANDOM.nextBytes(secret);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    }
    private static ResponseEntity<String> attachment(String name,String type,String text) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(name).build().toString())
            .contentType(new MediaType(MediaType.parseMediaType(type),StandardCharsets.UTF_8)).body(text);
    }
    @ExceptionHandler({IllegalArgumentException.class, java.time.DateTimeException.class, com.google.re2j.PatternSyntaxException.class})
    ResponseEntity<Map<String,String>> invalid(RuntimeException error) {
        return ResponseEntity.badRequest().body(Map.of("error",error.getMessage()==null?"Invalid input":error.getMessage()));
    }
    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    ResponseEntity<Map<String,String>> conflict() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error","A device already uses this name"));
    }

    record Query(String from,String to,List<String> sources,String severity,String term,Boolean regex,String tool) {}
    record Cursor(UUID target,String source,long after) {}
    record CreateReport(String kind,String title,String anchor,String from,String to) {}
    record Approval(String comment) {}
    record DeviceForm(UUID id,String name,String host,String ip,String network,String group,List<WorkspaceData.Source> sources) {}
    record State(UUID target,String source,boolean enabled,Boolean remove) {}
    record Classification(String kind,String label) {}
}
