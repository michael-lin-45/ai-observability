package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.controller.MetricsQueryController;
import com.observability.dto.ApiResponse;
import com.observability.dto.MetricBatchQueryRequest;
import com.observability.model.BusinessEvent;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.RedisMetricsSnapshotRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeService;
import com.observability.service.AIInsightsService;
import com.observability.service.MetricsQueryService;
import com.observability.service.RedisMetricsService;
import com.observability.service.TraceQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * End-to-end verification for Topic 87 Phase P3 Cases C01–C15.
 */
class CrossSystemMetricAggregationTest {

    private static final Instant FROM = Instant.parse("2026-12-24T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-24T10:05:00Z");
    private static final String SYS_A = "sys-a";
    private static final String SYS_B = "sys-b";
    private static final String SYS_C = "sys-c";

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final CrossSystemMetricAggregator aggregator = new CrossSystemMetricAggregator();

    private MetricsQueryService newService(MetricQueryPort sqlPort) {
        MetricsQueryService service = new MetricsQueryService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                mock(RedisMetricsSnapshotRepository.class),
                mock(SpanRepository.class),
                new ObjectMapper(),
                mock(AIInsightsService.class),
                mock(TraceQueryService.class),
                catalog,
                new DerivedMetricEvaluator(),
                new MetricThresholdEvaluator());
        ReflectionTestUtils.invokeMethod(service, "configureGovernedMetricPorts",
                (MetricQueryPort) q -> MetricQueryResult.noData(q, "prom"), sqlPort, "sql");
        return service;
    }

    // ── C01: Weighted ratio & weighted latency mean (never average percentages or means) ──
    @Test
    void c01WeightedRatioAndWeightedLatencyMeanNeverAveragePerSystemValues() {
        // A: 1000 req, 10 fail (1%), mean 2000ms; B: 100 req, 10 fail (10%), mean 5000ms
        MetricQuery rel016Q = catalog.governQuery("REL-016", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricQueryResult rel016Raw = new MetricQueryResult("REL-016", rel016Q.canonicalName(), "5m",
                List.of(
                        new MetricPoint(TO, 1000.0, 1000.0, 1000.0, null, null, null, Map.of(), SYS_A),
                        new MetricPoint(TO, 100.0, 100.0, 100.0, null, null, null, Map.of(), SYS_B)),
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
        MetricQueryResult rel016Agg = aggregator.aggregate(rel016Q, catalog.describe("REL-016"), rel016Raw);
        assertThat(rel016Agg.coverage()).isEqualTo("FULL");
        assertThat(rel016Agg.aggregatedValue()).isCloseTo(1100.0, within(1e-6));

        // REL-005 error rate = 20 / 1100 (NOT 5.5%)
        MetricQuery rel005Q = catalog.governQuery("REL-005", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricQueryResult rel005Raw = new MetricQueryResult("REL-005", rel005Q.canonicalName(), "5m",
                List.of(
                        new MetricPoint(TO, 10.0 / 1000.0, 1000.0, 10.0, null, null, null, Map.of(), SYS_A),
                        new MetricPoint(TO, 10.0 / 100.0, 100.0, 10.0, null, null, null, Map.of(), SYS_B)),
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
        MetricQueryResult rel005Agg = aggregator.aggregate(rel005Q, catalog.describe("REL-005"), rel005Raw);
        assertThat(rel005Agg.coverage()).isEqualTo("FULL");
        assertThat(rel005Agg.aggregatedValue()).isCloseTo(20.0 / 1100.0, within(1e-6));
        assertThat(rel005Agg.aggregatedValue()).isNotCloseTo(0.055, within(1e-3));

        // RUN-002 weighted latency mean = (2000*1000 + 5000*100) / 1100 = 2500000 / 1100 ms (NOT 3500ms)
        MetricQuery run002Q = catalog.governQuery("RUN-002", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricQueryResult run002Raw = new MetricQueryResult("RUN-002", run002Q.canonicalName(), "5m",
                List.of(
                        new MetricPoint(TO, 2000.0, 1000.0, 2_000_000.0, null, null, null, Map.of(), SYS_A),
                        new MetricPoint(TO, 5000.0, 100.0, 500_000.0, null, null, null, Map.of(), SYS_B)),
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
        MetricQueryResult run002Agg = aggregator.aggregate(run002Q, catalog.describe("RUN-002"), run002Raw);
        assertThat(run002Agg.coverage()).isEqualTo("FULL");
        assertThat(run002Agg.aggregatedValue()).isCloseTo(2_500_000.0 / 1100.0, within(1e-6));
        assertThat(run002Agg.aggregatedValue()).isNotCloseTo(3500.0, within(1.0));
    }

    // ── C02: Real zero vs zero denominator (never 0% / Inf / NaN) ──
    @Test
    void c02RealZeroWithEvidenceVsZeroDenominatorUndefined() {
        var realZero = CrossSystemAggregationMath.operatorR(Map.of(
                SYS_A, new CrossSystemAggregationMath.RatioOperand(0.0, 10.0),
                SYS_B, new CrossSystemAggregationMath.RatioOperand(0.0, 0.0)), true);
        assertThat(realZero.valid()).isTrue();
        assertThat(realZero.value()).isEqualTo(0.0);

        var allZeroDenom = CrossSystemAggregationMath.operatorR(Map.of(
                SYS_A, new CrossSystemAggregationMath.RatioOperand(0.0, 0.0),
                SYS_B, new CrossSystemAggregationMath.RatioOperand(0.0, 0.0)), true);
        assertThat(allZeroDenom.valid()).isFalse();
        assertThat(allZeroDenom.value()).isNull();
        assertThat(allZeroDenom.rejectionReason()).isEqualTo("ZERO_DENOMINATOR");
    }

    // ── C03: Missing numerator on A or missing denominator on B -> refuse cross-system ratio ──
    @Test
    void c03MissingNumeratorOrDenominatorRefusesCrossSystemRatio() {
        var missingNumA = CrossSystemAggregationMath.operatorR(Map.of(
                SYS_A, new CrossSystemAggregationMath.RatioOperand(null, 10.0),
                SYS_B, new CrossSystemAggregationMath.RatioOperand(2.0, 4.0)), true);
        assertThat(missingNumA.valid()).isFalse();
        assertThat(missingNumA.rejectionReason()).isEqualTo("MISSING_OPERAND");

        var missingDenB = CrossSystemAggregationMath.operatorR(Map.of(
                SYS_A, new CrossSystemAggregationMath.RatioOperand(2.0, 10.0),
                SYS_B, new CrossSystemAggregationMath.RatioOperand(1.0, null)), true);
        assertThat(missingDenB.valid()).isFalse();
        assertThat(missingDenB.rejectionReason()).isEqualTo("MISSING_OPERAND");

        // Live aggregator: REL-005 missing count (denominator) on B -> SPLIT_ONLY / MISSING_OPERAND
        MetricQuery q = catalog.governQuery("REL-005", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricQueryResult raw = new MetricQueryResult("REL-005", q.canonicalName(), "5m",
                List.of(
                        new MetricPoint(TO, 0.2, 10.0, 2.0, null, null, null, Map.of(), SYS_A),
                        new MetricPoint(TO, 0.5, null, null, null, null, null, Map.of(), SYS_B)),
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
        MetricQueryResult agg = aggregator.aggregate(q, catalog.describe("REL-005"), raw);
        assertThat(agg.coverage()).isEqualTo("SPLIT_ONLY");
        assertThat(agg.aggregatedValue()).isNull();
        assertThat(agg.reason()).isEqualTo("MISSING_OPERAND");
    }

    // ── C04: Bare P95 refused; compatible histogram + sum + count succeeds ──
    @Test
    void c04BareQuantilesRefusedAndCompatibleHistogramSucceeds() {
        var bare = CrossSystemAggregationMath.operatorHBareQuantilesRefusal();
        assertThat(bare.valid()).isFalse();
        assertThat(bare.rejectionReason()).isEqualTo("MISSING_OPERAND");

        var hist = CrossSystemAggregationMath.operatorHHistogram(Map.of(
                SYS_A, new CrossSystemAggregationMath.HistogramInput(
                        "ms", List.of(50.0, 100.0, Double.POSITIVE_INFINITY), List.of(2L, 3L, 3L), 60.0, 3L),
                SYS_B, new CrossSystemAggregationMath.HistogramInput(
                        "ms", List.of(50.0, 100.0, Double.POSITIVE_INFINITY), List.of(0L, 1L, 1L), 100.0, 1L)));
        assertThat(hist.valid()).isTrue();
        assertThat(hist.value()).isCloseTo(40.0, within(1e-6));
        assertThat(hist.quantilesOrDetails().get("p50")).isCloseTo(50.0, within(1e-6));
        assertThat(hist.quantilesOrDetails().get("p95")).isBetween(50.0, 100.0);
    }

    // ── C05: Unit conversion s->ms once; incompatible bounds & reset rejected ──
    @Test
    void c05HistogramUnitConversionOnceAndIncompatibleBoundsOrResetRejected() {
        var converted = CrossSystemAggregationMath.operatorHHistogram(Map.of(
                SYS_A, new CrossSystemAggregationMath.HistogramInput(
                        "s", List.of(0.1, 0.5, Double.POSITIVE_INFINITY), List.of(2L, 3L, 3L), 0.3, 3L),
                SYS_B, new CrossSystemAggregationMath.HistogramInput(
                        "ms", List.of(100.0, 500.0, Double.POSITIVE_INFINITY), List.of(1L, 2L, 2L), 300.0, 2L)));
        assertThat(converted.valid()).isTrue();
        // (300ms + 300ms) / 5 = 120ms (never double-scaled)
        assertThat(converted.value()).isCloseTo(120.0, within(1e-6));

        var incompatible = CrossSystemAggregationMath.operatorHHistogram(Map.of(
                SYS_A, new CrossSystemAggregationMath.HistogramInput(
                        "ms", List.of(50.0, 100.0, Double.POSITIVE_INFINITY), List.of(1L, 2L, 2L), 100.0, 2L),
                SYS_B, new CrossSystemAggregationMath.HistogramInput(
                        "ms", List.of(100.0, 200.0, Double.POSITIVE_INFINITY), List.of(1L, 2L, 2L), 200.0, 2L)));
        assertThat(incompatible.valid()).isFalse();
        assertThat(incompatible.rejectionReason()).isEqualTo("INCOMPATIBLE_BUCKETS");

        var reset = CrossSystemAggregationMath.operatorHHistogram(Map.of(
                SYS_A, new CrossSystemAggregationMath.HistogramInput(
                        "ms", List.of(50.0, 100.0, Double.POSITIVE_INFINITY), List.of(5L, 2L, 2L), 100.0, 2L)));
        assertThat(reset.valid()).isFalse();
        assertThat(reset.rejectionReason()).isEqualTo("COUNTER_RESET_UNRESOLVED");
    }

    // ── C06: RUN-004 A=180ms, B missing -> PARTIAL 180; B non-streaming -> NOT_APPLICABLE; B UNAVAILABLE -> UNAVAILABLE ──
    @Test
    void c06Run004PartialMissingSamplesNotApplicableAndSourceUnavailable() {
        MetricQuery q = catalog.governQuery("RUN-004", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));

        // 1. B has no samples -> PARTIAL, aggregatedValue=null, partialValue=180, contributing=[A], missing={B: MISSING_SAMPLES}
        MetricQueryResult bNoData = new MetricQueryResult("RUN-004", q.canonicalName(), "5m",
                List.of(new MetricPoint(TO, 180.0, 5.0, 900.0, 150.0, 220.0, 260.0, Map.of(), SYS_A)),
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.NO_DATA));
        MetricQueryResult partialMissing = aggregator.aggregate(q, catalog.describe("RUN-004"), bNoData);
        assertThat(partialMissing.coverage()).isEqualTo("PARTIAL");
        assertThat(partialMissing.aggregatedValue()).isNull();
        assertThat(partialMissing.partialValue()).isCloseTo(180.0, within(1e-6));
        assertThat(partialMissing.contributingSystems()).containsExactly(SYS_A);
        assertThat(partialMissing.missingSystems()).containsEntry(SYS_B, "MISSING_SAMPLES");
        assertThat(partialMissing.reason()).isEqualTo("MISSING_SAMPLES");

        // 2. B is explicitly non-streaming (NOT_APPLICABLE) -> PARTIAL, partialValue=180, reason=NOT_APPLICABLE
        MetricQueryResult partialNotApplicable = aggregator.aggregate(
                q, catalog.describe("RUN-004"), bNoData, Set.of(), Map.of(SYS_B, "NOT_APPLICABLE"));
        assertThat(partialNotApplicable.coverage()).isEqualTo("PARTIAL");
        assertThat(partialNotApplicable.aggregatedValue()).isNull();
        assertThat(partialNotApplicable.partialValue()).isCloseTo(180.0, within(1e-6));
        assertThat(partialNotApplicable.missingSystems()).containsEntry(SYS_B, "NOT_APPLICABLE");
        assertThat(partialNotApplicable.reason()).isEqualTo("NOT_APPLICABLE");

        // 3. B source is UNAVAILABLE -> UNAVAILABLE, aggregatedValue=null, partialValue=null, reason=SOURCE_UNAVAILABLE
        MetricQueryResult bUnavailable = new MetricQueryResult("RUN-004", q.canonicalName(), "5m",
                List.of(new MetricPoint(TO, 180.0, 5.0, 900.0, 150.0, 220.0, 260.0, Map.of(), SYS_A)),
                MetricDataStatus.UNAVAILABLE, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.UNAVAILABLE));
        MetricQueryResult unavailResult = aggregator.aggregate(q, catalog.describe("RUN-004"), bUnavailable);
        assertThat(unavailResult.coverage()).isEqualTo("UNAVAILABLE");
        assertThat(unavailResult.aggregatedValue()).isNull();
        assertThat(unavailResult.partialValue()).isNull();
        assertThat(unavailResult.reason()).isEqualTo("SOURCE_UNAVAILABLE");
    }

    // ── C07: UV union with unified anonymous key vs SPLIT_ONLY + perSystemSumHint without it ──
    @Test
    void c07UvUnionWithUnifiedIdentityVsSplitOnlyWithSumHintWithoutIt() {
        var unified = CrossSystemAggregationMath.operatorU(
                Map.of(SYS_A, Set.of("u1", "u2"), SYS_B, Set.of("u2", "u3")), true);
        assertThat(unified.valid()).isTrue();
        assertThat(unified.value()).isEqualTo(3.0);

        var unmapped = CrossSystemAggregationMath.operatorU(
                Map.of(SYS_A, Set.of("u1", "u2"), SYS_B, Set.of("u2", "u3")), false);
        assertThat(unmapped.valid()).isFalse();
        assertThat(unmapped.rejectionReason()).isEqualTo("MISSING_UNIFIED_IDENTITY");
        assertThat(unmapped.perSystemSumHint()).isEqualTo(4.0);

        // Live aggregator on USG-001 without unified identity
        MetricQuery q = catalog.governQuery("USG-001", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricQueryResult raw = new MetricQueryResult("USG-001", q.canonicalName(), "5m",
                List.of(
                        new MetricPoint(TO, 2.0, null, null, null, null, null, Map.of(), SYS_A),
                        new MetricPoint(TO, 2.0, null, null, null, null, null, Map.of(), SYS_B)),
                MetricDataStatus.FRESH, TO, 0, "business-event", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
        MetricQueryResult agg = aggregator.aggregate(q, catalog.describe("USG-001"), raw);
        assertThat(agg.coverage()).isEqualTo("SPLIT_ONLY");
        assertThat(agg.aggregatedValue()).isNull();
        assertThat(agg.reason()).isEqualTo("MISSING_UNIFIED_IDENTITY");
        assertThat(agg.perSystemSumHint()).isEqualTo(4.0);
        assertThat(agg.perSystemValues()).containsKeys(SYS_A, SYS_B);
    }

    // ── C08 & C09: No cross-system A-visit+B-ask stitching, owner+flowId dedup, final feedback state ──
    @Test
    void c08AndC09CohortStitchingRefusedFlowDedupAndFinalFeedbackState() {
        // C08: User u1 visited A, asked in B (not in B's base visit cohort) -> rejected!
        var stitched = CrossSystemAggregationMath.operatorF(Map.of(
                SYS_A, new CrossSystemAggregationMath.UserCohort(Set.of(), Set.of("u1")),
                SYS_B, new CrossSystemAggregationMath.UserCohort(Set.of("u1"), Set.of("u2"))), true);
        assertThat(stitched.valid()).isFalse();
        assertThat(stitched.rejectionReason()).isEqualTo("CROSS_SYSTEM_COHORT_STITCHING");

        // C08: Same flowId in ownerDomain A replicated in B -> deduped to 3
        var flows = CrossSystemAggregationMath.operatorD(Map.of(
                SYS_A, List.of(
                        new CrossSystemAggregationMath.BusinessFlowKey("domainA", "f1"),
                        new CrossSystemAggregationMath.BusinessFlowKey("domainA", "f2")),
                SYS_B, List.of(
                        new CrossSystemAggregationMath.BusinessFlowKey("domainB", "f3"),
                        new CrossSystemAggregationMath.BusinessFlowKey("domainA", "f2"))));
        assertThat(flows.valid()).isTrue();
        assertThat(flows.value()).isEqualTo(3.0);

        // C09: BusinessEventFunnelQuery keeps per-system isolation & 24h conversion cohort
        BusinessEvent clickA = new BusinessEvent();
        clickA.setEventId("ev-click-1");
        clickA.setSystemKey(SYS_A);
        clickA.setProducer("prod-a");
        clickA.setEventType("mbank_result_card_click");
        clickA.setUserId("u1");
        clickA.setSessionId("sess-1");
        clickA.setTurnId("turn-1");
        clickA.setCardId("c1");
        clickA.setCardType("transfer");
        clickA.setExposureId("e1");
        clickA.setSearchId("s1");
        clickA.setCreatedAt(FROM.plusSeconds(30));

        BusinessEvent startA = new BusinessEvent();
        startA.setEventId("ev-start-1");
        startA.setSystemKey(SYS_A);
        startA.setProducer("prod-a");
        startA.setEventType("mbank_business_flow_started");
        startA.setUserId("u1");
        startA.setSessionId("sess-1");
        startA.setTurnId("turn-1");
        startA.setFlowId("flow-1");
        startA.setCardId("c1");
        startA.setCardType("transfer");
        startA.setBusinessType("TRANSFER");
        startA.setExposureId("e1");
        startA.setSearchId("s1");
        startA.setCreatedAt(FROM.plusSeconds(60));

        BusinessEvent completeA = new BusinessEvent();
        completeA.setEventId("ev-complete-1");
        completeA.setSystemKey(SYS_A);
        completeA.setProducer("prod-a");
        completeA.setEventType("mbank_business_flow_completed");
        completeA.setUserId("u1");
        completeA.setSessionId("sess-1");
        completeA.setTurnId("turn-1");
        completeA.setFlowId("flow-1");
        completeA.setBusinessType("TRANSFER");
        completeA.setResult("SUCCESS");
        completeA.setCreatedAt(FROM.plusSeconds(120));

        MetricQuery bus012Q = catalog.governQuery("BUS-012", null, FROM, TO, "5m", Map.of())
                .withSystemKey(SYS_A).withGrantedSystemKeys(List.of(SYS_A));
        MetricQueryResult bus012Res = BusinessEventFunnelQuery.evaluate(
                bus012Q, List.of(clickA, startA, completeA), TO, Duration.ofMinutes(10));
        assertThat(bus012Res.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(bus012Res.points()).isNotEmpty();
        assertThat(bus012Res.points().get(bus012Res.points().size() - 1).value()).isCloseTo(1.0, within(1e-6));
    }

    // ── C10: Asynchronous peaks -> align timestamps first, sum, then max; missing point != 0 ──
    @Test
    void c10AsynchronousPeaksAlignedBeforeMaxAndMissingPointNotZero() {
        Instant t1 = FROM.plusSeconds(60);
        Instant t2 = FROM.plusSeconds(120);
        // A peaks at t1 (8, 1), B peaks at t2 (2, 7) -> aligned sums (10, 8) -> max=10 (NOT 8+7=15!)
        var g = CrossSystemAggregationMath.operatorG(Map.of(
                SYS_A, Map.of(t1, 8.0, t2, 1.0),
                SYS_B, Map.of(t1, 2.0, t2, 7.0)));
        assertThat(g.valid()).isTrue();
        assertThat(g.value()).isEqualTo(10.0);
        assertThat(g.quantilesOrDetails().get("p95")).isEqualTo(10.0);

        // Missing t2 on B must NOT be padded as 0
        var gMissing = CrossSystemAggregationMath.operatorG(Map.of(
                SYS_A, Map.of(t1, 8.0, t2, 1.0),
                SYS_B, Map.of(t1, 2.0)));
        assertThat(gMissing.valid()).isFalse();
        assertThat(gMissing.rejectionReason()).isEqualTo("MISSING_OPERAND");

        // Live aggregator on RUN-017
        MetricQuery run017Q = catalog.governQuery("RUN-017", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricQueryResult raw = new MetricQueryResult("RUN-017", run017Q.canonicalName(), "5m",
                List.of(
                        new MetricPoint(t1, 8.0, null, null, null, null, null, Map.of(), SYS_A),
                        new MetricPoint(t2, 1.0, null, null, null, null, null, Map.of(), SYS_A),
                        new MetricPoint(t1, 2.0, null, null, null, null, null, Map.of(), SYS_B),
                        new MetricPoint(t2, 7.0, null, null, null, null, null, Map.of(), SYS_B)),
                MetricDataStatus.FRESH, t2, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
        MetricQueryResult agg = aggregator.aggregate(run017Q, catalog.describe("RUN-017"), raw);
        assertThat(agg.coverage()).isEqualTo("FULL");
        assertThat(agg.aggregatedValue()).isEqualTo(10.0);
    }

    // ── C11: RUN-014 paired input+output per system; RUN-024 denominator is REL-016 ──
    @Test
    void c11Run014RequiresPairedInputOutputPerSystemAndRun024UsesRel016() {
        var missingOut = CrossSystemAggregationMath.operatorT(Map.of(
                SYS_A, new CrossSystemAggregationMath.TokenPair(60.0, null),
                SYS_B, new CrossSystemAggregationMath.TokenPair(null, 10.0)));
        assertThat(missingOut.valid()).isFalse();
        assertThat(missingOut.rejectionReason()).isEqualTo("MISSING_OPERAND");

        var paired = CrossSystemAggregationMath.operatorT(Map.of(
                SYS_A, new CrossSystemAggregationMath.TokenPair(60.0, 10.0),
                SYS_B, new CrossSystemAggregationMath.TokenPair(20.0, 10.0)));
        assertThat(paired.valid()).isTrue();
        assertThat(paired.value()).isEqualTo(100.0);

        var run024WrongDenom = CrossSystemAggregationMath.operatorN(Map.of(
                SYS_A, new CrossSystemAggregationMath.RatioOperand(100.0, 10.0)), false);
        assertThat(run024WrongDenom.valid()).isFalse();
        assertThat(run024WrongDenom.rejectionReason()).isEqualTo("INCOMPATIBLE_DEFINITION");

        var run024Ok = CrossSystemAggregationMath.operatorN(Map.of(
                SYS_A, new CrossSystemAggregationMath.RatioOperand(100.0, 10.0),
                SYS_B, new CrossSystemAggregationMath.RatioOperand(80.0, 2.0)), true);
        assertThat(run024Ok.valid()).isTrue();
        assertThat(run024Ok.value()).isCloseTo(15.0, within(1e-6));
    }

    // ── C12: Cross-endpoint consistency (/query, /query/batch, /export) & cumulative ratio fix ──
    @Test
    void c12CrossEndpointConsistencyAndCumulativeSelectedPeriodRatioNoDoubleWeighting() {
        Instant t1 = FROM.plusSeconds(300);
        Instant t2 = FROM.plusSeconds(600);
        // Cumulative selected-period ratio BUS-003: at t1 A has 1/2, at t2 (cumulative) A has 2/10; B has 1/2
        // If naively summed across t1+t2, A would be (1+2)/(2+10)=3/12 instead of latest 2/10!
        MetricQueryPort sqlPort = q -> {
            if ("BUS-003".equals(q.metricId())) {
                return new MetricQueryResult(q.metricId(), q.canonicalName(), q.window(),
                        List.of(
                                new MetricPoint(t1, 0.5, 2.0, 1.0, null, null, null, Map.of(), SYS_A),
                                new MetricPoint(t2, 0.2, 10.0, 2.0, null, null, null, Map.of(), SYS_A),
                                new MetricPoint(t2, 0.5, 2.0, 1.0, null, null, null, Map.of(), SYS_B)),
                        MetricDataStatus.FRESH, t2, 0, "business-event", MetricThresholdStatus.UNKNOWN,
                        Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
            }
            return MetricQueryResult.noData(q, "sql");
        };
        MetricsQueryService service = newService(sqlPort);
        SystemScopeService scopeService = mock(SystemScopeService.class);
        SystemQueryScope scope = new SystemQueryScope(
                null, List.of(SYS_A, SYS_B), Set.of(SYS_A, SYS_B),
                "SUBSET", PermissionCodes.OBS_METRICS_READ, 1L, 1L, "r1", "a1:r1");
        when(scopeService.resolveScope(any(), anyString(), any(), any())).thenReturn(scope);

        MetricsQueryController controller = new MetricsQueryController(
                service, catalog, Duration.ofMinutes(1), scopeService);
        CurrentUserPrincipal principal = mock(CurrentUserPrincipal.class);

        ApiResponse<MetricQueryResult> singleResp = controller.queryGoverned(
                "BUS-003", null, FROM, t2, "5m", Map.of(), principal);
        MetricBatchQueryRequest batchReq = new MetricBatchQueryRequest(
                List.of("BUS-003"), FROM, t2, "5m", List.of(SYS_A, SYS_B), null, true);
        ApiResponse<Map<String, MetricQueryResult>> batchResp = controller.queryBatch(batchReq, principal);
        org.springframework.http.ResponseEntity<?> exportResp = controller.exportMetrics(batchReq, "json", principal, null);

        MetricQueryResult rSingle = singleResp.getData();
        MetricQueryResult rBatch = batchResp.getData().get("BUS-003");
        @SuppressWarnings("unchecked")
        ApiResponse<Map<String, MetricQueryResult>> exportBody =
                (ApiResponse<Map<String, MetricQueryResult>>) exportResp.getBody();
        MetricQueryResult rExport = exportBody.getData().get("BUS-003");

        // All 3 endpoints return identical governed result = (2 + 1) / (10 + 2) = 0.25!
        assertThat(rSingle.coverage()).isEqualTo("FULL");
        assertThat(rSingle.aggregatedValue()).isCloseTo(0.25, within(1e-6));
        assertThat(rSingle.ruleVersion()).isEqualTo("87.1");
        assertThat(rBatch.aggregatedValue()).isCloseTo(rSingle.aggregatedValue(), within(1e-9));
        assertThat(rExport.aggregatedValue()).isCloseTo(rSingle.aggregatedValue(), within(1e-9));
        assertThat(rBatch.coverage()).isEqualTo(rSingle.coverage());
        assertThat(rExport.coverage()).isEqualTo(rSingle.coverage());
        assertThat(rBatch.perSystemValues().get(SYS_A).count()).isEqualTo(10.0);
    }

    // ── C13: Stale point never marked FRESH ──
    @Test
    void c13StaleSourcePreservesStaleStatusWithoutClaimingFresh() {
        MetricQuery q = catalog.governQuery("REL-016", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricQueryResult raw = new MetricQueryResult("REL-016", q.canonicalName(), "5m",
                List.of(
                        new MetricPoint(TO, 7.0, 7.0, 7.0, null, null, null, Map.of(), SYS_A),
                        new MetricPoint(TO, 3.0, 3.0, 3.0, null, null, null, Map.of(), SYS_B)),
                MetricDataStatus.STALE, TO.minusSeconds(3600), 3600, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.STALE, SYS_B, MetricDataStatus.STALE));
        MetricQueryResult agg = aggregator.aggregate(q, catalog.describe("REL-016"), raw);
        assertThat(agg.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(agg.perSystemValues().get(SYS_A).status()).isEqualTo(MetricDataStatus.STALE);
    }

    // ── C14: Heterogeneous contracts refused + forged synonym tag CANNOT override sourceContract ──
    @Test
    void c14HeterogeneousContractsRefusedAndForgedSynonymTagCannotOverride() {
        for (String[] pair : List.of(
                new String[]{"AGT-002", "settled-turn-push-v1", "run002-completed-over-agt001"},
                new String[]{"REL-003", "ai.request.outcome.total", "run002-completed-over-rel016"},
                new String[]{"REL-006", "ai.request.outcome.total", "run002-completed-over-rel016"},
                new String[]{"BUS-019", "ai.business.retrieval.total", "qlt011-rag-hit-rate-fallback"})) {
            String metricId = pair[0];
            String contractA = pair[1];
            String contractB = pair[2];
            MetricQuery q = catalog.governQuery(metricId, null, FROM, TO, "5m", Map.of())
                    .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
            // Forged synonym tag claiming both are identical MUST NOT override actual sourceContract!
            Map<String, String> forgedTags = Map.of("synonym_contract", "forged-identical-contract");
            MetricQueryResult raw = new MetricQueryResult(metricId, q.canonicalName(), "5m",
                    List.of(
                            new MetricPoint(TO, 0.8, 10.0, 8.0, null, null, null, forgedTags, SYS_A, contractA),
                            new MetricPoint(TO, 0.5, 2.0, 1.0, null, null, null, forgedTags, SYS_B, contractB)),
                    MetricDataStatus.FRESH, TO, 0, "sql-derived", MetricThresholdStatus.UNKNOWN,
                    Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));

            // Even if the metric were approved in approvedDecisionMetrics, heterogeneous contracts MUST be refused!
            MetricQueryResult agg = aggregator.aggregate(
                    q, catalog.describe(metricId), raw, Set.of(metricId), Map.of());
            assertThat(agg.coverage()).as(metricId).isEqualTo("SPLIT_ONLY");
            assertThat(agg.aggregatedValue()).as(metricId).isNull();
            assertThat(agg.reason()).as(metricId).isEqualTo("INCOMPATIBLE_DEFINITION");
            assertThat(agg.perSystemValues().get(SYS_A).sourceContract()).isEqualTo(contractA);
            assertThat(agg.perSystemValues().get(SYS_B).sourceContract()).isEqualTo(contractB);
        }
    }

    // ── C15: Unregistered metric ID refused with UNREGISTERED_AGGREGATION_RULE ──
    @Test
    void c15UnregisteredMetricIdRefusedCrossSystem() {
        MetricQuery unknown = new MetricQuery("CUST-999", "custom.unregistered.metric", FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricQueryResult raw = new MetricQueryResult("CUST-999", "custom.unregistered.metric", "5m",
                List.of(
                        new MetricPoint(TO, 10.0, 10.0, 10.0, null, null, null, Map.of(), SYS_A),
                        new MetricPoint(TO, 20.0, 20.0, 20.0, null, null, null, Map.of(), SYS_B)),
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
        MetricQueryResult agg = aggregator.aggregate(unknown, null, raw);
        assertThat(agg.coverage()).isEqualTo("SPLIT_ONLY");
        assertThat(agg.aggregatedValue()).isNull();
        assertThat(agg.partialValue()).isNull();
        assertThat(agg.reason()).isEqualTo("UNREGISTERED_AGGREGATION_RULE");
        assertThat(agg.ruleVersion()).isEqualTo("87.1");
    }

    // ── Recording Rules Denominator Companion Check ──
    @Test
    void prometheusRecordingRulesIncludeCountDenominatorRulesForDerivedRatios() throws Exception {
        Path rulesPath = Path.of("..", "prometheus", "recording-rules.yml").toAbsolutePath().normalize();
        if (!Files.exists(rulesPath)) {
            rulesPath = Path.of("observability", "prometheus", "recording-rules.yml").toAbsolutePath().normalize();
        }
        String yaml = Files.readString(rulesPath);
        for (String metricId : List.of("AGT-002", "QLT-011", "AGT-019", "REL-003", "REL-006", "BUS-019", "QLT-024")) {
            String block = "metric_id: " + metricId + "\n          window: 5m\n          statistic: count";
            String blockCrlf = block.replace("\n", "\r\n");
            assertThat(yaml.contains(block) || yaml.contains(blockCrlf))
                    .as("recording-rules.yml must contain statistic: count denominator rule for %s", metricId)
                    .isTrue();
        }
    }
    @Test void reviewPeaksInDifferentMinutes() {
        var q=catalog.governQuery("REL-001",null,FROM,TO,"5m",Map.of()).withGrantedSystemKeys(List.of(SYS_A,SYS_B));
        var service=newService(src->{
            if(!"REL-016".equals(src.metricId()))return MetricQueryResult.noData(src,"sql");
            List<MetricPoint> pts=new java.util.ArrayList<>();
            for(String sys:src.readableSystemKeys()){
                double[] vs=sys.equals(SYS_A)?new double[]{600,60,0,0,0}:new double[]{60,480,0,0,0};
                for(int n=0;n<5;n++)pts.add(new MetricPoint(FROM.plusSeconds((n+1)*60),vs[n],vs[n],vs[n],null,null,null,Map.of(),sys));
            }
            return new MetricQueryResult(src.metricId(),src.canonicalName(),"1m",pts,MetricDataStatus.FRESH,TO,0,"sql",MetricThresholdStatus.UNKNOWN,Map.of());
        });
        var v=service.queryGoverned(q);
        System.out.println("REVIEW tps="+v.aggregatedValue()+" coverage="+v.coverage()+" pts="+v.points());
        assertThat(v.aggregatedValue()).isEqualTo(11.0);
    }
    @Test void reviewMissingFirstBucketWeight() {
        var q=catalog.governQuery("RUN-002",null,FROM,TO.plusSeconds(300),"5m",Map.of()).withGrantedSystemKeys(List.of(SYS_A,SYS_B));
        var r=new MetricQueryResult("RUN-002",q.canonicalName(),"5m",List.of(
          new MetricPoint(TO,9000.0,null,null,null,null,null,Map.of(),SYS_A),
          new MetricPoint(TO.plusSeconds(300),10.0,1.0,10.0,null,null,null,Map.of(),SYS_A),
          new MetricPoint(TO,20.0,1.0,20.0,null,null,null,Map.of(),SYS_B),
          new MetricPoint(TO.plusSeconds(300),20.0,1.0,20.0,null,null,null,Map.of(),SYS_B)),
          MetricDataStatus.FRESH,TO.plusSeconds(300),0,"sql",MetricThresholdStatus.UNKNOWN,Map.of());
        var v=aggregator.aggregate(q,catalog.describe("RUN-002"),r);
        System.out.println("REVIEW missingWeight="+v.aggregatedValue()+" coverage="+v.coverage());
        assertThat(v.aggregatedValue()).isNull();
    }

    // R4 expanded: REL-001 same-minute peaks, missing minute (no zero-fill!), real zero, and cross-window boundary
    @Test
    void r4_rel001AlignedMinuteSamePeakMissingMinuteRealZeroAndCrossWindowBoundary() {
        MetricQuery q = catalog.governQuery("REL-001", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));

        // 1. Same-minute peaks: A=600, B=480 both at min 1 -> (600+480)/60 = 18.0
        var samePeakSvc = newService(src -> {
            if (!"REL-016".equals(src.metricId())) return MetricQueryResult.noData(src, "sql");
            List<MetricPoint> pts = new java.util.ArrayList<>();
            for (String sys : src.readableSystemKeys()) {
                double[] vs = sys.equals(SYS_A) ? new double[]{600, 60, 0, 0, 0} : new double[]{480, 60, 0, 0, 0};
                for (int n = 0; n < 5; n++) {
                    pts.add(new MetricPoint(FROM.plusSeconds((n + 1) * 60), vs[n], vs[n], vs[n], null, null, null, Map.of(), sys));
                }
            }
            return new MetricQueryResult(src.metricId(), src.canonicalName(), "1m", pts, MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
        });
        MetricQueryResult samePeak = samePeakSvc.queryGoverned(q);
        assertThat(samePeak.coverage()).isEqualTo("FULL");
        assertThat(samePeak.aggregatedValue()).isCloseTo(18.0, within(1e-6));

        // 2. Missing minute on B (no point at min 2) -> MUST NOT zero-fill -> SPLIT_ONLY / MISSING_OPERAND
        var missingMinSvc = newService(src -> {
            if (!"REL-016".equals(src.metricId())) return MetricQueryResult.noData(src, "sql");
            List<MetricPoint> pts = new java.util.ArrayList<>();
            for (String sys : src.readableSystemKeys()) {
                double[] vs = sys.equals(SYS_A) ? new double[]{600, 60, 0, 0, 0} : new double[]{60, 480, 0, 0, 0};
                for (int n = 0; n < 5; n++) {
                    if (sys.equals(SYS_B) && n == 1) continue; // missing min 2 on B
                    pts.add(new MetricPoint(FROM.plusSeconds((n + 1) * 60), vs[n], vs[n], vs[n], null, null, null, Map.of(), sys));
                }
            }
            return new MetricQueryResult(src.metricId(), src.canonicalName(), "1m", pts, MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
        });
        MetricQueryResult missingMin = missingMinSvc.queryGoverned(q);
        assertThat(missingMin.coverage()).isEqualTo("SPLIT_ONLY");
        assertThat(missingMin.aggregatedValue()).isNull();
        assertThat(missingMin.reason()).isEqualTo("MISSING_OPERAND");

        // 3. Real zero across all 5 minutes -> FULL 0.0
        var realZeroSvc = newService(src -> {
            if (!"REL-016".equals(src.metricId())) return MetricQueryResult.noData(src, "sql");
            List<MetricPoint> pts = new java.util.ArrayList<>();
            for (String sys : src.readableSystemKeys()) {
                for (int n = 0; n < 5; n++) {
                    pts.add(new MetricPoint(FROM.plusSeconds((n + 1) * 60), 0.0, 0.0, 0.0, null, null, null, Map.of(), sys));
                }
            }
            return new MetricQueryResult(src.metricId(), src.canonicalName(), "1m", pts, MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
        });
        MetricQueryResult realZero = realZeroSvc.queryGoverned(q);
        assertThat(realZero.coverage()).isEqualTo("FULL");
        assertThat(realZero.aggregatedValue()).isEqualTo(0.0);

        // 4. Cross-window boundary: huge spike at FROM-60s (outside (FROM, TO]) MUST NOT contaminate peak 11.0
        var boundarySvc = newService(src -> {
            if (!"REL-016".equals(src.metricId())) return MetricQueryResult.noData(src, "sql");
            List<MetricPoint> pts = new java.util.ArrayList<>();
            for (String sys : src.readableSystemKeys()) {
                // Prior-window point that must be ignored
                pts.add(new MetricPoint(FROM.minusSeconds(60), 6000.0, 6000.0, 6000.0, null, null, null, Map.of(), sys));
                double[] vs = sys.equals(SYS_A) ? new double[]{600, 60, 0, 0, 0} : new double[]{60, 480, 0, 0, 0};
                for (int n = 0; n < 5; n++) {
                    pts.add(new MetricPoint(FROM.plusSeconds((n + 1) * 60), vs[n], vs[n], vs[n], null, null, null, Map.of(), sys));
                }
            }
            return new MetricQueryResult(src.metricId(), src.canonicalName(), "1m", pts, MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
        });
        MetricQueryResult boundary = boundarySvc.queryGoverned(q);
        assertThat(boundary.coverage()).isEqualTo("FULL");
        assertThat(boundary.aggregatedValue()).isCloseTo(11.0, within(1e-6));
    }

    // R5 expanded: ALL 11 AVAILABLE H-class metrics reject missing first bucket weight + blank vs non-blank sourceContract fails closed + QLT-011 locked
    @Test
    void r5_allElevenHClassMetricsRejectMissingWeightAndMixedBlankContractFailsClosed() {
        List<String> all11HMetrics = List.of(
                "RUN-001", "RUN-002", "RUN-003", "RUN-004", "RUN-005",
                "RUN-006", "RUN-007", "RUN-008", "RUN-025", "AGT-017", "REL-015");
        for (String metricId : all11HMetrics) {
            MetricQuery q = catalog.governQuery(metricId, null, FROM, TO.plusSeconds(300), "5m", Map.of())
                    .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
            MetricQueryResult raw = new MetricQueryResult(metricId, q.canonicalName(), "5m", List.of(
                    new MetricPoint(TO, 9000.0, null, null, null, null, null, Map.of(), SYS_A),
                    new MetricPoint(TO.plusSeconds(300), 10.0, 1.0, 10.0, null, null, null, Map.of(), SYS_A),
                    new MetricPoint(TO, 20.0, 1.0, 20.0, null, null, null, Map.of(), SYS_B),
                    new MetricPoint(TO.plusSeconds(300), 20.0, 1.0, 20.0, null, null, null, Map.of(), SYS_B)),
                    MetricDataStatus.FRESH, TO.plusSeconds(300), 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
            MetricQueryResult agg = aggregator.aggregate(q, catalog.describe(metricId), raw);
            assertThat(agg.coverage()).as(metricId).isEqualTo("SPLIT_ONLY");
            assertThat(agg.aggregatedValue()).as(metricId).isNull();
            assertThat(agg.partialValue()).as(metricId).isNull();
            assertThat(agg.reason()).as(metricId).isEqualTo("MISSING_SAMPLE_WEIGHT");
            // SYS_B's valid single-system value remains available in perSystemValues
            assertThat(agg.perSystemValues().get(SYS_B).value()).as(metricId).isCloseTo(20.0, within(1e-6));
            // Multi-bucket mean alone must NEVER fabricate p95/p99
            assertThat(agg.perSystemValues().get(SYS_B).p95()).as(metricId).isNull();
        }

        // Mixed blank vs non-blank sourceContract fails closed as INCOMPATIBLE_DEFINITION
        MetricQuery qltQ = catalog.governQuery("QLT-011", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricQueryResult mixedContract = new MetricQueryResult("QLT-011", qltQ.canonicalName(), "5m", List.of(
                new MetricPoint(TO, 0.2, 10.0, 2.0, null, null, null, Map.of(), SYS_A, "rag-hit-v1"),
                new MetricPoint(TO, 0.5, 2.0, 1.0, null, null, null, Map.of(), SYS_B, null)),
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
        MetricQueryResult mixedAgg = aggregator.aggregate(qltQ, catalog.describe("QLT-011"), mixedContract, Set.of("QLT-011"), Map.of());
        assertThat(mixedAgg.coverage()).isEqualTo("SPLIT_ONLY");
        assertThat(mixedAgg.reason()).isEqualTo("INCOMPATIBLE_DEFINITION");

        // QLT-011 locked by default (DECISION_REQUIRED) until signed off; explicit approval computes 3/12 = 0.25
        MetricQueryResult alignedContract = new MetricQueryResult("QLT-011", qltQ.canonicalName(), "5m", List.of(
                new MetricPoint(TO, 0.2, 10.0, 2.0, null, null, null, Map.of(), SYS_A, "rag-hit-v1"),
                new MetricPoint(TO, 0.5, 2.0, 1.0, null, null, null, Map.of(), SYS_B, "rag-hit-v1")),
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
        MetricQueryResult locked = aggregator.aggregate(qltQ, catalog.describe("QLT-011"), alignedContract);
        assertThat(locked.coverage()).isEqualTo("SPLIT_ONLY");
        assertThat(locked.reason()).isEqualTo("DECISION_REQUIRED");
        MetricQueryResult approved = aggregator.aggregate(qltQ, catalog.describe("QLT-011"), alignedContract, Set.of("QLT-011"), Map.of());
        assertThat(approved.coverage()).isEqualTo("FULL");
        assertThat(approved.aggregatedValue()).isCloseTo(0.25, within(1e-6));
    }


    @Test void secondReviewBothMissingSameMinute() {
        var q=catalog.governQuery("REL-001",null,FROM,TO,"5m",Map.of()).withGrantedSystemKeys(List.of(SYS_A,SYS_B));
        var service=newService(src->{
            if(!"REL-016".equals(src.metricId())) return MetricQueryResult.noData(src,"sql");
            List<MetricPoint> pts=new java.util.ArrayList<>();
            for(String sys:src.readableSystemKeys()){
                for(int n : new int[]{1,2,4,5}) pts.add(new MetricPoint(FROM.plusSeconds(n*60L),60.0,60.0,60.0,null,null,null,Map.of(),sys));
            }
            return new MetricQueryResult(src.metricId(),src.canonicalName(),"1m",pts,MetricDataStatus.FRESH,TO,0,"sql",MetricThresholdStatus.UNKNOWN,Map.of());
        });
        var v=service.queryGoverned(q);
        System.out.println("S2 sharedGap="+v.coverage()+" value="+v.aggregatedValue());
        assertThat(v.coverage()).as("absence of minute 3 in all streams is not an observed zero").isNotEqualTo("FULL");
    }

    // R4 Round 3 expanded: shared missing FIRST/MIDDLE/LAST minute -> SPLIT_ONLY/MISSING_TIME_BUCKET;
    // all missing -> NO_DATA; explicit observed 0.0 at min 3 -> FULL 2.0.
    @Test
    void r4_round3ExpectedMinuteGridFirstMiddleLastAllMissingAndObservedZero() {
        MetricQuery q = catalog.governQuery("REL-001", null, FROM, TO, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));

        // 1. Shared missing first (1), middle (3), and last (5) minutes -> all SPLIT_ONLY / MISSING_TIME_BUCKET
        for (int omittedMinute : new int[]{1, 3, 5}) {
            var svc = newService(src -> {
                if (!"REL-016".equals(src.metricId())) return MetricQueryResult.noData(src, "sql");
                List<MetricPoint> pts = new java.util.ArrayList<>();
                for (String sys : src.readableSystemKeys()) {
                    for (int n = 1; n <= 5; n++) {
                        if (n == omittedMinute) continue;
                        pts.add(new MetricPoint(FROM.plusSeconds(n * 60L), 60.0, 60.0, 60.0, null, null, null, Map.of(), sys));
                    }
                }
                return new MetricQueryResult(src.metricId(), src.canonicalName(), "1m", pts, MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
            });
            MetricQueryResult res = svc.queryGoverned(q);
            assertThat(res.coverage()).as("shared missing minute %d", omittedMinute).isEqualTo("SPLIT_ONLY");
            assertThat(res.aggregatedValue()).as("shared missing minute %d", omittedMinute).isNull();
            assertThat(res.partialValue()).as("shared missing minute %d", omittedMinute).isNull();
            assertThat(res.reason()).as("shared missing minute %d", omittedMinute).isEqualTo("MISSING_TIME_BUCKET");
        }

        // 2. All 5 minutes missing on both systems -> NO_DATA
        var emptySvc = newService(src -> MetricQueryResult.noData(src, "sql"));
        MetricQueryResult allMissing = emptySvc.queryGoverned(q);
        assertThat(allMissing.coverage()).isEqualTo("NO_DATA");
        assertThat(allMissing.aggregatedValue()).isNull();

        // 3. Explicit observed 0.0 at minute 3 on BOTH systems (others = 60 req/min) -> FULL 2.0!
        var observedZeroSvc = newService(src -> {
            if (!"REL-016".equals(src.metricId())) return MetricQueryResult.noData(src, "sql");
            List<MetricPoint> pts = new java.util.ArrayList<>();
            for (String sys : src.readableSystemKeys()) {
                for (int n = 1; n <= 5; n++) {
                    double count = (n == 3) ? 0.0 : 60.0;
                    pts.add(new MetricPoint(FROM.plusSeconds(n * 60L), count, count, count, null, null, null, Map.of(), sys));
                }
            }
            return new MetricQueryResult(src.metricId(), src.canonicalName(), "1m", pts, MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
        });
        MetricQueryResult observedZero = observedZeroSvc.queryGoverned(q);
        assertThat(observedZero.coverage()).isEqualTo("FULL");
        assertThat(observedZero.aggregatedValue()).isCloseTo(2.0, within(1e-6));
    }

    @Test void thirdReviewStandardRangeOverSevenDaysStillRequiresCompleteGrid() {
        var end=FROM.plusSeconds(8L*86400L);
        var q=catalog.governQuery("REL-001",null,FROM,end,"5m",Map.of()).withGrantedSystemKeys(List.of(SYS_A,SYS_B));
        var service=newService(src->{
            if(!"REL-016".equals(src.metricId()))return MetricQueryResult.noData(src,"sql");
            List<MetricPoint> pts=new java.util.ArrayList<>();
            for(String sys:src.readableSystemKeys()){
                for(Instant ts:List.of(FROM.plusSeconds(60L),end))
                    pts.add(new MetricPoint(ts,60.0,60.0,60.0,null,null,null,Map.of(),sys));
            }
            return new MetricQueryResult(src.metricId(),src.canonicalName(),"1m",pts,MetricDataStatus.FRESH,end,0,"sql",MetricThresholdStatus.UNKNOWN,Map.of());
        });
        var v=service.queryGoverned(q);
        System.out.println("S3 eightDays coverage="+v.coverage()+" value="+v.aggregatedValue());
        assertThat(v.coverage()).as("a long window must not turn off missing-minute protection").isNotEqualTo("FULL");
    }

    // Round 4 Group F: consistent completeness across 7d (10080m), 7d+1m (10081m), 8d (11520m), 90d (129600m),
    // >90d fail-closed, non-whole-minute start (first/middle/last missing + explicit 0.0 + same-minute duplicate rejection).
    @Test
    void r4_round4GroupF_longRangesSevenEightNinetyDaysNonWholeMinuteAndExplicitZero() {
        // 1. Exactly 7 days (10,080 minutes): complete -> FULL 2.0; missing 1 middle minute -> SPLIT_ONLY / MISSING_TIME_BUCKET
        Instant end7d = FROM.plusSeconds(7L * 86_400L);
        Map<Instant, Double> full7d = new java.util.TreeMap<>();
        for (int m = 1; m <= 10_080; m++) {
            full7d.put(FROM.plusSeconds(m * 60L), 1.0);
        }
        var ok7d = CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, full7d, SYS_B, full7d), FROM, end7d);
        assertThat(ok7d.valid()).isTrue();
        assertThat(ok7d.value()).isCloseTo(2.0, within(1e-6));

        Map<Instant, Double> gap7d = new java.util.TreeMap<>(full7d);
        gap7d.remove(FROM.plusSeconds(5000L * 60L));
        var miss7d = CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, gap7d, SYS_B, gap7d), FROM, end7d);
        assertThat(miss7d.valid()).isFalse();
        assertThat(miss7d.rejectionReason()).isEqualTo("MISSING_TIME_BUCKET");

        // 2. 7 days + 1 minute (10,081m): complete -> FULL 2.0; missing last minute -> MISSING_TIME_BUCKET
        Instant end7d1m = end7d.plusSeconds(60L);
        Map<Instant, Double> full7d1m = new java.util.TreeMap<>(full7d);
        full7d1m.put(end7d1m, 1.0);
        assertThat(CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, full7d1m, SYS_B, full7d1m), FROM, end7d1m).valid()).isTrue();
        assertThat(CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, full7d, SYS_B, full7d), FROM, end7d1m).rejectionReason()).isEqualTo("MISSING_TIME_BUCKET");

        // 3. 90 days (129,600m) sparse -> instant O(1) MISSING_TIME_BUCKET; >90d (91d) -> fail closed!
        Instant end90d = FROM.plusSeconds(90L * 86_400L);
        MetricQuery q90d = catalog.governQuery("REL-001", null, FROM, end90d, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        var sparse90Svc = newService(src -> {
            if (!"REL-016".equals(src.metricId())) return MetricQueryResult.noData(src, "sql");
            List<MetricPoint> pts = new java.util.ArrayList<>();
            for (String sys : src.readableSystemKeys()) {
                for (Instant ts : List.of(FROM.plusSeconds(60L), end90d)) {
                    pts.add(new MetricPoint(ts, 60.0, 60.0, 60.0, null, null, null, Map.of(), sys));
                }
            }
            return new MetricQueryResult(src.metricId(), src.canonicalName(), "1m", pts, MetricDataStatus.FRESH, end90d, 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
        });
        MetricQueryResult res90d = sparse90Svc.queryGoverned(q90d);
        assertThat(res90d.coverage()).isEqualTo("SPLIT_ONLY");
        assertThat(res90d.aggregatedValue()).isNull();
        assertThat(res90d.reason()).isEqualTo("MISSING_TIME_BUCKET");

        // >90 days fails closed even with non-empty data
        assertThat(CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, full7d, SYS_B, full7d), FROM, FROM.plusSeconds(91L * 86_400L)).valid()).isFalse();

        // 4. Non-whole-minute start (10:00:30Z .. 10:05:30Z): complete whole-minute grid with explicit 0.0 -> FULL 2.0;
        // missing first/middle/last -> MISSING_TIME_BUCKET; 5 points clustered inside minute 1 -> MISSING_TIME_BUCKET!
        Instant halfFrom = FROM.plusSeconds(30L);
        Instant halfTo = TO.plusSeconds(30L);
        Map<Instant, Double> halfFull = new java.util.TreeMap<>();
        for (int m = 1; m <= 5; m++) {
            halfFull.put(FROM.plusSeconds(m * 60L), m == 3 ? 0.0 : 1.0);
        }
        var halfOk = CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, halfFull, SYS_B, halfFull), halfFrom, halfTo);
        assertThat(halfOk.valid()).isTrue();
        assertThat(halfOk.value()).isCloseTo(2.0, within(1e-6));

        for (int omit : new int[]{1, 3, 5}) {
            Map<Instant, Double> halfMiss = new java.util.TreeMap<>(halfFull);
            halfMiss.remove(FROM.plusSeconds(omit * 60L));
            var r = CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                    Map.of(SYS_A, halfMiss, SYS_B, halfMiss), halfFrom, halfTo);
            assertThat(r.valid()).as("non-whole-minute omit %d", omit).isFalse();
            assertThat(r.rejectionReason()).isEqualTo("MISSING_TIME_BUCKET");
        }

        // 5 timestamps clustered inside minute 1 must NEVER satisfy 5-minute completeness!
        Map<Instant, Double> clustered = new java.util.TreeMap<>();
        for (int s = 1; s <= 5; s++) {
            clustered.put(halfFrom.plusSeconds(s * 5L), 1.0);
        }
        var clusteredRes = CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, clustered, SYS_B, clustered), halfFrom, halfTo);
        assertThat(clusteredRes.valid()).isFalse();
        assertThat(clusteredRes.rejectionReason()).isEqualTo("MISSING_TIME_BUCKET");
    }

    @Test void fourthReviewCompleteNinetyDaySeries() {
        Map<Instant,Double> full=new java.util.TreeMap<>();
        for(int i=1;i<=129600;i++) full.put(FROM.plusSeconds(i*60L),i==129600?3.0:1.0);
        var v=CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(Map.of(SYS_A,full,SYS_B,full),FROM,FROM.plusSeconds(90L*86400));
        System.out.println("S4 complete90 valid="+v.valid()+" peak="+v.value());
        assertThat(v.valid()).isTrue();
        assertThat(v.value()).isEqualTo(6.0);
    }

    @Test void fourthReviewExtraOffGridSampleMustNotSetPeak() {
        var q=catalog.governQuery("REL-001",null,FROM,TO,"5m",Map.of()).withGrantedSystemKeys(List.of(SYS_A,SYS_B));
        var service=newService(src->{
            if(!"REL-016".equals(src.metricId()))return MetricQueryResult.noData(src,"sql");
            List<MetricPoint> pts=new java.util.ArrayList<>();
            for(String sys:src.readableSystemKeys()){
                for(long sec:new long[]{60,120,150,180,240,300}){
                    double n=sec==150?6000.0:60.0;
                    pts.add(new MetricPoint(FROM.plusSeconds(sec),n,n,n,null,null,null,Map.of(),sys));
                }
            }
            return new MetricQueryResult(src.metricId(),src.canonicalName(),"1m",pts,MetricDataStatus.FRESH,TO,0,"sql",MetricThresholdStatus.UNKNOWN,Map.of());
        });
        var v=service.queryGoverned(q);
        System.out.println("S4 offGrid coverage="+v.coverage()+" peak="+v.aggregatedValue());
        if("FULL".equals(v.coverage())) assertThat(v.aggregatedValue()).as("out-of-grid sample must not determine minute TPS").isEqualTo(2.0);
        else assertThat(v.aggregatedValue()).isNull();
    }

    // Round 5 Group J: mixed off-grid timestamps rejected with INCOMPATIBLE_TIME_GRID; clean grid still FULL.
    @Test
    void r5_round5GroupJ_mixedOffGridTimestampsRefusedAndCleanGridPreserved() {
        Map<Instant, Double> mixed = new java.util.TreeMap<>();
        for (long sec : new long[]{60, 120, 150, 180, 240, 300}) {
            mixed.put(FROM.plusSeconds(sec), sec == 150 ? 100.0 : 1.0);
        }
        var res = CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, mixed, SYS_B, mixed), FROM, TO);
        assertThat(res.valid()).isFalse();
        assertThat(res.rejectionReason()).isEqualTo("INCOMPATIBLE_TIME_GRID");

        // Exact point query with extra timestamp also rejected
        Map<Instant, Double> exactPlusExtra = new java.util.TreeMap<>();
        exactPlusExtra.put(TO, 1.0);
        exactPlusExtra.put(TO.minusSeconds(30), 100.0);
        var exactRes = CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, exactPlusExtra, SYS_B, exactPlusExtra), TO, TO);
        assertThat(exactRes.valid()).isFalse();
        assertThat(exactRes.rejectionReason()).isEqualTo("INCOMPATIBLE_TIME_GRID");

        // Clean 5-minute grid still succeeds with FULL 2.0
        Map<Instant, Double> clean = new java.util.TreeMap<>();
        for (long m = 1; m <= 5; m++) {
            clean.put(FROM.plusSeconds(m * 60L), 1.0);
        }
        var cleanRes = CrossSystemAggregationMath.operatorGWithExpectedMinuteRange(
                Map.of(SYS_A, clean, SYS_B, clean), FROM, TO);
        assertThat(cleanRes.valid()).isTrue();
        assertThat(cleanRes.value()).isCloseTo(2.0, within(1e-6));
    }
}
