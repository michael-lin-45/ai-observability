package com.observability.metrics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * AGT-002 for native APP chat. Only an atomic, verified roster and the matching
 * technical terminals establish a value. Business outcomes and unpaired
 * telemetry counts have no source adapter for this port.
 */
public final class NativeRunCohortQuery implements MetricQueryPort {
    private static final String SOURCE = "native-run-cohort-v1";
    private static final Duration BUCKET = Duration.ofMinutes(5);
    private static final Map<String, String> OWNERS = Map.of(
            "mbank-demo", "mobile-ai-bank-agent",
            "mobile-bank-jiuwen-java", "mobile-bank-jiuwen-java-workflow");

    private final Source source;
    private final Clock clock;

    public NativeRunCohortQuery(Source source) {
        this(source, Clock.systemUTC());
    }

    NativeRunCohortQuery(Source source, Clock clock) {
        this.source = source;
        this.clock = clock;
    }

    public static boolean includesNativeScope(MetricQuery query) {
        return "AGT-002".equals(query.metricId()) && query.hasResolvedSystemScope()
                && query.readableSystemKeys().stream().anyMatch(OWNERS::containsKey);
    }

    @Override
    public MetricQueryResult query(MetricQuery query) {
        List<String> scope = query.readableSystemKeys();
        if (!"AGT-002".equals(query.metricId()) || scope.size() != 1 || !OWNERS.containsKey(scope.get(0))) {
            return MetricQueryResult.waitingSource(query, SOURCE);
        }
        String system = scope.get(0);
        String producer = OWNERS.get(system);
        if (source == null || !"5m".equals(query.window()) || !query.from().isBefore(query.to())
                || !(query.tags().isEmpty() || query.tags().equals(Map.of("producer_id", producer)))) {
            return MetricQueryResult.waitingSource(query, SOURCE);
        }
        Optional<Snapshot> fetched = source.readVerified(system, producer, query.from(), query.to());
        Instant now = clock.instant();
        if (fetched.isEmpty()) {
            return MetricQueryResult.waitingSource(query, SOURCE);
        }
        Snapshot snapshot = fetched.get();
        Optional<Map<Run, Admission>> verifiedRoster = validateRoster(snapshot, query, now, system, producer);
        if (verifiedRoster.isEmpty()) {
            return MetricQueryResult.waitingSource(query, SOURCE);
        }
        Map<Run, Admission> admissions = verifiedRoster.get();
        Map<Run, Terminal> terminals = new HashMap<>();
        for (Terminal terminal : snapshot.terminals()) {
            Admission start = admissions.get(terminal.run());
            if (start == null || terminal.outcome() == null || terminal.at() == null
                    || terminal.at().isBefore(start.at()) || terminal.at().isAfter(snapshot.asOf())
                    || !putExact(terminals, terminal.run(), terminal)) {
                return MetricQueryResult.waitingSource(query, SOURCE);
            }
        }
        if (terminals.size() != admissions.size()) {
            return MetricQueryResult.waitingSource(query, SOURCE);
        }
        Map<Instant, Counts> windows = new TreeMap<>();
        for (Admission start : admissions.values()) {
            Instant end = bucketEnd(query.from(), query.to(), start.at());
            windows.computeIfAbsent(end, ignored -> new Counts()).add(terminals.get(start.run()).outcome());
        }
        if (windows.isEmpty()) {
            return MetricQueryResult.noData(query, SOURCE);
        }
        List<MetricPoint> points = windows.entrySet().stream()
                .map(entry -> entry.getValue().point(entry.getKey(), producer, system)).toList();
        return new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(), points,
                MetricDataStatus.FRESH, snapshot.asOf(), Duration.between(snapshot.asOf(), now).toSeconds(), SOURCE);
    }

    private static Optional<Map<Run, Admission>> validateRoster(
            Snapshot snapshot, MetricQuery query, Instant now, String system, String producer) {
        if (!system.equals(snapshot.system()) || !producer.equals(snapshot.producer())
                || !query.from().equals(snapshot.from()) || !query.to().equals(snapshot.to())
                || snapshot.asOf() == null || snapshot.asOf().isBefore(query.to()) || snapshot.asOf().isAfter(now)
                || snapshot.admittedCount() < 0) {
            return Optional.empty();
        }
        Map<Run, Admission> admitted = new HashMap<>();
        for (Admission start : snapshot.admissions()) {
            Run run = start.run();
            if (run == null || !system.equals(run.system()) || !producer.equals(run.producer())
                    || !safeId(run.sessionId()) || !safeId(run.acceptedRunId()) || start.at() == null
                    || !start.at().isAfter(query.from()) || start.at().isAfter(query.to())
                    || !putExact(admitted, run, start)) {
                return Optional.empty();
            }
        }
        return admitted.size() == snapshot.admittedCount() ? Optional.of(admitted) : Optional.empty();
    }

    private static boolean safeId(String value) {
        return value != null && !value.isBlank() && value.length() <= 128
                && value.chars().noneMatch(Character::isISOControl);
    }

    private static <V> boolean putExact(Map<Run, V> rows, Run run, V row) {
        V prior = rows.putIfAbsent(run, row);
        return prior == null || prior.equals(row);
    }

    private static Instant bucketEnd(Instant from, Instant to, Instant started) {
        Duration elapsed = Duration.between(from, started);
        long wholeBuckets = elapsed.dividedBy(BUCKET);
        if (!elapsed.equals(BUCKET.multipliedBy(wholeBuckets))) {
            wholeBuckets++;
        }
        Instant end = from.plus(BUCKET.multipliedBy(wholeBuckets));
        return end.isAfter(to) ? to : end;
    }

    private static final class Counts {
        private int started;
        private int succeeded;

        void add(TechnicalOutcome outcome) {
            started++;
            if (outcome == TechnicalOutcome.SUCCESS) succeeded++;
        }

        MetricPoint point(Instant timestamp, String producer, String system) {
            return new MetricPoint(timestamp, (double) succeeded / started, (double) started, null,
                    null, null, null, Map.of("producer_id", producer), system);
        }
    }

    /**
     * Implementations must attest producer ownership and complete admission
     * coverage before returning a single consistent snapshot. There is no
     * caller-facing ingress and no adapter from mbank_turn_outcome.
     */
    public interface Source {
        Optional<Snapshot> readVerified(String system, String producer, Instant from, Instant to);
    }

    public record Snapshot(String system, String producer, Instant from, Instant to, Instant asOf,
                           int admittedCount, List<Admission> admissions, List<Terminal> terminals) {
        public Snapshot {
            admissions = List.copyOf(admissions);
            terminals = List.copyOf(terminals);
        }
    }

    public record Run(String system, String producer, String sessionId, String acceptedRunId) { }

    public record Admission(Run run, Instant at) { }

    public record Terminal(Run run, Instant at, TechnicalOutcome outcome) { }

    public enum TechnicalOutcome { SUCCESS, FAILURE, CANCELLED }
}
