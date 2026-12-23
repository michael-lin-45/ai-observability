package com.observability.metrics;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import static com.observability.metrics.FixedBatchQuery.*;

final class FixedBatchFormula {
    static Instant end(Instant at) {
        return Instant.ofEpochSecond((Math.floorDiv(at.minusNanos(1).getEpochSecond(),300)+1)*300);
    }

    static MetricQueryResult evaluate(MetricQuery q, Batch b, List<Delta> rows) {
        String source = "fixed-batch/" + b.revision();
        if (!RAW.contains(q.metricId())) return MetricQueryResult.waitingEvaluation(q, source);
        List<MetricPoint> points = new ArrayList<>();
        for (Instant at=q.from().plusSeconds(300); !at.isAfter(q.to()); at=at.plusSeconds(300)) {
            if (at.isAfter(b.completeThrough()) || b.asOf().isBefore(at.plusSeconds(120))) break;
            Long value = null;
            for (var d : rows) {
                if (at.equals(end(d.end())) && d.id().equals(q.metricId())
                        && d.tags().entrySet().containsAll(q.tags().entrySet())) {
                    value = Math.addExact(value == null ? 0L : value, d.amount());
                }
            }
            if (value != null) points.add(new MetricPoint(at,value.doubleValue(),null,null,null,null,null,q.tags(),b.system()));
        }
        if (points.isEmpty()) return MetricQueryResult.noData(q,source);
        return new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),points,MetricDataStatus.FRESH,b.asOf(),0,source);
    }
}
