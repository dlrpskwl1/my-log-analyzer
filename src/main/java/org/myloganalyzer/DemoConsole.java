package org.myloganalyzer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.time.Duration;
import java.time.Instant;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Controller
@Profile("demo & !postgresql")
class DemoConsole {
    private final String revision;
    private final boolean collectorEnabled;
    private final DashboardData dashboardData;
    private final WorkspaceData workspace;
    private final CollectionStatus collectionStatus;
    private final ObjectMapper json;

    DemoConsole(@Value("${mla.build.revision}") String revision,
                @Value("${mla.collector.enabled:false}") boolean collectorEnabled,
                DashboardData dashboardData, WorkspaceData workspace,
                CollectionStatus collectionStatus,ObjectMapper json) {
        this.revision = revision;
        this.collectorEnabled = collectorEnabled;
        this.dashboardData = dashboardData;
        this.workspace = workspace;
        this.collectionStatus = collectionStatus;
        this.json = json;
    }

    @GetMapping("/")
    String dashboard(Model model, HttpServletRequest request) {
        return page("/overview", model, request);
    }

    @GetMapping("/console/{*path}")
    String page(@PathVariable String path, Model model, HttpServletRequest request) {
        List<MenuPage> trail = new ArrayList<>();
        List<MenuPage> candidates = MenuPage.SECTIONS;
        while (true) {
            MenuPage node = candidates.stream()
                .filter(item -> path.equals(item.path()) || path.startsWith(item.path() + "/"))
                .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            trail.add(node);
            if (path.equals(node.path())) {
                break;
            }
            candidates = node.children();
        }

        model.addAttribute("sections", MenuPage.SECTIONS);
        model.addAttribute("section", trail.getFirst());
        model.addAttribute("page", trail.getLast());
        model.addAttribute("trail", trail);
        model.addAttribute("collectorEnabled", collectorEnabled);
        boolean dummy = DataMode.dummy(request);
        model.addAttribute("dummy",dummy);
        model.addAttribute("contextPath",request.getContextPath());
        model.addAttribute("returnTo",request.getServletPath());
        model.addAttribute("data",dashboardData.view(dummy,true));
        model.addAttribute("metrics",dashboardData.metrics());
        Instant now=Instant.now(), from=now.minus(Duration.ofHours(24));
        model.addAttribute("windowFrom",WorkspaceData.time(from));
        model.addAttribute("windowTo",WorkspaceData.time(now));
        model.addAttribute("levels",WorkspaceData.LEVELS);
        List<WorkspaceData.Device> devices=workspace.devices(dummy);
        model.addAttribute("devices",devices);
        if(path.startsWith("/collection")) {
            var rows=collectionStatus.rows(devices,dummy);
            model.addAttribute("sourceRows",rows);
            model.addAttribute("receiving",rows.stream().filter(row -> row.state().equals("RECEIVING")).count());
            model.addAttribute("receivingDevices",rows.stream().filter(row -> row.state().equals("RECEIVING"))
                .map(row -> row.device().id()).distinct().count());
            model.addAttribute("collectionRate",rows.stream().mapToDouble(CollectionStatus.Row::rate).sum());
            model.addAttribute("topSources",rows.stream().filter(row -> row.count()>0).limit(5).toList());
            model.addAttribute("topology",devices.stream().collect(Collectors.groupingBy(
                WorkspaceData.Device::network,TreeMap::new,Collectors.toList())));
            Map<UUID,String> signals=new java.util.HashMap<>();
            for(var row:rows) {
                int rank=signalRank(row.state());
                signals.merge(row.device().id(),row.state(),(first,second) -> signalRank(first)>=rank ? first:second);
            }
            model.addAttribute("topologySignals",signals);
            model.addAttribute("deviceJson",devices.stream().collect(Collectors.toMap(WorkspaceData.Device::id,json::writeValueAsString)));
            List<Map<String,Object>> groups=workspace.jdbc()==null?List.of():workspace.jdbc().queryForList(
                "select kind,label from mla.classification order by kind,label");
            model.addAttribute("classifications",groups);
            model.addAttribute("sampleClassifications",workspace.sampleGroups().keySet().stream().sorted().toList());
        }
        if(path.equals("/logs") || path.equals("/analytics")) {
            var events=workspace.search(from,now,List.of(),"",dummy,20000);
            model.addAttribute("workspaceAnalysis",WorkspaceAnalysis.analyze(events,path.equals("/logs")?"PATTERN":"BURST"));
        }
        return "console";
    }

    private static int signalRank(String state) {
        return switch(state) {
            case "CRITICAL" -> 4;
            case "STALE" -> 3;
            case "WAITING" -> 2;
            case "RECEIVING" -> 1;
            default -> 0;
        };
    }

    @GetMapping("/healthz")
    @ResponseBody
    Map<String, String> health() {
        return Map.of("status", "UP", "profile", "demo", "revision", revision);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Void> consoleError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).build();
    }

}
