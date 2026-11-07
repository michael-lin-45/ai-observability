package com.observability.metrics;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/** Derivation stays per system; a ratio/quantile is never averaged across systems. */
public final class ScopedMetricQueryResults {
    private ScopedMetricQueryResults() { }
    public static MetricQueryResult queryEachSystem(MetricQuery target,Function<MetricQuery,MetricQueryResult> source) {
        List<MetricPoint> points=new ArrayList<>();
        Instant updated=null;
        long freshness=-1;
        MetricDataStatus status=null;
        Map<String,MetricDataStatus> states=new TreeMap<>();
        String sourceName="scoped-derived";
        String incompleteTimerSource=null;
        for(String system:target.readableSystemKeys()) {
            MetricQueryResult result=source.apply(target.withSystemKey(system).withGrantedSystemKeys(List.of(system)));
            states.put(system,result.status());
            if(status==null || severity(result.status())>severity(status)) status=result.status();
            sourceName=result.source();
            if(SqlMetricQueryAdapter.INCOMPLETE_TIMER_BASELINE_SOURCE.equals(result.source()))
                incompleteTimerSource=result.source();
            freshness=Math.max(freshness,result.freshnessSeconds());
            if(result.sourceUpdatedAt()!=null && (updated==null || result.sourceUpdatedAt().isBefore(updated))) updated=result.sourceUpdatedAt();
            if(!result.points().isEmpty()) {
                for(MetricPoint p:result.points()) {
                    Map<String,String> tags=new LinkedHashMap<>(p.tags()); tags.put("system_key",system);
                    points.add(new MetricPoint(p.timestamp(),p.value(),p.count(),p.sum(),p.p50(),p.p95(),p.p99(),tags,system));
                }
            }
        }
        // An all-systems view must not expose a healthy subset as the complete aggregate,
        // or let a later empty system overwrite the precise refusal diagnostic.
        if(incompleteTimerSource!=null) return new MetricQueryResult(target.metricId(),target.canonicalName(),
                target.window(),List.of(),MetricDataStatus.UNAVAILABLE,updated,freshness,incompleteTimerSource)
                .withSourceStates(states);
        points.sort(Comparator.comparing(MetricPoint::timestamp).thenComparing(MetricPoint::systemKey));
        return new MetricQueryResult(target.metricId(),target.canonicalName(),target.window(),points,
                status==null?MetricDataStatus.NO_DATA:status,updated,freshness,sourceName).withSourceStates(states);
    }
    private static int severity(MetricDataStatus status) {
        return switch(status) {
            case FRESH -> 0; case NO_DATA -> 1; case STALE -> 2; case WAITING_SOURCE -> 3;
            case WAITING_EVALUATION -> 4; case WAITING_EXTERNAL -> 5; case NOT_IMPLEMENTED -> 6; case UNAVAILABLE -> 7;
        };
    }
    public static MetricDataStatus strongest(Collection<MetricDataStatus> states) {
        return states.stream().max(Comparator.comparingInt(ScopedMetricQueryResults::severity)).orElse(MetricDataStatus.NO_DATA);
    }
}
