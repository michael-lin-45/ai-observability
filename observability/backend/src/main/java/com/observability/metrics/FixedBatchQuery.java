package com.observability.metrics;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Isolated, immutable reconciliation batches only. No client-supplied membership or watermark. */
@Component
@ConditionalOnProperty(name = "observability.metrics.fixed-batch.enabled", havingValue = "true")
public class FixedBatchQuery implements MetricQueryPort {
    private static final Duration MAX_DIRECT_WINDOW = Duration.ofDays(31);
    static final Set<String> RAW = Set.of("REL-016", "RUN-011", "RUN-012");
    private static final Set<String> IDS = Set.of("REL-016", "REL-001", "RUN-011", "RUN-012", "RUN-014", "RUN-024");
    private static final TypeReference<Map<String,String>> TAGS = new TypeReference<>() {};
    private final MetricFactRepository facts;
    private final BackendMetricCatalog catalog;
    private final ObjectMapper mapper;
    private final List<Batch> batches;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private OnlineMetricLedger online;

    record Proof(String fingerprint, String partition, int sequence, boolean zeroOrigin, String digest) {}
    record Coverage(Instant end, List<String> accepted, List<String> effective,
                    boolean verifiedUsage, boolean minuteResolution) {}
    record Batch(String system, String revision, String catalogVersion, String contentSha256,
                 Instant from, Instant to, Instant asOf, Instant completeThrough,
                 Map<String,Integer> lastSequence, List<Proof> proofs, List<Coverage> coverage) {}
    record Delta(String id, Instant end, long amount, Map<String,String> tags) {}

    public FixedBatchQuery(MetricFactRepository facts, BackendMetricCatalog catalog, ObjectMapper mapper,
                           @Value("${observability.metrics.fixed-batch.manifest}") String manifest) throws IOException {
        this.facts = facts;
        this.catalog = catalog;
        this.mapper = mapper;
        batches = mapper.readValue(Path.of(manifest).toFile(), new TypeReference<>() {});
        for (Batch b : batches) {
            if (!b.revision().matches("[a-zA-Z0-9_-]{1,40}") || !aligned(b.from()) || !aligned(b.to())
                    || !b.from().isBefore(b.to()) || !aligned(b.completeThrough())
                    || b.completeThrough().isAfter(b.to())) throw new IllegalArgumentException("Invalid fixed batch");
        }
    }

    static boolean aligned(Instant at) {
        return at.getNano() == 0 && at.getEpochSecond() % 300 == 0;
    }

    public boolean supports(MetricQuery q) {
        return IDS.contains(q.metricId()) && "5m".equals(q.window());
    }

    @Override public MetricQueryResult query(MetricQuery q) {
        return queryAll(List.of(q)).get(q.metricId());
    }

    /** One statement and one catalog publication for all operands of a request. */
    public Map<String, MetricQueryResult> queryAll(List<MetricQuery> queries) {
        // Preflight the entire batch before selecting a ledger or loading an offline snapshot.
        // This bounds a single exact read, never the age of a fact or the ordinary trend route.
        var batch = List.copyOf(queries);
        batch.forEach(MetricQuery::readableSystemKeys);
        for (var q : batch) {
            if (supports(q) && Duration.between(q.from(), q.to()).compareTo(MAX_DIRECT_WINDOW) > 0) {
                throw new IllegalArgumentException("Exact 5m metric queries are limited to 31 days per window");
            }
        }
        return catalog.withStablePublication(() -> read(batch));
    }

    private Map<String, MetricQueryResult> read(List<MetricQuery> queries) {
        if (online != null && queries.stream().anyMatch(q -> q.readableSystemKeys().contains(online.system())))
            return online.read(queries, catalog);
        var results = new LinkedHashMap<String,MetricQueryResult>();
        var snapshots = new HashMap<Batch, Snapshot>();
        for (var q : queries) {
            var systems = q.readableSystemKeys();
            var matches = batches.stream().filter(b -> systems.equals(List.of(b.system()))
                    && !q.from().isBefore(b.from()) && !q.to().isAfter(b.to())).toList();
            var result = MetricQueryResult.waitingSource(q, "fixed-batch/uncovered");
            if (supports(q) && matches.size() == 1 && aligned(q.from()) && aligned(q.to())) {
                Batch b = matches.get(0);
                if (b.catalogVersion().equals(catalog.catalogVersion()) && b.contentSha256().equals(catalog.contentSha256())) {
                    Snapshot snapshot = snapshots.computeIfAbsent(b, this::snapshot);
                    try {
                        result = snapshot.failure() == null ? FixedBatchFormula.evaluate(q, b, snapshot.rows())
                                : MetricQueryResult.empty(q, snapshot.failure(), "fixed-batch/incomplete");
                    } catch (Incomplete ex) {
                        result = MetricQueryResult.waitingEvaluation(q, "fixed-batch/incomplete");
                    } catch (RuntimeException ex) {
                        result = MetricQueryResult.unavailable(q, "fixed-batch/unavailable");
                    }
                }
            }
            results.put(q.metricId(), result);
        }
        return results;
    }

