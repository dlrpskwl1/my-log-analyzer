package org.myloganalyzer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnProperty(name = "mla.collector.enabled", havingValue = "true")
class AnalysisJobs {
    private static final System.Logger LOG = System.getLogger(AnalysisJobs.class.getName());
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Path python;
    private final Map<Boolean, Result> results = new ConcurrentHashMap<>();
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
        Thread.ofPlatform().name("myla-analysis").daemon(true).factory());

    AnalysisJobs(JdbcTemplate db, ObjectMapper json, @Value("${mla.analysis.python}") String python) {
        this.db = db;
        this.json = json;
        this.python = Path.of(python);
        if (!this.python.isAbsolute()) {
            throw new IllegalArgumentException("Analysis interpreter must use an absolute path");
        }
    }

    Result current(boolean synthetic) {
        return results.getOrDefault(synthetic, new Result("IDLE", null));
    }

    void submit(boolean synthetic) {
        if (busy.compareAndSet(false, true)) {
            results.put(synthetic, new Result("RUNNING", null));
            executor.execute(() -> run(synthetic));
        }
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    private void run(boolean synthetic) {
        try {
            results.put(synthetic, execute(synthetic));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            results.put(synthetic, new Result("FAILED", null));
        } catch (Exception error) {
            LOG.log(System.Logger.Level.WARNING, "Analysis job failed ({0})", error.getClass().getName());
            results.put(synthetic, new Result("FAILED", null));
        } finally {
            busy.set(false);
        }
    }

    private Result execute(boolean synthetic) throws IOException, InterruptedException {
        Path job = Files.createTempDirectory("myla-analysis-");
        Path input = job.resolve("events.ndjson");
        Path output = job.resolve("result.json");
        Path module = job.resolve("analyze.py");
        try {
            try (var source = new ClassPathResource("analytics/analyze.py", AnalysisJobs.class.getClassLoader())
                    .getInputStream()) {
                Files.copy(source, module);
            }
            var events = db.query("""
                select event_time,severity,message from (
                  select e.event_time,e.severity,e.message,e.id from mla.log_event e
                  join mla.target t on e.target_id = t.id
                  where t.synthetic = ? and e.event_time between now() - interval '24 hours' and now()
                  order by e.event_time desc, e.id desc limit 20000
                ) recent order by event_time, id
                """, (rs, row) -> Map.of("timestamp", rs.getObject(1, OffsetDateTime.class).toString(),
                    "severity", rs.getString(2), "message", rs.getString(3)), synthetic);
            try (var writer = Files.newBufferedWriter(input)) {
                for (var event : events) {
                    writer.write(json.writeValueAsString(event));
                    writer.newLine();
                }
            }
            ProcessBuilder runner = new ProcessBuilder(python.toString(), "-I", module.toString())
                .directory(job.toFile())
                .redirectInput(input.toFile()).redirectOutput(output.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD);
            runner.environment().clear();
            for (String key : new String[]{"OMP_NUM_THREADS", "OPENBLAS_NUM_THREADS", "MKL_NUM_THREADS"}) {
                runner.environment().put(key, "1");
            }
            Process process = runner.start();
            try {
                if (!process.waitFor(45, TimeUnit.SECONDS)) {
                    return new Result("TIMEOUT", null);
                }
                if (process.exitValue() != 0 || Files.size(output) > 2_097_152) {
                    LOG.log(System.Logger.Level.WARNING, "Analysis process exit={0}, result bytes={1}",
                        process.exitValue(), Files.size(output));
                    return new Result("FAILED", null);
                }
                JsonNode data = json.readTree(Files.readString(output));
                if (!data.path("eventCount").isIntegralNumber() || !data.path("buckets").isArray()
                        || !data.path("anomalies").isArray() || !data.path("templates").isArray()) {
                    LOG.log(System.Logger.Level.WARNING, "Analysis process returned an invalid result envelope");
                    return new Result("FAILED", null);
                }
                return new Result("SUCCEEDED", data);
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly().waitFor(2, TimeUnit.SECONDS);
                }
            }
        } finally {
            Files.deleteIfExists(module);
            Files.deleteIfExists(output);
            Files.deleteIfExists(input);
            Files.deleteIfExists(job);
        }
    }

    record Result(String status, JsonNode data) {}
}
