package com.observability.metrics;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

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
            // Local to this generation attempt and this one authorized system. The SQL
            // uses only the bounds; tags are applied later to each metric independently.
            Map<List<Instant>,Optional<FixedBatchFormula.Prepared>> windows = new HashMap<>();
            Set<List<Instant>> unavailableWindows = new HashSet<>();
            for (var q : queries) {
                var value = MetricQueryResult.waitingEvaluation(q, "fixed-batch/incomplete");
                if (q.readableSystemKeys().equals(List.of(system)) && aligned(q.from()) && aligned(q.to())) {
                    var winKey = List.of(q.from(),q.to());
                    if (unavailableWindows.contains(winKey)) {
                        value = MetricQueryResult.unavailable(q, "fixed-batch/unavailable");
                    } else {
                        try {
                            var prepared = windows.computeIfAbsent(winKey, key -> {
                                Window w = load(q);
                                var batch = new Batch(system,label,catalog.catalogVersion(),catalog.contentSha256(),
                                        q.from(),q.to(),asOf,through,Map.of(),List.of(),w.coverage);
                                try {
                                    return Optional.of(FixedBatchFormula.prepare(batch,w.rows));
                                } catch (Incomplete invalidCoverage) {
                                    // Retain this loaded window's failure without a second SQL read.
                                    return Optional.empty();
                                }
                            });
                            value = prepared.isPresent() ? FixedBatchFormula.evaluate(q,prepared.get())
                                    : MetricQueryResult.waitingSource(q, "fixed-batch/unverified");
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
    private record DecodedTags(String json, Map<String,String> tags) {}
    private static final int ACCEPTED = 1, INPUT = 2, OUTPUT = 4;

    private Window load(MetricQuery q) {
        // One membership mask per request replaces three sets. Preserve request order and
        // set semantics for coverage, while retaining every delta for the formula checks.
        Map<Instant,Map<String,Integer>> keys = new HashMap<>();
        Map<String,DecodedTags> previous = new HashMap<>();
        List<Delta> rows = new ArrayList<>();
        db.query("select a.request_id,a.metric_id,a.end_ns,f.metric_value,f.tags_json "
                + "from m1_entry a left join metric_fact f on a.domain_key=f.system_key and a.fact_key=f.fingerprint "
                + "and a.metric_id=f.metric_id where a.domain_key=? and a.effective=true and a.metric_id in "
                + "('REL-016','RUN-011','RUN-012') and a.end_ns>? and a.end_ns<=? order by a.revision",
                (RowCallbackHandler) rs -> {
                    String id = rs.getString(2);
                    Instant end = Instant.ofEpochSecond(0,rs.getLong(3));
                    Object value = rs.getObject(4);
                    String json = rs.getString(5);
                    require(value instanceof Number && json != null);
                    // Only the preceding encoding for each operand lives within this read.
                    DecodedTags decoded = previous.get(id);
                    if (decoded == null || !json.equals(decoded.json())) {
                        try {
                            decoded = new DecodedTags(json, mapper.readValue(json,new TypeReference<>() {}));
                        } catch (java.io.IOException invalid) { throw new Incomplete(); }
                        require(decoded.tags() != null);
                        previous.put(id,decoded);
                    }
                    rows.add(new Delta(id,end,((Number)value).longValue(),decoded.tags()));
                    int bit = switch (id) {
                        case "REL-016" -> ACCEPTED;
                        case "RUN-011" -> INPUT;
                        case "RUN-012" -> OUTPUT;
                        default -> throw new Incomplete();
                    };
                    keys.computeIfAbsent(FixedBatchFormula.end(end), k -> new TreeMap<>())
                            .merge(rs.getString(1),bit,(a,b) -> a | b);
                }, system,Math.multiplyExact(q.from().getEpochSecond(),1_000_000_000L),
                Math.multiplyExact(q.to().getEpochSecond(),1_000_000_000L));
        List<Coverage> coverage = new ArrayList<>();
        for (Instant at=q.from().plusSeconds(300); !at.isAfter(q.to()); at=at.plusSeconds(300)) {
            var group = keys.getOrDefault(at,Map.of());
            List<String> accepted = new ArrayList<>();
            boolean verified = true;
            for (var entry : group.entrySet()) {
                if ((entry.getValue() & ACCEPTED) != 0) accepted.add(entry.getKey());
                if (entry.getValue() != (ACCEPTED | INPUT | OUTPUT)) verified = false;
            }
            var effective = List.copyOf(accepted);
            coverage.add(new Coverage(at,effective.isEmpty()?null:effective,effective,verified,true));
        }
        return new Window(rows,coverage);
    }
}
