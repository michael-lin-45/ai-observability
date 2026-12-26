package com.observability.dto;

import java.util.List;
import java.util.Map;

/**
 * Structured summary of collected logical model calls split strictly by kind
 * ({@code GENERATION}, {@code EMBEDDING}, {@code RERANK}, {@code RECOMMENDATION}).
 *
 * <p>Invariants:
 * <ul>
 *   <li>{@code dataScope} is always {@code "COLLECTED_CALLS"} (never a governed catalog metric).</li>
 *   <li>Auxiliary tokens are never added into generation totals; {@code hybridTokenTotal} is always {@code null}.</li>
 *   <li>Percentiles (P50/P95) are recomputed from raw sample durations, never averaged across groups.</li>
 *   <li>Overall failure rate is computed as summed failures / summed calls only when terminal definitions align.</li>
 *   <li>Missing or invalid usage is never coerced to {@code 0}.</li>
 * </ul>
 * </p>
 */
public record AuxModelSummaryVO(
        String dataScope,
        String modelKind,
        List<String> appliedSystems,
        String from,
        String to,
        Map<String, GroupSummary> groups,
        OverallSummary all,
        List<GapNote> gaps,
        int deduplicatedReplayCount,
        boolean truncated,
        List<AuxModelCallVO> calls
) {
    public record UsageCoverage(
            int reportedCount,
            int totalCalls,
            Double ratio,
            String label,
            int measuredCount,
            int partialCount,
            int unreportedCount,
            int invalidCount
    ) {}

    public record GroupSummary(
            String kind,
            int logicalCalls,
            int physicalAttempts,
            int retryCount,
            int failedCalls,
            int degradedEmptyCount,
            String terminalDefinition,
            Double failureRate,
            int latencySamples,
            Long latencyP50Ms,
            Long latencyP95Ms,
            String percentileMethod,
            UsageCoverage usageCoverage,
            Long inputTokens,
            Long outputTokens,
            Long totalTokens,
            Long partialReportedTotalTokens,
            String totalTokensStatus,
            String unit
    ) {}

    public record OverallSummary(
            int logicalCalls,
            int physicalAttempts,
            int retryCount,
            int failedCalls,
            int degradedEmptyCount,
            String terminalDefinition,
            boolean failureRateComparable,
            Double failureRate,
            int latencySamples,
            Long latencyP50Ms,
            Long latencyP95Ms,
            String percentileMethod,
            UsageCoverage usageCoverage,
            Long hybridTokenTotal,
            String tokenAggregationNote
    ) {}

    public record GapNote(String code, String kind, Integer count, String message) {}
}
