package com.observability.security;

import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.SystemDirectory;
import com.observability.metrics.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/** M1 only. One consistent, read-only view of admitted windows per scrape. No raw OTLP branch. */
@Component
@Profile("m1-committed")
final class CommittedTrendExporter {
    private static final List<String> IDS = List.of("RUN-011", "RUN-012", "REL-016", "RUN-005");
    private final SqlMetricQueryAdapter sql;
    private final BackendMetricCatalog catalog;
    private final SystemDirectory directory;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;
    private final Map<String, java.util.Set<String>> owners = new TreeMap<>();
    private final String authorization;
    private final int port;
    private HttpServer server;

    CommittedTrendExporter(SqlMetricQueryAdapter sql, BackendMetricCatalog catalog, SystemDirectory directory,
                           JdbcTemplate jdbc, PlatformTransactionManager transactions,
                           @Value("${OBS_INGEST_WRITERS:}") String bindings,
                           @Value("${OBS_INGEST_SYSTEMS:}") String systems,
                           @Value("${OBS_INGEST_TOKEN:}") String shared,
                           @Value("${OBS_TREND_CREDENTIAL:}") String credential,
                           @Value("${OBS_TREND_PORT:19872}") int port,
                           @Value("${observability.ingest.fixed-batch-admission:false}") boolean strict,
                           org.springframework.beans.factory.ObjectProvider<com.observability.metrics.OnlineMetricLedger> ledger) {
        var writers = IngestTokenFilter.parseBindings(bindings, SecurityConfig.parseIngestSystems(systems), shared,
                ledger.getIfAvailable() == null ? "" : ledger.getObject().system());
        if (!strict || writers.isEmpty() || !credential.matches("[A-Za-z0-9_-]{32,128}")
                || shared.equals(credential) || writers.containsKey(IngestTokenFilter.digest(credential))) {
            throw new IllegalStateException("M1_TREND_SCOPE_REQUIRED");
        }
        writers.values().forEach(w -> owners.computeIfAbsent(w.allowedSystems().iterator().next(), k -> new java.util.TreeSet<>()).add(w.writer()));
        this.sql = sql;
        this.catalog = catalog;
        this.directory = directory;
        this.jdbc = jdbc;
        this.authorization = "Bearer " + credential;
        this.port = port;
        snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setTimeout(8);
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 8);
        server.createContext("/metrics", this::serve);
        server.start();
    }

    @PreDestroy
    void stop() {
        if (server != null) server.stop(0);
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getRequestHeaders().get("Authorization");
            if (headers == null || headers.size() != 1 || !IngestTokenFilter.constantTimeEquals(authorization, headers.get(0))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod()) || !"/metrics".equals(exchange.getRequestURI().toString())) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            byte[] response;
            try {
                response = snapshot.execute(tx -> render(Instant.now())).getBytes(StandardCharsets.UTF_8);
            } catch (RuntimeException unavailable) {
                exchange.sendResponseHeaders(503, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "text/plain; version=0.0.4; charset=utf-8");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
        }
    }

    String render(Instant end) {
        var lines = new TreeMap<String, Double>();
        var systems = directory.systems();
        owners.forEach((system, writers) -> {
            for (String writer : writers) {
                if (systems.stream().noneMatch(s -> system.equals(s.systemKey()) && "ACTIVE".equals(s.status())
                        && s.resourceServiceNames().contains(writer))
                        || directory.systemKeyForProducer(writer).filter(system::equals).isEmpty()) {
                    throw new IllegalStateException("M1_WRITER_REVOKED");
                }
            }
            for (String id : IDS) {
                var definition = catalog.describe(id);
                if (definition.directoryDataStatus() != null) continue;
                var query = new MetricQuery(id, definition.canonicalName(), end, end, "5m", Map.of(), system, List.of(system));
                var result = sql.query(query);
                if (result.status() == MetricDataStatus.UNAVAILABLE) throw new IllegalStateException("M1_WINDOW_UNAVAILABLE");
                if (result.status() != MetricDataStatus.FRESH) continue;
                for (var point : result.points()) {
                    append(lines, system, id, definition.allowedTags(), point);
                }
                // Diagnostic cardinality only. Never sum cumulative samples as business usage.
                Long count = jdbc.queryForObject("select count(*) from metric_fact where system_key=? and metric_id=? "
                        + "and source='otlp' and window_end>? and window_end<=?", Long.class,
                        system, id, Timestamp.from(end.minusSeconds(300)), Timestamp.from(end));
                if (count != null && count > 0) {
                    lines.put("workbuddy_committed_points{system_key=\"" + system + "\",metric_id=\"" + id + "\"}", count.doubleValue());
                }
            }
        });
        StringBuilder text = new StringBuilder();
        lines.forEach((series, value) -> text.append(series).append(' ').append(value).append('\n'));
        return text.toString();
    }

    static void append(Map<String,Double> lines, String system, String id, Set<String> allowed, MetricPoint point) {
        if (!system.equals(point.systemKey())) throw new IllegalStateException("M1_SCOPE_MISMATCH");
        var labels = new TreeMap<>(Map.of("system_key", system, "metric_id", id, "window", "5m"));
        point.tags().forEach((key, value) -> {
            String name = key.replace('.', '_');
            if (!allowed.contains(key) || !name.matches("[A-Za-z][A-Za-z0-9_]*")
                    || Set.of("job", "instance", "statistic").contains(name)
                    || IngestMaskingPolicy.wouldMaskText(value) || labels.putIfAbsent(name, value) != null) {
                throw new IllegalStateException("M1_UNSAFE_LABEL");
            }
        });
        var prefix = new StringBuilder("workbuddy_committed_window{");
        labels.forEach((key, value) -> prefix.append(key).append("=\"")
                .append(value.replace("\\","\\\\").replace("\n","\\n").replace("\"","\\\"")).append("\","));
        put(lines, prefix, "value", point.value());
        put(lines, prefix, "count", point.count());
        put(lines, prefix, "sum", point.sum());
        put(lines, prefix, "p50", point.p50());
        put(lines, prefix, "p95", point.p95());
        put(lines, prefix, "p99", point.p99());
    }

    private static void put(Map<String,Double> lines, StringBuilder prefix, String statistic, Double value) {
        if (value == null) return;
        if (!Double.isFinite(value) || lines.putIfAbsent(prefix + "statistic=\"" + statistic + "\"}", value) != null) {
            throw new IllegalStateException("M1_INVALID_SERIES");
        }
    }
}
