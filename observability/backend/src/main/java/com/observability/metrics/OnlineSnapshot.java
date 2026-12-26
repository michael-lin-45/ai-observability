package com.observability.metrics;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static com.observability.metrics.FixedBatchQuery.*;

/** A revision guards every operand, coverage witness and watermark in a response. */
final class OnlineSnapshot {
    private static final Logger log = LoggerFactory.getLogger(OnlineSnapshot.class);
    private final String system;
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final boolean test;
    private final AtomicInteger pause = new AtomicInteger();
    private final AtomicInteger entered = new AtomicInteger();

    OnlineSnapshot(String system, JdbcTemplate db, ObjectMapper mapper, boolean test) {
        this.system = system;
        this.db = db;
        this.mapper = mapper;
        this.test = test;
    }

    int barrier(int passes) {
        if (!test || passes > 2) throw new IllegalStateException();
        if (passes >= 0) { entered.set(0); pause.set(passes); }
        return entered.get();
    }

    private long generation() {
        return db.queryForObject("select generation from m1_state where domain_key=?",Long.class,system);
    }

    Map<String,MetricQueryResult> read(List<MetricQuery> queries, BackendMetricCatalog catalog) {
        var result = new LinkedHashMap<String,MetricQueryResult>();
        for (int attempt=0; attempt<2; attempt++) {
            final long stamp;
            final Map<String,Object> state;
            try {
                stamp = generation();
                state = db.queryForMap("select revision,test_time,(select min(through_ms) from m1_seal "
                        + "where domain_key=?) as watermark from m1_state where domain_key=?",system,system);
            } catch (DataAccessException ex) {
                if (isFactUnavailable(ex)) {
                    log.warn("[OnlineSnapshot] Online metadata/fact store unavailable system={} errorType={}",
                            system, ex.getClass().getSimpleName());
                    return allUnavailable(queries);
                }
                throw ex;
            }
            Instant asOf = test && state.get("test_time") instanceof Long ms ? Instant.ofEpochMilli(ms) : Instant.now();
            Instant through = Instant.ofEpochMilli((long)state.get("watermark"));
            String label = "online-r" + state.get("revision") + "-g" + stamp;
            Map<List<Instant>,Window> windows = new HashMap<>();
            Set<List<Instant>> unavailableWindows = new HashSet<>();
            for (var q : queries) {
                var value = MetricQueryResult.waitingEvaluation(q, "fixed-batch/incomplete");
                if (q.readableSystemKeys().equals(List.of(system)) && aligned(q.from()) && aligned(q.to())) {
                    var winKey = List.of(q.from(),q.to());
                    if (unavailableWindows.contains(winKey)) {
                        value = MetricQueryResult.unavailable(q, "fixed-batch/unavailable");
                    } else {
                        try {
                            Window w = windows.computeIfAbsent(winKey, key -> load(q));
                            var batch = new Batch(system,label,catalog.catalogVersion(),catalog.contentSha256(),
                                    q.from(),q.to(),asOf,through,Map.of(),List.of(),w.coverage);
                            value = FixedBatchFormula.evaluate(q,batch,w.rows);
                        } catch (Incomplete missing) {
                            value = MetricQueryResult.waitingSource(q, "fixed-batch/unverified");
                        } catch (DataAccessException ex) {
                            if (isFactUnavailable(ex)) {
                                log.warn("[OnlineSnapshot] Online metric_fact read unavailable system={} metricId={} errorType={}",
                                        system, q.metricId(), ex.getClass().getSimpleName());
                                unavailableWindows.add(winKey);
                                value = MetricQueryResult.unavailable(q, "fixed-batch/unavailable");
                            } else {
                                throw ex;
                            }
                        }
                    }
                }
                result.put(q.metricId(),value);
            }
            if (test && pause.getAndUpdate(n -> Math.max(0,n-1)) > 0) {
                entered.incrementAndGet();
                long limit = System.nanoTime() + 5_000_000_000L;
                while (generation() == stamp && System.nanoTime() < limit) {
                    try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                }
            }
            try {
                if (stamp == generation()) return result;
            } catch (DataAccessException ex) {
                if (isFactUnavailable(ex)) {
                    log.warn("[OnlineSnapshot] Online generation recheck unavailable system={} errorType={}",
                            system, ex.getClass().getSimpleName());
                    return allUnavailable(queries);
                }
                throw ex;
            }
        }
        for (var q : queries) result.put(q.metricId(),MetricQueryResult.waitingEvaluation(q,"fixed-batch/version-changed"));
        return result;
    }

