package com.observability.metrics;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Authoritative 99-metric cross-system aggregation rule catalog (Topic 87 §6 & Attachment A).
 *
 * <p>Aligned 1-to-1 with {@code metric-catalog-v1.yaml} ({@code 2026-12-12.1}):
 * 52 {@code FACT}, 22 {@code SAMPLE}, 9 {@code IDENTITY}, 16 {@code DECISION} (= 99 total);
 * 58 {@code AVAILABLE}, 35 {@code WAITING_EXTERNAL}, 6 {@code WAITING_SOURCE}.</p>
 *
 * <p>Any metric ID not explicitly registered here returns {@link Optional#empty()} and is
 * refused for cross-system aggregation ({@code UNREGISTERED_AGGREGATION_RULE}, C15).</p>
 */
public final class MetricAggregationCatalog {

    public static final String RULE_VERSION = "87.1";

    public enum AggregationGate {
        FACT,
        SAMPLE,
        IDENTITY,
        DECISION
    }

    public enum AggregationOperator {
        /** Unique increment sum (re-transmissions deduplicated). */
        S,
        /** Business-key deduplicated count (ownerDomain + flowId). */
        D,
        /** Unified incident ID deduplicated count. */
        I,
        /** Unified anonymous user set union. */
        U,
        /** Cohort-scoped matched user set union / base cohort user set union. */
        F,
        /** Total unique count / unified anonymous user set union. */
        P,
        /** Denominator-weighted ratio: sum(num_i) / sum(den_i). */
        R,
        /** Attributed clicks / distinct visible exposures (may exceed 1.0). */
        J,
        /** Paired input + output token sum per system before cross-system sum. */
        T,
        /** Total RUN-014 / total REL-016 accepted turns. */
        N,
        /** Raw sample / compatible histogram latency distribution. */
        H,
        /** Score distribution (same scale & evaluator): mean & P10. */
        V,
        /** Per-turn multimodal token distribution: mean, P50, P90. */
        M,
        /** Time-aligned active concurrency sum -> max & P95. */
        G,
        /** Time-aligned 1m request rate sum / 60 -> max & P95. */
        K,
        /** Per-query retrieval metric (Precision@K, Recall@K, nDCG@K) weighted by valid queries. */
        E,
        /** Element-wise confusion matrix merge -> accuracy, precision, recall. */
        C,
        /** Per-class merge then equal-weight macro average. */
        X,
        /** Service-second weighted availability: sum(healthySec) / sum(scheduledSec). */
        L,
        /** Threat scenario matrix: scenarios covered by ALL applicable systems / union of applicable. */
        W
    }

    public enum DecisionStatus {
        NOT_APPLICABLE,
        /** Source code proves single consistent signal (QLT-011: 1 - rag.retrieval.hit_rate with count > 0). */
        EVIDENCE_CONFIRMED,
        /** Locked to SPLIT_ONLY on multi-system queries until explicitly approved. */
        DECISION_REQUIRED
    }

    public record AggregationRule(
            String metricId,
            AggregationGate gate,
            AggregationOperator operator,
            boolean allowPartialSample,
            DecisionStatus decisionStatus,
            String expectedCatalogStatus,
            String domain) {

        public String aggregationMethod() {
            return gate.name() + "_" + operator.name();
        }

        public boolean isDecisionLocked(Set<String> approvedDecisionMetrics) {
            if (decisionStatus != DecisionStatus.DECISION_REQUIRED) {
                return false;
            }
            return approvedDecisionMetrics == null || !approvedDecisionMetrics.contains(metricId);
        }
    }

    private static final Map<String, AggregationRule> RULES = buildCatalog();

    private MetricAggregationCatalog() {
    }

    public static Optional<AggregationRule> find(String metricId) {
        if (metricId == null || metricId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(RULES.get(metricId.trim()));
    }

    public static Map<String, AggregationRule> allRules() {
        return RULES;
    }

    public static boolean isDecisionLocked(String metricId, Set<String> approvedDecisionMetrics) {
        return find(metricId)
                .map(rule -> rule.isDecisionLocked(approvedDecisionMetrics))
                .orElse(false);
    }

    public static boolean isDecisionLocked(String metricId) {
        return isDecisionLocked(metricId, Set.of());
    }

    private static Map<String, AggregationRule> buildCatalog() {
        Map<String, AggregationRule> m = new LinkedHashMap<>(128);

        // ── USG · 运营 (13) ────────────────────────────────────────────────────
        put(m, "USG-001", AggregationGate.IDENTITY, AggregationOperator.U, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "USG");
        put(m, "USG-002", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "USG");
        put(m, "USG-003", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "USG");
        put(m, "USG-006", AggregationGate.IDENTITY, AggregationOperator.F, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "USG");
        put(m, "USG-007", AggregationGate.DECISION, AggregationOperator.F, false, DecisionStatus.DECISION_REQUIRED, "WAITING_EXTERNAL", "USG");
        put(m, "USG-008", AggregationGate.IDENTITY, AggregationOperator.U, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "USG");
        put(m, "USG-009", AggregationGate.IDENTITY, AggregationOperator.F, false, DecisionStatus.NOT_APPLICABLE, "WAITING_SOURCE", "USG");
        put(m, "USG-010", AggregationGate.DECISION, AggregationOperator.F, false, DecisionStatus.DECISION_REQUIRED, "WAITING_SOURCE", "USG");
        put(m, "USG-011", AggregationGate.IDENTITY, AggregationOperator.U, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "USG");
        put(m, "USG-014", AggregationGate.DECISION, AggregationOperator.R, false, DecisionStatus.DECISION_REQUIRED, "AVAILABLE", "USG");
        put(m, "USG-015", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "USG");
        put(m, "USG-016", AggregationGate.IDENTITY, AggregationOperator.P, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "USG");
        put(m, "USG-017", AggregationGate.IDENTITY, AggregationOperator.P, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "USG");

        // ── RUN · 性能 (18) ────────────────────────────────────────────────────
        put(m, "RUN-001", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-002", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-003", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-004", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-005", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-006", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-007", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-008", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-011", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-012", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-014", AggregationGate.FACT, AggregationOperator.T, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-015", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_SOURCE", "RUN");
        put(m, "RUN-016", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-017", AggregationGate.SAMPLE, AggregationOperator.G, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-021", AggregationGate.SAMPLE, AggregationOperator.M, false, DecisionStatus.NOT_APPLICABLE, "WAITING_SOURCE", "RUN");
        put(m, "RUN-024", AggregationGate.FACT, AggregationOperator.N, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-025", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "RUN");
        put(m, "RUN-026", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "WAITING_SOURCE", "RUN");

        // ── AGT · Agent (8) ────────────────────────────────────────────────────
        put(m, "AGT-001", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "AGT");
        put(m, "AGT-002", AggregationGate.DECISION, AggregationOperator.R, false, DecisionStatus.DECISION_REQUIRED, "AVAILABLE", "AGT");
        put(m, "AGT-004", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "AGT");
        put(m, "AGT-016", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "AGT");
        put(m, "AGT-017", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "AGT");
        put(m, "AGT-018", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "AGT");
        put(m, "AGT-019", AggregationGate.DECISION, AggregationOperator.R, false, DecisionStatus.DECISION_REQUIRED, "AVAILABLE", "AGT");
        put(m, "AGT-020", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "AGT");

        // ── REL · 可靠性 (10) ──────────────────────────────────────────────────
        put(m, "REL-001", AggregationGate.SAMPLE, AggregationOperator.K, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "REL");
        put(m, "REL-003", AggregationGate.DECISION, AggregationOperator.R, false, DecisionStatus.DECISION_REQUIRED, "AVAILABLE", "REL");
        put(m, "REL-005", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "REL");
        put(m, "REL-006", AggregationGate.DECISION, AggregationOperator.R, false, DecisionStatus.DECISION_REQUIRED, "AVAILABLE", "REL");
        put(m, "REL-007", AggregationGate.DECISION, AggregationOperator.L, false, DecisionStatus.DECISION_REQUIRED, "WAITING_EXTERNAL", "REL");
        put(m, "REL-010", AggregationGate.IDENTITY, AggregationOperator.I, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "REL");
        put(m, "REL-011", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "REL");
        put(m, "REL-015", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "REL");
        put(m, "REL-016", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "REL");
        put(m, "REL-018", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "REL");

        // ── QLT · 质量评测 (21) ────────────────────────────────────────────────
        put(m, "QLT-003", AggregationGate.FACT, AggregationOperator.C, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-004", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-007", AggregationGate.SAMPLE, AggregationOperator.E, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-008", AggregationGate.SAMPLE, AggregationOperator.E, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-010", AggregationGate.SAMPLE, AggregationOperator.E, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-011", AggregationGate.DECISION, AggregationOperator.R, false, DecisionStatus.EVIDENCE_CONFIRMED, "AVAILABLE", "QLT");
        put(m, "QLT-013", AggregationGate.SAMPLE, AggregationOperator.V, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-014", AggregationGate.FACT, AggregationOperator.X, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-016", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-018", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-019", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-020", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-021", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "QLT");
        put(m, "QLT-022", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "QLT");
        put(m, "QLT-023", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "QLT");
        put(m, "QLT-024", AggregationGate.DECISION, AggregationOperator.R, false, DecisionStatus.DECISION_REQUIRED, "AVAILABLE", "QLT");
        put(m, "QLT-025", AggregationGate.FACT, AggregationOperator.C, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-026", AggregationGate.FACT, AggregationOperator.C, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-027", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "QLT");
        put(m, "QLT-028", AggregationGate.SAMPLE, AggregationOperator.V, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "QLT");
        put(m, "QLT-031", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "QLT");

        // ── BUS · 业务 (13) ────────────────────────────────────────────────────
        put(m, "BUS-001", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");
        put(m, "BUS-002", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");
        put(m, "BUS-003", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");
        put(m, "BUS-007", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");
        put(m, "BUS-008", AggregationGate.DECISION, AggregationOperator.J, false, DecisionStatus.DECISION_REQUIRED, "AVAILABLE", "BUS");
        put(m, "BUS-009", AggregationGate.IDENTITY, AggregationOperator.U, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");
        put(m, "BUS-012", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");
        put(m, "BUS-015", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");
        put(m, "BUS-017", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");
        put(m, "BUS-018", AggregationGate.FACT, AggregationOperator.D, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");
        put(m, "BUS-019", AggregationGate.DECISION, AggregationOperator.R, false, DecisionStatus.DECISION_REQUIRED, "AVAILABLE", "BUS");
        put(m, "BUS-020", AggregationGate.DECISION, AggregationOperator.F, false, DecisionStatus.DECISION_REQUIRED, "WAITING_EXTERNAL", "BUS");
        put(m, "BUS-021", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "AVAILABLE", "BUS");

        // ── GOV · 治理 (16) ────────────────────────────────────────────────────
        put(m, "GOV-001", AggregationGate.FACT, AggregationOperator.S, true, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-002", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-003", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-004", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-005", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-006", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_SOURCE", "GOV");
        put(m, "GOV-007", AggregationGate.DECISION, AggregationOperator.W, false, DecisionStatus.DECISION_REQUIRED, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-008", AggregationGate.SAMPLE, AggregationOperator.H, true, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-009", AggregationGate.DECISION, AggregationOperator.R, false, DecisionStatus.DECISION_REQUIRED, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-010", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-011", AggregationGate.DECISION, AggregationOperator.L, false, DecisionStatus.DECISION_REQUIRED, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-012", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-013", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-014", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-015", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");
        put(m, "GOV-016", AggregationGate.FACT, AggregationOperator.R, false, DecisionStatus.NOT_APPLICABLE, "WAITING_EXTERNAL", "GOV");

        if (m.size() != 99) {
            throw new IllegalStateException("Expected exactly 99 aggregation rules, got " + m.size());
        }
        return Collections.unmodifiableMap(m);
    }

    private static void put(
            Map<String, AggregationRule> map,
            String metricId,
            AggregationGate gate,
            AggregationOperator operator,
            boolean allowPartialSample,
            DecisionStatus decisionStatus,
            String expectedCatalogStatus,
            String domain) {
        AggregationRule rule = new AggregationRule(
                metricId, gate, operator, allowPartialSample, decisionStatus, expectedCatalogStatus, domain);
        if (map.put(metricId, rule) != null) {
            throw new IllegalStateException("Duplicate aggregation rule for " + metricId);
        }
    }
}