    private record Snapshot(List<Delta> rows, MetricDataStatus failure) {}

    private Snapshot snapshot(Batch b) {
        try {
            return new Snapshot(load(b), null);
        } catch (Incomplete ex) {
            return new Snapshot(List.of(), MetricDataStatus.WAITING_EVALUATION);
        } catch (RuntimeException ex) {
            return new Snapshot(List.of(), MetricDataStatus.UNAVAILABLE);
        }
    }

    private List<Delta> load(Batch b) {
        Map<String,Proof> expected = new HashMap<>();
        Map<String,Set<Integer>> seen = new HashMap<>();
        for (Proof p : b.proofs()) {
            require(expected.put(p.fingerprint(),p) == null);
            require(p.sequence() > 0 && p.sequence() <= b.lastSequence().getOrDefault(p.partition(),0));
            require(seen.computeIfAbsent(p.partition(), k -> new HashSet<>()).add(p.sequence()));
        }
        b.lastSequence().forEach((k,n) -> require(n > 0 && seen.getOrDefault(k,Set.of()).size() == n));
        var rows = facts.findBySystemKeyAndMetricIdInAndWindowEndGreaterThanAndWindowEndLessThanEqualOrderByWindowEndAsc(
                b.system(), RAW, b.from(), b.to());
        List<Delta> values = new ArrayList<>();
        record Series(String id, String source, String partition, Map<String,String> tags) {}
        Map<Series,MetricFact> previous = new HashMap<>();
        for (var row : rows) {
            Proof proof = expected.remove(row.getFingerprint());
            require(proof != null && b.system().equals(row.getSystemKey()) && row.getStatus() == MetricDataStatus.FRESH
                    && row.getInstrument() == MetricInstrument.COUNTER && "raw".equals(row.getAggWindow())
                    && !row.getIngestedAt().isAfter(b.asOf()) && digest(row).equals(proof.digest()));
            String id = row.getMetricId();
            var descriptor = catalog.describe(id);
            Map<String,String> tags;
            try {
                tags = mapper.readValue(row.getTagsJson(), TAGS);
            } catch (IOException ex) {
                throw new Incomplete();
            }
            require(descriptor.canonicalName().equals(row.getCanonicalName())
                    && tags.entrySet().containsAll(descriptor.fixedTags().entrySet()));
            Double value = row.getValue();
            require(value != null && value >= 0 && value < (1L<<53) && value == Math.rint(value));
            long amount = value.longValue();
            if (row.getTemporality() == MetricAggregationTemporality.CUMULATIVE) {
                require(row.getSourceSeriesKey() != null && !row.getSourceSeriesKey().isBlank());
                var key = new Series(id, row.getSourceSeriesKey(), proof.partition(), tags);
                MetricFact prior = previous.put(key, row);
                if (prior == null) {
                    if (!proof.zeroOrigin()) continue;
                    require(!row.getWindowStart().isBefore(b.from()));
                } else {
                    require(!proof.zeroOrigin() && prior.getWindowEnd().isBefore(row.getWindowEnd()));
                    require(!prior.getWindowEnd().isBefore(FixedBatchFormula.end(row.getWindowEnd()).minusSeconds(300)));
                    amount -= prior.getValue().longValue();
                    require(amount >= 0);
                }
            } else {
                require(row.getTemporality() == MetricAggregationTemporality.DELTA);
            }
            values.add(new Delta(id, row.getWindowEnd(), amount, tags));
        }
        require(expected.isEmpty());
        return List.copyOf(values);
    }

    static String digest(MetricFact row) {
        String input = String.join("\n", row.getSystemKey(), row.getMetricId(), row.getFingerprint(),
                row.getWindowStart().toString(), row.getWindowEnd().toString(), row.getTemporality().name(),
                row.getValue().toString(), row.getTagsJson(), row.getSourceSeriesKey(), row.getSource());
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(hash.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static void require(boolean valid) {
        if (!valid) throw new Incomplete();
    }
    static final class Incomplete extends RuntimeException {}
}
