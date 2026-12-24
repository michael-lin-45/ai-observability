package com.observability.metrics;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/** Derivation stays per system. An empty system must not hide systems that reported. */
public final class ScopedMetricQueryResults {
    public static final String CONTAMINATED_SYSTEM_SCOPE_SOURCE = "CONTAMINATED_SYSTEM_SCOPE";

    private ScopedMetricQueryResults() { }

    public static String extractSystemKey(MetricPoint point) {
        if (point == null) {
            return null;
        }
        if (point.systemKey() != null && !point.systemKey().isBlank()) {
            return point.systemKey().trim();
        }
        if (point.tags() != null) {
            String tagged = point.tags().get("system_key");
            if (tagged != null && !tagged.isBlank()) {
                return tagged.trim();
            }
        }
        return null;
    }

    /**
     * Defense against polluted or unscoped sub-query results (Topic 87 §4.2, B14):
     * every point returned for a scoped human query must carry a non-blank {@code systemKey}
     * strictly inside {@code query.readableSystemKeys()}. Any unscoped or foreign-system point
     * causes the entire result to fail closed as {@code UNAVAILABLE} with
     * {@code CONTAMINATED_SYSTEM_SCOPE} rather than returning a polluted aggregate.
     */
    public static MetricQueryResult verifyPointsWithinScope(MetricQuery query, MetricQueryResult result) {
        if (query == null || !query.hasResolvedSystemScope() || result == null
                || result.points() == null || result.points().isEmpty()) {
            return result;
        }
        List<String> readable = query.readableSystemKeys();
        Set<String> allowed = new HashSet<>(readable);
        for (MetricPoint point : result.points()) {
            String pointSystem = extractSystemKey(point);
            if (pointSystem == null || !allowed.contains(pointSystem)) {
                Map<String, MetricDataStatus> states = new TreeMap<>();
                for (String sys : readable) {
                    states.put(sys, MetricDataStatus.UNAVAILABLE);
                }
                return MetricQueryResult.unavailable(query, CONTAMINATED_SYSTEM_SCOPE_SOURCE)
                        .withSourceStates(states);
            }
        }
        return result;
    }
    public static MetricQueryResult queryEachSystem(MetricQuery target,Function<MetricQuery,MetricQueryResult> source) {
        List<MetricPoint> points=new ArrayList<>();
        Instant updated=null;
        long freshness=-1;
        Map<String,MetricDataStatus> states=new TreeMap<>();
        Set<String> reporting=new TreeSet<>();
        // Timing of the reporting systems that are FRESH; used when they decide the merged state.
        Instant freshUpdated=null;
        long freshFreshness=-1;
        String sourceName="scoped-derived";
        String incompleteTimerSource=null;
        for(String system:target.readableSystemKeys()) {
            MetricQuery scopedQuery = target.withSystemKey(system).withGrantedSystemKeys(List.of(system));
            MetricQueryResult result=verifyPointsWithinScope(scopedQuery, source.apply(scopedQuery));
            states.put(system,result.status());
            sourceName=result.source();
            if(SqlMetricQueryAdapter.INCOMPLETE_TIMER_BASELINE_SOURCE.equals(result.source())
                    || CONTAMINATED_SYSTEM_SCOPE_SOURCE.equals(result.source()))
                incompleteTimerSource=result.source();
            freshness=Math.max(freshness,result.freshnessSeconds());
            if(result.sourceUpdatedAt()!=null && (updated==null || result.sourceUpdatedAt().isBefore(updated))) updated=result.sourceUpdatedAt();
            if(!result.points().isEmpty()) {
                reporting.add(system);
                if(result.status()==MetricDataStatus.FRESH) {
                    freshFreshness=Math.max(freshFreshness,result.freshnessSeconds());
                    if(result.sourceUpdatedAt()!=null && (freshUpdated==null || result.sourceUpdatedAt().isBefore(freshUpdated)))
                        freshUpdated=result.sourceUpdatedAt();
                }
                for(MetricPoint p:result.points()) {
                    Map<String,String> tags=new LinkedHashMap<>(p.tags()); tags.put("system_key",system);
                    points.add(new MetricPoint(p.timestamp(),p.value(),p.count(),p.sum(),p.p50(),p.p95(),p.p99(),tags,system,p.sourceContract()));
                }
            }
        }
        // UNAVAILABLE still outranks a sibling that returned points.
        if(incompleteTimerSource!=null) return new MetricQueryResult(target.metricId(),target.canonicalName(),
                target.window(),List.of(),MetricDataStatus.UNAVAILABLE,updated,freshness,incompleteTimerSource)
                .withSourceStates(states);
        points.sort(Comparator.comparing(MetricPoint::timestamp).thenComparing(MetricPoint::systemKey));
        MetricDataStatus status=overall(states,reporting);
        // A FRESH merged result is only as old as the systems that reported FRESH; a stale or
        // waiting sibling must not lend it its age.
        if(status==MetricDataStatus.FRESH && freshUpdated!=null) { updated=freshUpdated; freshness=freshFreshness; }
        return new MetricQueryResult(target.metricId(),target.canonicalName(),target.window(),points,
                status,updated,freshness,sourceName).withSourceStates(states);
    }
    private static int severity(MetricDataStatus status) {
        return switch(status) {
            case NO_DATA -> 0; case FRESH -> 1; case STALE -> 2; case WAITING_SOURCE -> 3;
            case WAITING_EVALUATION -> 4; case WAITING_EXTERNAL -> 5; case NOT_IMPLEMENTED -> 6; case UNAVAILABLE -> 7;
        };
    }
    public static MetricDataStatus strongest(Collection<MetricDataStatus> states) {
        return states.stream().max(Comparator.comparingInt(ScopedMetricQueryResults::severity)).orElse(MetricDataStatus.NO_DATA);
    }
    /** Systems that returned points in the queried period. */
    public static Set<String> reportingSystems(Collection<MetricPoint> points) {
        Set<String> systems=new TreeSet<>();
        for(MetricPoint point:points==null?List.<MetricPoint>of():points) if(point.systemKey()!=null) systems.add(point.systemKey());
        return systems;
    }
    /**
     * All-systems state, decided 2026-12-13: a valid value in the period is data. Systems that
     * returned points decide the state, and any reporting FRESH system keeps the merged result
     * FRESH, so a sibling without values (NO_DATA, WAITING_*) or with only old values (STALE)
     * no longer replaces it. A system that could not be queried, or a metric that is not
     * implemented, still outranks a reporting sibling. Each system keeps its own state in
     * {@code source_states}; nothing is rewritten per system here.
     */
    public static MetricDataStatus overall(Map<String,MetricDataStatus> states,Set<String> reporting) {
        if(states==null||states.isEmpty()) return MetricDataStatus.NO_DATA;
        if(states.containsValue(MetricDataStatus.UNAVAILABLE)||states.containsValue(MetricDataStatus.NOT_IMPLEMENTED))
            return strongest(states.values());
        List<MetricDataStatus> reported=new ArrayList<>();
        for(String system:reporting==null?Set.<String>of():reporting) {
            MetricDataStatus state=states.get(system);
            if(state!=null) reported.add(state);
        }
        if(reported.isEmpty()) return strongest(states.values());
        return reported.contains(MetricDataStatus.FRESH)?MetricDataStatus.FRESH:strongest(reported);
    }
}
