package org.myloganalyzer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

final class WorkspaceAnalysis {
    private static final Pattern ADDRESS = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");
    private static final Pattern NUMBER = Pattern.compile("\\b\\d+(?:\\.\\d+)?\\b");

    private WorkspaceAnalysis() {}

    static Result analyze(List<WorkspaceData.Event> rows,String tool) {
        String method=tool==null || tool.isBlank() ? "BURST" : tool;
        if(!List.of("BURST","SEVERITY","PATTERN").contains(method)) throw new IllegalArgumentException("Unknown analysis tool");
        var levels=new LinkedHashMap<String,Long>();
        WorkspaceData.LEVELS.forEach(level -> levels.put(level,0L));
        var patterns=new LinkedHashMap<String,Long>();
        var bins=new LinkedHashMap<String, TreeMap<Long,Bucket>>();
        Instant first=null,last=null;
        for(var row:rows) {
            first=first==null || first.isAfter(row.time())?row.time():first;
            last=last==null || last.isBefore(row.time())?row.time():last;
            levels.merge(row.severity(),1L,Long::sum);
            patterns.merge(NUMBER.matcher(ADDRESS.matcher(row.message()).replaceAll("<ip>")).replaceAll("<number>"),1L,Long::sum);
            long slot=Math.floorDiv(row.time().getEpochSecond(),300)*300;
            Bucket bucket=bins.computeIfAbsent(row.key(),key -> new TreeMap<>())
                .computeIfAbsent(slot,key -> new Bucket(row.host(),row.source()));
            bucket.total++;
            if(row.severity().equals("ERROR") || row.severity().equals("CRITICAL")) {
                bucket.errors++;
                if(bucket.evidence==null) bucket.evidence=row.message();
            }
        }
        var summaries=patterns.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed()
            .thenComparing(Map.Entry.comparingByKey())).limit(30).map(item -> new Template(item.getKey(),item.getValue())).toList();
        var alerts=new ArrayList<Alert>();
        if(method.equals("BURST")) {
            for(var series:bins.values()) for(var item:series.entrySet()) {
                Bucket current=item.getValue();
                if(current.errors<2) continue;
                long at=item.getKey();
                int[] window=new int[6];
                for(int i=0;i<6;i++) {
                    Bucket prior=series.get(at-(i+1)*300);
                    if(prior!=null) window[i]=prior.errors;
                }
                double mean=java.util.Arrays.stream(window).average().orElse(0);
                double sd=Math.sqrt(java.util.Arrays.stream(window).mapToDouble(x -> Math.pow(x-mean,2)).average().orElse(0));
                double median=median(java.util.Arrays.stream(window).asDoubleStream().toArray());
                double mad=median(java.util.Arrays.stream(window).mapToDouble(x -> Math.abs(x-median)).toArray());
                double rolling=Math.max(3,mean+3*sd);
                double robust=Math.max(3,median+3*1.4826*mad);
                if(current.errors>=rolling || current.errors>=robust){
                    var rules=new ArrayList<String>();
                    if(current.errors>=rolling) rules.add("Rolling 3σ");
                    if(current.errors>=robust) rules.add("MAD");
                    String priority=current.errors>=Math.max(10,Math.max(rolling,robust)*2)?"CRITICAL":"WARN";
                    alerts.add(new Alert(WorkspaceData.time(Instant.ofEpochSecond(at)),current.host,current.source,priority,current.errors,current.total,
                        String.join(" + ",rules),mean,median,rolling,robust,current.evidence,
                        "동일 시간대의 변경·배포 이력과 소스 로그를 대조하고, 반복 여부와 관련 장비 오류를 확인하세요. "
                            + "수집 지연이 있는지 Connection Status를 확인한 뒤 담당 서비스의 상태를 점검하세요."));
                }
            }
        }
        return new Result(method,rows.size(),first==null?"—":WorkspaceData.time(first),last==null?"—":WorkspaceData.time(last),
            levels,summaries,alerts.stream().sorted(Comparator.comparingInt(Alert::errors).reversed()).limit(60).toList());
    }

    private static double median(double[] data) {
        java.util.Arrays.sort(data);
        return (data[data.length/2]+data[(data.length-1)/2])/2;
    }
    private static class Bucket {
        final String host,source;
        int total,errors;
        String evidence;
        Bucket(String host,String source) {this.host=host;this.source=source;}
    }

    record Result(String tool,int count,String from,String to,Map<String,Long> severity,List<Template> patterns,List<Alert> alerts) {}
    record Template(String pattern,long count) {}
    record Alert(String time,String host,String source,String priority,int errors,int total,String methods,
                 double mean,double median,double rollingLimit,double madLimit,String evidence,String advice) {}
}
