package com.observability.metrics;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static com.observability.metrics.FixedBatchQuery.*;

/** Pure evaluation over one sealed, authorized set. No second lookup for a derived operand. */
final class FixedBatchFormula {
    private static final String INPUT = "RUN-011", OUTPUT = "RUN-012", REQUEST = "REL-016";
    private static final long MAX_SAFE = (1L << 53) - 1;

    static Instant end(Instant at) {
        return ceiling(at, 300);
    }

    private static Instant ceiling(Instant at, int seconds) {
        return Instant.ofEpochSecond((Math.floorDiv(at.minusNanos(1).getEpochSecond(), seconds) + 1) * seconds);
    }

    private static long add(long a, long b) {
        long value = Math.addExact(a, b);
        require(value <= MAX_SAFE);
        return value;
    }

    private static Long total(List<Delta> rows, String id, Map<String,String> filters) {
        Long sum = null;
        for (Delta d : rows) {
            if (id.equals(d.id()) && d.tags().entrySet().containsAll(filters.entrySet())) {
                sum = add(sum == null ? 0 : sum, d.amount());
            }
        }
        return sum;
    }

    private record Reading(long sum, long count) {
        double value() { return (double)sum / count; }
    }

    private static Reading bucket(MetricQuery q, List<Delta> rows, Coverage c) {
        String id = q.metricId();
        if (RAW.contains(id)) {
            Long sum = total(rows, id, q.tags());
            return sum == null ? null : new Reading(sum, 1);
        }
        require(q.tags().isEmpty());
        if ("REL-001".equals(id)) {
            if (!c.minuteResolution()) return null;
            Map<Instant,Long> minutes = new HashMap<>();
            for (Delta d : rows) {
                if (REQUEST.equals(d.id())) minutes.merge(ceiling(d.end(),60), d.amount(), FixedBatchFormula::add);
            }
            return minutes.isEmpty() ? null : new Reading(Collections.max(minutes.values()), 60);
        }
        Long in = total(rows, INPUT, Map.of());
        Long out = total(rows, OUTPUT, Map.of());
        if (in == null && out == null && c.effective().isEmpty()) return null;
        require(c.verifiedUsage() && in != null && out != null);
        long tokens = add(in, out);
        if ("RUN-014".equals(id)) return new Reading(tokens, 1);
        if (c.effective().isEmpty()) return null;
        require(c.accepted() != null && c.accepted().containsAll(c.effective()));
        return new Reading(tokens, c.effective().size());
    }

    // Only unfiltered evidence belongs here. A metric's tags, closure and formula stay per query.
    record Prepared(Batch batch, Map<Instant,List<Delta>> groups, Map<Instant,Coverage> coverage) {}

    static Prepared prepare(Batch b, List<Delta> rows) {
        var groups = rows.stream().collect(Collectors.groupingBy(d -> end(d.end())));
        var coverage = new HashMap<Instant,Coverage>();
        var unique = new HashSet<String>();
        for (var c : b.coverage()) {
            require(coverage.put(c.end(), c) == null && aligned(c.end())
                    && c.end().isAfter(b.from()) && !c.end().isAfter(b.to()));
            require(new HashSet<>(c.effective()).size() == c.effective().size());
            if (c.accepted() != null) {
                for (String key : c.accepted()) require(!key.isBlank() && unique.add(key));
                require(c.accepted().containsAll(c.effective()));
                Long count = total(groups.getOrDefault(c.end(), List.of()), REQUEST, Map.of());
                require(count != null && count == c.accepted().size());
            }
        }
        return new Prepared(b,groups,coverage);
    }

    static MetricQueryResult evaluate(MetricQuery q, Batch b, List<Delta> rows) {
        return evaluate(q,prepare(b,rows));
    }

    static MetricQueryResult evaluate(MetricQuery q, Prepared prepared) {
        Batch b = prepared.batch();
        var groups = prepared.groups();
        var coverage = prepared.coverage();
        String source = "fixed-batch/" + b.revision();
        String id = q.metricId();
        boolean average = "RUN-024".equals(id);
        boolean peak = "REL-001".equals(id);
        List<MetricPoint> points = new ArrayList<>();
        long sum = 0, denominator = 0;
        Instant closed = q.from();
        for (Instant at = q.from().plusSeconds(300); !at.isAfter(q.to()); at = at.plusSeconds(300)) {
            if (at.isAfter(b.completeThrough()) || b.asOf().isBefore(at.plusSeconds(120))) break;
            Coverage c = coverage.get(at);
            require(c != null);
            closed = at;
            var data = groups.getOrDefault(at, List.of());
            if (peak && !c.minuteResolution() && total(data, REQUEST, Map.of()) != null)
                return MetricQueryResult.waitingSource(q, source);
            // Time closure does not attest usage. A missing eligible bucket invalidates
            // the whole token cohort, even when a different bucket has both operands.
            if (!peak && !REQUEST.equals(id) && !c.effective().isEmpty()
                    && (!c.verifiedUsage() || total(data, INPUT, Map.of()) == null
                    || total(data, OUTPUT, Map.of()) == null)) {
                return MetricQueryResult.waitingSource(q, source);
            }
            Reading value = bucket(q, data, c);
            if (value == null) continue;
            sum = peak ? Math.max(sum, value.sum()) : add(sum, value.sum());
            denominator = average ? add(denominator, value.count()) : value.count();
            points.add(new MetricPoint(at, value.value(), average ? (double)value.count() : null,
                    average ? (double)value.sum() : null, null, null, null, q.tags(), b.system()));
        }
        if (closed.equals(q.from()) && closed.isBefore(q.to()))
            return MetricQueryResult.waitingEvaluation(q, source);
        if (points.isEmpty()) return MetricQueryResult.noData(q, source);
        String aggregation = average ? "COHORT_MEAN" : peak ? "MAX_MINUTE_RATE" : "SUM";
        String unit = average ? "Token/turn" : peak ? "req/s" : REQUEST.equals(id) ? "requests" : "Token";
        var state = closed.isBefore(q.to()) ? "PARTIAL" : "COMPLETE";
        var summary = new MetricRangeSummary(1, state, "PARTIAL".equals(state) ? "OPEN_BUCKET" : null,
                q.from(), closed, b.system(), (double)sum / denominator, average ? (double)denominator : null,
                average ? (double)sum : null, b.asOf(), 0, MetricDataStatus.FRESH, source, unit, aggregation, true, id);
        return new MetricQueryResult(id,q.canonicalName(),q.window(),points,MetricDataStatus.FRESH,b.asOf(),0,source)
                .withRangeSummary(summary);
    }
}