    private static Map<String,MetricQueryResult> allUnavailable(List<MetricQuery> queries) {
        var out = new LinkedHashMap<String,MetricQueryResult>();
        for (var q : queries) out.put(q.metricId(), MetricQueryResult.unavailable(q, "fixed-batch/unavailable"));
        return out;
    }

    private static final Pattern SQL_STATEMENT_SPLIT = Pattern.compile("(?i);\\s*sql\\s+statement\\s*:");
    private static final Pattern MISSING_METRIC_FACT_TABLE = Pattern.compile(
            "(?i)\\b(?:table|relation)\\s+[\"'`\\[]?(?:[a-z0-9_]+[\"'`\\]]?\\s*\\.\\s*[\"'`\\[]?)*metric_fact[\"'`\\]]?\\s+(?:not\\s+found|doesn't\\s+exist|does\\s+not\\s+exist)\\b");

    static boolean isFactUnavailable(DataAccessException ex) {
        if (ex instanceof TransientDataAccessException || ex instanceof DataAccessResourceFailureException) {
            return true;
        }
        for (Throwable cur = ex; cur != null; cur = cur.getCause()) {
            if (cur instanceof SQLTransientException || cur instanceof SQLNonTransientConnectionException) {
                return true;
            }
            if (cur instanceof SQLException sql) {
                String state = sql.getSQLState();
                int code = sql.getErrorCode();
                String msg = sql.getMessage();
                boolean tableMissing = "42S02".equalsIgnoreCase(state) || code == 42102;
                if (tableMissing && isMissingMetricFactTableMessage(msg)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isMissingMetricFactTableMessage(String msg) {
        if (msg == null || msg.isBlank()) {
            return false;
        }
        String head = SQL_STATEMENT_SPLIT.split(msg, 2)[0];
        String firstLine = head.split("\\R", 2)[0];
        return MISSING_METRIC_FACT_TABLE.matcher(firstLine).find();
    }

    private record Window(List<Delta> rows, List<Coverage> coverage) {}

    private Window load(MetricQuery q) {
        Map<Instant,Map<String,Set<String>>> keys = new HashMap<>();
        List<Delta> rows = new ArrayList<>();
        var data = db.queryForList("select a.request_id,a.metric_id,a.end_ns,f.metric_value,f.tags_json "
                + "from m1_entry a left join metric_fact f on a.domain_key=f.system_key and a.fact_key=f.fingerprint "
                + "and a.metric_id=f.metric_id where a.domain_key=? and a.effective=true and a.metric_id in "
                + "('REL-016','RUN-011','RUN-012') and a.end_ns>? and a.end_ns<=? order by a.revision",
                system,Math.multiplyExact(q.from().getEpochSecond(),1_000_000_000L),
                Math.multiplyExact(q.to().getEpochSecond(),1_000_000_000L));
        for (var item : data) {
            String id = (String)item.get("metric_id");
            Instant end = Instant.ofEpochSecond(0,(long)item.get("end_ns"));
            require(item.get("metric_value") instanceof Number && item.get("tags_json") != null);
            Map<String,String> tags;
            try {
                tags = mapper.readValue(item.get("tags_json").toString(),new TypeReference<>() {});
            } catch (java.io.IOException invalid) { throw new Incomplete(); }
            rows.add(new Delta(id,end,((Number)item.get("metric_value")).longValue(),tags));
            keys.computeIfAbsent(FixedBatchFormula.end(end), k -> new TreeMap<>())
                    .computeIfAbsent(id,k -> new TreeSet<>()).add((String)item.get("request_id"));
        }
        List<Coverage> coverage = new ArrayList<>();
        for (Instant at=q.from().plusSeconds(300); !at.isAfter(q.to()); at=at.plusSeconds(300)) {
            var group = keys.getOrDefault(at,Map.of());
            var accepted = group.getOrDefault("REL-016",Set.of());
            var input = group.getOrDefault("RUN-011",Set.of());
            var output = group.getOrDefault("RUN-012",Set.of());
            coverage.add(new Coverage(at,accepted.isEmpty()?null:List.copyOf(accepted),List.copyOf(accepted),
                    input.equals(output) && input.equals(accepted),true));
        }
        return new Window(rows,coverage);
    }
}
