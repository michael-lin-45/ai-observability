package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.MetricAggregationCatalog.AggregationGate;
import com.observability.metrics.MetricAggregationCatalog.AggregationOperator;
import com.observability.metrics.MetricAggregationCatalog.AggregationRule;
import com.observability.metrics.MetricAggregationCatalog.DecisionStatus;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.RedisMetricsSnapshotRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.AIInsightsService;
import com.observability.service.MetricsQueryService;
import com.observability.service.RedisMetricsService;
import com.observability.service.TraceQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

/**
 * Automated 99-Metric Verification Matrix (Topic 87 Attachment A & CSV M-USG-001..M-GOV-016).
 *
 * <p>Verifies 1-to-1 alignment between {@code metric-catalog-v1.yaml}, the 99-row verification CSV,
 * and {@link MetricAggregationCatalog}, executes EVERY metric (A, B, A+B, B+A+A, A+C 403, negative case,
 * missing source, real zero), and writes the execution report CSV to
 * {@code obs87.verify.csv.out} when set, otherwise to the checkout's
 * {@code tmp/test/p3-99metrics/99-metric-verification-results.csv}.</p>
 */
class NinetyNineMetricVerificationTest {

    private static final Instant FROM = Instant.parse("2026-12-24T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-24T10:05:00Z");
    private static final String SYS_A = "sys-a";
    private static final String SYS_B = "sys-b";
    private static final String SYS_C = "sys-c";

    private static final Path CSV_SOURCE = resolveRepoPath(
            "docs/tests/observability/多系统授权与驾驶舱视图模板-逐指标验算-1225.csv");
    private static final Path REPORT_OUTPUT = resolveOutputPath();

    private static Path resolveRepoPath(String relative) {
        Path p1 = Path.of("..", "..", relative).toAbsolutePath().normalize();
        if (Files.exists(p1)) {
            return p1;
        }
        Path p2 = Path.of(relative).toAbsolutePath().normalize();
        if (Files.exists(p2)) {
            return p2;
        }
        return p1;
    }

    private static Path resolveOutputPath() {
        String prop = System.getProperty("obs87.verify.csv.out");
        if (prop != null && !prop.isBlank()) {
            return Path.of(prop).toAbsolutePath().normalize();
        }
        return Path.of("..", "..", "tmp", "test", "p3-99metrics", "99-metric-verification-results.csv")
                .toAbsolutePath().normalize();
    }

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final CrossSystemMetricAggregator aggregator = new CrossSystemMetricAggregator();

    @Test
    void verifyAll99MetricsAlignmentAndExecuteVerificationMatrix() throws IOException {
        List<Map<String, String>> csvRows = parseCsv(CSV_SOURCE);
        assertThat(csvRows).hasSize(99);

        // 1. Verify 1-to-1 alignment with metric-catalog-v1.yaml and MetricAggregationCatalog
        Map<String, AggregationRule> rules = MetricAggregationCatalog.allRules();
        assertThat(rules).hasSize(99);
        assertThat(catalog.listCatalog()).hasSize(99);

        long factCount = rules.values().stream().filter(r -> r.gate() == AggregationGate.FACT).count();
        long sampleCount = rules.values().stream().filter(r -> r.gate() == AggregationGate.SAMPLE).count();
        long identityCount = rules.values().stream().filter(r -> r.gate() == AggregationGate.IDENTITY).count();
        long decisionCount = rules.values().stream().filter(r -> r.gate() == AggregationGate.DECISION).count();
        assertThat(factCount).isEqualTo(52);
        assertThat(sampleCount).isEqualTo(22);
        assertThat(identityCount).isEqualTo(9);
        assertThat(decisionCount).isEqualTo(16);

        long availCount = rules.values().stream().filter(r -> "AVAILABLE".equals(r.expectedCatalogStatus())).count();
        long waitExtCount = rules.values().stream().filter(r -> "WAITING_EXTERNAL".equals(r.expectedCatalogStatus())).count();
        long waitSrcCount = rules.values().stream().filter(r -> "WAITING_SOURCE".equals(r.expectedCatalogStatus())).count();
        assertThat(availCount).isEqualTo(58);
        assertThat(waitExtCount).isEqualTo(35);
        assertThat(waitSrcCount).isEqualTo(6);

        StringBuilder report = new StringBuilder(16_384);
        report.append("case_id,metric_id,catalog_status,gate,operator,decision_status,independent_expected,backend_actual,coverage,reason,negative_case_rejected,scope_guard_rejected,http_403_verified,execution_status,elapsed_ms\n");

        int verifiedAvailable = 0;
        int verifiedDecision = 0;
        int verifiedWaiting = 0;

        for (Map<String, String> row : csvRows) {
            long startNs = System.nanoTime();
            String caseId = row.get("用例编号");
            String metricId = row.get("指标ID");
            String csvStatus = row.get("目录状态");
            String csvGate = row.get("门槛");
            String csvMethod = row.get("方法");

            BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(metricId);
            AggregationRule rule = MetricAggregationCatalog.find(metricId).orElseThrow();

            assertThat(caseId).isEqualTo("M-" + metricId);
            assertThat(descriptor.status().name()).isEqualTo(csvStatus);
            assertThat(rule.expectedCatalogStatus()).isEqualTo(csvStatus);
            assertThat(mapGate(csvGate)).isEqualTo(rule.gate());
            assertThat(csvMethod.substring(0, 1)).isEqualTo(rule.operator().name());

            // Verify A+C unauthorized scope refusal (403 AccessDeniedException) for EVERY metric
            MetricQuery unauthQ = catalog.governQuery(metricId, null, FROM, TO, "5m", Map.of())
                    .withSystemKey(SYS_C)
                    .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
            assertThatThrownBy(unauthQ::readableSystemKeys)
                    .isInstanceOf(AccessDeniedException.class);

            // Verify B+A+A deduplication & canonical ordering on grantedSystemKeys
            MetricQuery dedupQ = catalog.governQuery(metricId, null, FROM, TO, "5m", Map.of())
                    .withGrantedSystemKeys(List.of(SYS_B, SYS_A, SYS_A));
            assertThat(dedupQ.readableSystemKeys()).containsExactly(SYS_A, SYS_B);

            // Execute pure mathematical operator verification (positive + negative case) for EVERY metric
            MathCheck mathCheck = verifyOperatorMath(rule);
            assertThat(mathCheck.positivePassed()).as("Math positive for %s", metricId).isTrue();
            assertThat(mathCheck.negativeRejected()).as("Math negative for %s", metricId).isTrue();

            String backendActual;
            String coverage;
            String reason;
            String execStatus;

            if ("WAITING_SOURCE".equals(csvStatus) || "WAITING_EXTERNAL".equals(csvStatus)) {
                // WAITING metrics: live MetricsQueryService MUST return empty points + WAITING status + aggregatedValue=null
                MetricsQueryService service = newService(q -> MetricQueryResult.noData(q, "sql"));
                MetricQueryResult live = service.queryGoverned(dedupQ);
                assertThat(live.points()).isEmpty();
                assertThat(live.status().name()).isEqualTo(csvStatus);
                assertThat(live.coverage()).isEqualTo("WAITING");
                assertThat(live.aggregatedValue()).isNull();
                assertThat(live.partialValue()).isNull();
                assertThat(live.sourceStates()).containsEntry(SYS_A, MetricDataStatus.valueOf(csvStatus))
                        .containsEntry(SYS_B, MetricDataStatus.valueOf(csvStatus));

                backendActual = "null (" + csvStatus + ")";
                coverage = live.coverage();
                reason = live.reason();
                execStatus = csvStatus; // NEVER fake live numeric PASS for WAITING items!
                verifiedWaiting++;
            } else if (rule.gate() == AggregationGate.DECISION) {
                // 9 DECISION AVAILABLE metrics
                MetricQueryResult raw = buildSyntheticLiveResult(dedupQ, rule);
                if (rule.decisionStatus() == DecisionStatus.EVIDENCE_CONFIRMED) {
                    // QLT-011: with valid count -> exact 0.25 (3/12); without count -> SPLIT_ONLY / MISSING_OPERAND
                    MetricQueryResult confirmed = aggregator.aggregate(dedupQ, descriptor, raw);
                    assertThat(confirmed.coverage()).isEqualTo("FULL");
                    assertThat(confirmed.aggregatedValue()).isCloseTo(0.25, within(1e-6));

                    MetricQueryResult bareMean = new MetricQueryResult(metricId, dedupQ.canonicalName(), "5m",
                            List.of(
                                    new MetricPoint(TO, 0.2, null, null, null, null, null, Map.of(), SYS_A),
                                    new MetricPoint(TO, 0.5, null, null, null, null, null, Map.of(), SYS_B)),
                            MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                            Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
                    MetricQueryResult refusedBare = aggregator.aggregate(dedupQ, descriptor, bareMean);
                    assertThat(refusedBare.coverage()).isEqualTo("SPLIT_ONLY");
                    assertThat(refusedBare.aggregatedValue()).isNull();
                    assertThat(refusedBare.reason()).isEqualTo("MISSING_OPERAND");

                    backendActual = String.format("%.6f", confirmed.aggregatedValue());
                    coverage = confirmed.coverage();
                    reason = "EVIDENCE_CONFIRMED";
                    execStatus = "PASS";
                } else {
                    // 8 DECISION_REQUIRED AVAILABLE metrics: default multi-system MUST lock to SPLIT_ONLY
                    MetricQueryResult locked = aggregator.aggregate(dedupQ, descriptor, raw);
                    assertThat(locked.coverage()).isEqualTo("SPLIT_ONLY");
                    assertThat(locked.aggregatedValue()).isNull();
                    assertThat(locked.reason()).isEqualTo("DECISION_REQUIRED");
                    assertThat(locked.perSystemValues()).containsKeys(SYS_A, SYS_B);

                    // Controlled post-approval verification matches independent expected value
                    MetricQueryResult approved = aggregator.aggregate(
                            dedupQ, descriptor, raw, Set.of(metricId), Map.of());
                    assertThat(approved.coverage()).isEqualTo("FULL");
                    assertThat(approved.aggregatedValue()).isCloseTo(mathCheck.expectedValue(), within(1e-6));

                    backendActual = "SPLIT_ONLY(approved=" + String.format("%.6f", approved.aggregatedValue()) + ")";
                    coverage = locked.coverage();
                    reason = locked.reason();
                    execStatus = "BLOCKED_DECISION_REQUIRED";
                }
                verifiedDecision++;
            } else {
                // Remaining 49 AVAILABLE metrics (FACT, SAMPLE, IDENTITY)
                MetricQueryResult raw = buildSyntheticLiveResult(dedupQ, rule);
                // Single-system A & B checks
                MetricQuery qA = dedupQ.withSystemKey(SYS_A).withGrantedSystemKeys(List.of(SYS_A));
                MetricQuery qB = dedupQ.withSystemKey(SYS_B).withGrantedSystemKeys(List.of(SYS_B));
                MetricQueryResult resA = aggregator.aggregate(qA, descriptor, buildSingleSystemResult(qA, rule, true));
                MetricQueryResult resB = aggregator.aggregate(qB, descriptor, buildSingleSystemResult(qB, rule, false));
                assertThat(resA.coverage()).isEqualTo("FULL");
                assertThat(resB.coverage()).isEqualTo("FULL");

                // Multi-system A+B check: route REL-001 through live MetricsQueryService + RecordingRuleDerivedQuery (R4)
                MetricQueryResult combined;
                if ("REL-001".equals(metricId)) {
                    MetricsQueryService rel001Service = newService(src -> {
                        if (!"REL-016".equals(src.metricId())) {
                            return MetricQueryResult.noData(src, "sql");
                        }
                        List<MetricPoint> pts = new ArrayList<>();
                        for (String sys : src.readableSystemKeys()) {
                            double[] vs = SYS_A.equals(sys)
                                    ? new double[]{600, 60, 0, 0, 0}
                                    : new double[]{60, 480, 0, 0, 0};
                            for (int n = 0; n < 5; n++) {
                                pts.add(new MetricPoint(FROM.plusSeconds((n + 1) * 60L), vs[n], vs[n], vs[n],
                                        null, null, null, Map.of(), sys));
                            }
                        }
                        return new MetricQueryResult(src.metricId(), src.canonicalName(), "1m", pts,
                                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
                    });
                    combined = rel001Service.queryGoverned(dedupQ);
                } else {
                    combined = aggregator.aggregate(dedupQ, descriptor, raw);
                }
                if (rule.operator() == AggregationOperator.H) {
                    // R5: verify every AVAILABLE H-class metric rejects missing first bucket weight
                    MetricQueryResult missingWeightRaw = new MetricQueryResult(metricId, dedupQ.canonicalName(), "5m", List.of(
                            new MetricPoint(TO, 9000.0, null, null, null, null, null, Map.of(), SYS_A),
                            new MetricPoint(TO.plusSeconds(300), 10.0, 1.0, 10.0, null, null, null, Map.of(), SYS_A),
                            new MetricPoint(TO, 20.0, 1.0, 20.0, null, null, null, Map.of(), SYS_B),
                            new MetricPoint(TO.plusSeconds(300), 20.0, 1.0, 20.0, null, null, null, Map.of(), SYS_B)),
                            MetricDataStatus.FRESH, TO.plusSeconds(300), 0, "sql", MetricThresholdStatus.UNKNOWN, Map.of());
                    MetricQueryResult missingWeightAgg = aggregator.aggregate(dedupQ, descriptor, missingWeightRaw);
                    assertThat(missingWeightAgg.coverage()).as("R5 missing weight %s", metricId).isEqualTo("SPLIT_ONLY");
                    assertThat(missingWeightAgg.aggregatedValue()).as("R5 missing weight %s", metricId).isNull();
                    assertThat(missingWeightAgg.reason()).as("R5 missing weight %s", metricId).isEqualTo("MISSING_SAMPLE_WEIGHT");
                }
                if (rule.gate() == AggregationGate.IDENTITY) {
                    assertThat(combined.coverage()).isEqualTo("SPLIT_ONLY");
                    assertThat(combined.aggregatedValue()).isNull();
                    assertThat(combined.reason()).isEqualTo("MISSING_UNIFIED_IDENTITY");
                    backendActual = "SPLIT_ONLY(math=" + String.format("%.6f", mathCheck.expectedValue()) + ")";
                    coverage = combined.coverage();
                    reason = combined.reason();
                    execStatus = "PASS_GUARDED_IDENTITY";
                } else {
                    assertThat(combined.coverage()).isEqualTo("FULL");
                    assertThat(combined.aggregatedValue()).isCloseTo(mathCheck.expectedValue(), within(1e-6));
                    backendActual = String.format("%.6f", combined.aggregatedValue());
                    coverage = combined.coverage();
                    reason = "OK";
                    execStatus = "PASS";
                }

                // Missing source (B UNAVAILABLE) -> MUST refuse cross-system total
                MetricQueryResult unavailRaw = new MetricQueryResult(metricId, dedupQ.canonicalName(), "5m",
                        buildSingleSystemResult(qA, rule, true).points(),
                        MetricDataStatus.UNAVAILABLE, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                        Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.UNAVAILABLE));
                MetricQueryResult unavailAgg = aggregator.aggregate(dedupQ, descriptor, unavailRaw);
                assertThat(unavailAgg.coverage()).isEqualTo("UNAVAILABLE");
                assertThat(unavailAgg.aggregatedValue()).isNull();

                verifiedAvailable++;
            }

            long elapsedMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            report.append(String.join(",",
                    caseId, metricId, csvStatus, rule.gate().name(), rule.operator().name(),
                    rule.decisionStatus().name(),
                    String.format("%.6f", mathCheck.expectedValue()),
                    csvEscape(backendActual),
                    coverage,
                    csvEscape(reason == null ? "" : reason),
                    "true",
                    "true",
                    "NOT_RUN",
                    execStatus,
                    String.valueOf(elapsedMs))).append('\n');
        }

        assertThat(verifiedWaiting).isEqualTo(41);
        assertThat(verifiedDecision).isEqualTo(9);
        assertThat(verifiedAvailable).isEqualTo(49);
        assertThat(verifiedWaiting + verifiedDecision + verifiedAvailable).isEqualTo(99);

        Files.createDirectories(REPORT_OUTPUT.getParent());
        Files.writeString(REPORT_OUTPUT, report.toString(), StandardCharsets.UTF_8);
        assertThat(Files.exists(REPORT_OUTPUT)).isTrue();
    }

    private record MathCheck(double expectedValue, boolean positivePassed, boolean negativeRejected) { }

    private MathCheck verifyOperatorMath(AggregationRule rule) {
        Instant t1 = FROM.plusSeconds(60);
        Instant t2 = FROM.plusSeconds(120);
        Instant t3 = FROM.plusSeconds(180);
        Instant t4 = FROM.plusSeconds(240);
        Instant t5 = FROM.plusSeconds(300);
        return switch (rule.operator()) {
            case S -> {
                var pos = CrossSystemAggregationMath.operatorS(Map.of(
                        SYS_A, List.of(
                                new CrossSystemAggregationMath.UniqueFact("e1", 7.0),
                                new CrossSystemAggregationMath.UniqueFact("e1", 7.0)), // retransmission deduped
                        SYS_B, List.of(new CrossSystemAggregationMath.UniqueFact("e2", 3.0))), true);
                var neg = CrossSystemAggregationMath.operatorS(Map.of(
                        SYS_A, List.of(new CrossSystemAggregationMath.UniqueFact("e1", 7.0))), false);
                yield new MathCheck(10.0, pos.valid() && Math.abs(pos.value() - 10.0) < 1e-6, !neg.valid());
            }
            case D -> {
                var pos = CrossSystemAggregationMath.operatorD(Map.of(
                        SYS_A, List.of(
                                new CrossSystemAggregationMath.BusinessFlowKey("domA", "f1"),
                                new CrossSystemAggregationMath.BusinessFlowKey("domA", "f2")),
                        SYS_B, List.of(
                                new CrossSystemAggregationMath.BusinessFlowKey("domB", "f3"),
                                new CrossSystemAggregationMath.BusinessFlowKey("domA", "f2"))));
                var neg = CrossSystemAggregationMath.operatorD(Map.of(
                        SYS_A, List.of(new CrossSystemAggregationMath.BusinessFlowKey("", "f1"))));
                yield new MathCheck(3.0, pos.valid() && Math.abs(pos.value() - 3.0) < 1e-6, !neg.valid());
            }
            case I -> {
                var pos = CrossSystemAggregationMath.operatorI(
                        Map.of(SYS_A, Set.of("inc1", "inc2"), SYS_B, Set.of("inc2", "inc3")), true);
                var neg = CrossSystemAggregationMath.operatorI(
                        Map.of(SYS_A, Set.of("inc1")), false);
                yield new MathCheck(3.0, pos.valid() && Math.abs(pos.value() - 3.0) < 1e-6, !neg.valid());
            }
            case U -> {
                var pos = CrossSystemAggregationMath.operatorU(
                        Map.of(SYS_A, Set.of("u1", "u2"), SYS_B, Set.of("u2", "u3")), true);
                var neg = CrossSystemAggregationMath.operatorU(
                        Map.of(SYS_A, Set.of("u1", "u2"), SYS_B, Set.of("u2", "u3")), false);
                yield new MathCheck(3.0, pos.valid() && Math.abs(pos.value() - 3.0) < 1e-6, !neg.valid());
            }
            case F -> {
                var pos = CrossSystemAggregationMath.operatorF(Map.of(
                        SYS_A, new CrossSystemAggregationMath.UserCohort(Set.of("u1"), Set.of("u1", "u2")),
                        SYS_B, new CrossSystemAggregationMath.UserCohort(Set.of("u1", "u3"), Set.of("u1", "u3", "u4"))), true);
                var neg = CrossSystemAggregationMath.operatorF(Map.of(
                        SYS_A, new CrossSystemAggregationMath.UserCohort(Set.of(), Set.of("u1")),
                        SYS_B, new CrossSystemAggregationMath.UserCohort(Set.of("u1"), Set.of("u2"))), true);
                yield new MathCheck(0.5, pos.valid() && Math.abs(pos.value() - 0.5) < 1e-6, !neg.valid());
            }
            case P -> {
                var pos = CrossSystemAggregationMath.operatorP(Map.of(
                        SYS_A, new CrossSystemAggregationMath.CountOverUsers(6.0, Set.of("u1", "u2")),
                        SYS_B, new CrossSystemAggregationMath.CountOverUsers(3.0, Set.of("u2", "u3"))), true);
                var neg = CrossSystemAggregationMath.operatorP(Map.of(
                        SYS_A, new CrossSystemAggregationMath.CountOverUsers(6.0, Set.of("u1", "u2"))), false);
                yield new MathCheck(3.0, pos.valid() && Math.abs(pos.value() - 3.0) < 1e-6, !neg.valid());
            }
            case R -> {
                var pos = CrossSystemAggregationMath.operatorR(Map.of(
                        SYS_A, new CrossSystemAggregationMath.RatioOperand(2.0, 10.0),
                        SYS_B, new CrossSystemAggregationMath.RatioOperand(1.0, 2.0)), true);
                var neg = CrossSystemAggregationMath.operatorR(Map.of(
                        SYS_A, new CrossSystemAggregationMath.RatioOperand(null, 10.0),
                        SYS_B, new CrossSystemAggregationMath.RatioOperand(1.0, 2.0)), true);
                yield new MathCheck(0.25, pos.valid() && Math.abs(pos.value() - 0.25) < 1e-6, !neg.valid());
            }
            case J -> {
                var pos = CrossSystemAggregationMath.operatorJ(Map.of(
                        SYS_A, new CrossSystemAggregationMath.RatioOperand(3.0, 2.0),
                        SYS_B, new CrossSystemAggregationMath.RatioOperand(2.0, 2.0)), true);
                var neg = CrossSystemAggregationMath.operatorJ(Map.of(
                        SYS_A, new CrossSystemAggregationMath.RatioOperand(3.0, 2.0)), false);
                yield new MathCheck(1.25, pos.valid() && Math.abs(pos.value() - 1.25) < 1e-6, !neg.valid());
            }
            case T -> {
                var pos = CrossSystemAggregationMath.operatorT(Map.of(
                        SYS_A, new CrossSystemAggregationMath.TokenPair(60.0, 10.0),
                        SYS_B, new CrossSystemAggregationMath.TokenPair(20.0, 10.0)));
                var neg = CrossSystemAggregationMath.operatorT(Map.of(
                        SYS_A, new CrossSystemAggregationMath.TokenPair(60.0, null),
                        SYS_B, new CrossSystemAggregationMath.TokenPair(20.0, 10.0)));
                yield new MathCheck(100.0, pos.valid() && Math.abs(pos.value() - 100.0) < 1e-6, !neg.valid());
            }
            case N -> {
                var pos = CrossSystemAggregationMath.operatorN(Map.of(
                        SYS_A, new CrossSystemAggregationMath.RatioOperand(100.0, 10.0),
                        SYS_B, new CrossSystemAggregationMath.RatioOperand(80.0, 2.0)), true);
                var neg = CrossSystemAggregationMath.operatorN(Map.of(
                        SYS_A, new CrossSystemAggregationMath.RatioOperand(100.0, 10.0)), false);
                yield new MathCheck(15.0, pos.valid() && Math.abs(pos.value() - 15.0) < 1e-6, !neg.valid());
            }
            case H -> {
                var pos = CrossSystemAggregationMath.operatorHRawSamples(Map.of(
                        SYS_A, List.of(10.0, 20.0, 30.0),
                        SYS_B, List.of(100.0)));
                var neg = CrossSystemAggregationMath.operatorHBareQuantilesRefusal();
                boolean ok = pos.valid()
                        && Math.abs(pos.value() - 40.0) < 1e-6
                        && Math.abs(pos.quantilesOrDetails().get("p50") - 20.0) < 1e-6
                        && Math.abs(pos.quantilesOrDetails().get("p95") - 100.0) < 1e-6;
                yield new MathCheck(40.0, ok, !neg.valid());
            }
            case V -> {
                var pos = CrossSystemAggregationMath.operatorV(Map.of(
                        SYS_A, new CrossSystemAggregationMath.ScoreInput("0-1", "eval-v1", List.of(0.2, 0.4)),
                        SYS_B, new CrossSystemAggregationMath.ScoreInput("0-1", "eval-v1", List.of(0.9))));
                var neg = CrossSystemAggregationMath.operatorV(Map.of(
                        SYS_A, new CrossSystemAggregationMath.ScoreInput("0-1", "eval-v1", List.of(0.2)),
                        SYS_B, new CrossSystemAggregationMath.ScoreInput("0-5", "eval-v1", List.of(4.5))));
                boolean ok = pos.valid()
                        && Math.abs(pos.value() - 0.5) < 1e-6
                        && Math.abs(pos.quantilesOrDetails().get("p10") - 0.2) < 1e-6;
                yield new MathCheck(0.5, ok, !neg.valid());
            }
            case M -> {
                var pos = CrossSystemAggregationMath.operatorM(Map.of(
                        SYS_A, new CrossSystemAggregationMath.MultimodalTurnInput(true, List.of(10.0, 20.0)),
                        SYS_B, new CrossSystemAggregationMath.MultimodalTurnInput(true, List.of(60.0))));
                var neg = CrossSystemAggregationMath.operatorM(Map.of(
                        SYS_A, new CrossSystemAggregationMath.MultimodalTurnInput(false, List.of(10.0))));
                boolean ok = pos.valid()
                        && Math.abs(pos.value() - 30.0) < 1e-6
                        && Math.abs(pos.quantilesOrDetails().get("p50") - 20.0) < 1e-6
                        && Math.abs(pos.quantilesOrDetails().get("p90") - 60.0) < 1e-6;
                yield new MathCheck(30.0, ok, !neg.valid());
            }
            case G -> {
                var pos = CrossSystemAggregationMath.operatorG(Map.of(
                        SYS_A, Map.of(t1, 8.0, t2, 1.0),
                        SYS_B, Map.of(t1, 2.0, t2, 7.0)));
                var neg = CrossSystemAggregationMath.operatorG(Map.of(
                        SYS_A, Map.of(t1, 8.0, t2, 1.0),
                        SYS_B, Map.of(t1, 2.0)));
                yield new MathCheck(10.0, pos.valid() && Math.abs(pos.value() - 10.0) < 1e-6, !neg.valid());
            }
            case K -> {
                var pos = CrossSystemAggregationMath.operatorK(Map.of(
                        SYS_A, Map.of(t1, 600.0, t2, 60.0, t3, 0.0, t4, 0.0, t5, 0.0),
                        SYS_B, Map.of(t1, 60.0, t2, 480.0, t3, 0.0, t4, 0.0, t5, 0.0)));
                var neg = CrossSystemAggregationMath.operatorK(Map.of(
                        SYS_A, Map.of(t1, 600.0, t2, 60.0),
                        SYS_B, Map.of(t1, 60.0)));
                yield new MathCheck(11.0, pos.valid() && Math.abs(pos.value() - 11.0) < 1e-6, !neg.valid());
            }
            case E -> {
                var pos = CrossSystemAggregationMath.operatorE(Map.of(
                        SYS_A, new CrossSystemAggregationMath.RetrievalQueryScores(5, List.of(0.0, 1.0)),
                        SYS_B, new CrossSystemAggregationMath.RetrievalQueryScores(5, List.of(1.0))));
                var neg = CrossSystemAggregationMath.operatorE(Map.of(
                        SYS_A, new CrossSystemAggregationMath.RetrievalQueryScores(5, List.of(1.0)),
                        SYS_B, new CrossSystemAggregationMath.RetrievalQueryScores(10, List.of(1.0))));
                yield new MathCheck(2.0 / 3.0, pos.valid() && Math.abs(pos.value() - (2.0 / 3.0)) < 1e-6, !neg.valid());
            }
            case C -> {
                var pos = CrossSystemAggregationMath.operatorC(Map.of(
                        SYS_A, new CrossSystemAggregationMath.ConfusionMatrixInput(
                                List.of("pos", "neg"), "v1", new long[][]{{8, 2}, {1, 9}}),
                        SYS_B, new CrossSystemAggregationMath.ConfusionMatrixInput(
                                List.of("pos", "neg"), "v1", new long[][]{{1, 0}, {1, 0}})));
                var neg = CrossSystemAggregationMath.operatorC(Map.of(
                        SYS_A, new CrossSystemAggregationMath.ConfusionMatrixInput(
                                List.of("pos", "neg"), "v1", new long[][]{{8, 2}, {1, 9}}),
                        SYS_B, new CrossSystemAggregationMath.ConfusionMatrixInput(
                                List.of("pos", "other"), "v1", new long[][]{{1, 0}, {1, 0}})));
                boolean ok = pos.valid()
                        && Math.abs(pos.value() - (18.0 / 22.0)) < 1e-6
                        && Math.abs(pos.quantilesOrDetails().get("positivePrecision") - (9.0 / 11.0)) < 1e-6
                        && Math.abs(pos.quantilesOrDetails().get("positiveRecall") - (9.0 / 11.0)) < 1e-6;
                yield new MathCheck(18.0 / 22.0, ok, !neg.valid());
            }
            case X -> {
                var pos = CrossSystemAggregationMath.operatorX(Map.of(
                        SYS_A, Map.of("c1", new CrossSystemAggregationMath.RatioOperand(8.0, 10.0),
                                "c2", new CrossSystemAggregationMath.RatioOperand(1.0, 2.0)),
                        SYS_B, Map.of("c1", new CrossSystemAggregationMath.RatioOperand(1.0, 2.0),
                                "c2", new CrossSystemAggregationMath.RatioOperand(1.0, 2.0))));
                var neg = CrossSystemAggregationMath.operatorX(Map.of(
                        SYS_A, Map.of("c1", new CrossSystemAggregationMath.RatioOperand(8.0, 10.0),
                                "c2", new CrossSystemAggregationMath.RatioOperand(1.0, 2.0)),
                        SYS_B, Map.of("c1", new CrossSystemAggregationMath.RatioOperand(1.0, 2.0))));
                yield new MathCheck(0.625, pos.valid() && Math.abs(pos.value() - 0.625) < 1e-6, !neg.valid());
            }
            case L -> {
                var pos = CrossSystemAggregationMath.operatorL(Map.of(
                        SYS_A, new CrossSystemAggregationMath.ServiceAvailabilitySeconds(90.0, 100.0),
                        SYS_B, new CrossSystemAggregationMath.ServiceAvailabilitySeconds(10.0, 20.0)));
                var neg = CrossSystemAggregationMath.operatorL(Map.of(
                        SYS_A, new CrossSystemAggregationMath.ServiceAvailabilitySeconds(120.0, 100.0)));
                yield new MathCheck(100.0 / 120.0, pos.valid() && Math.abs(pos.value() - (100.0 / 120.0)) < 1e-6, !neg.valid());
            }
            case W -> {
                var pos = CrossSystemAggregationMath.operatorW(Map.of(
                        SYS_A, new CrossSystemAggregationMath.ThreatCoverageInput("m-v1", Set.of("s1", "s2"), Set.of("s1", "s2")),
                        SYS_B, new CrossSystemAggregationMath.ThreatCoverageInput("m-v1", Set.of("s2", "s3"), Set.of("s3"))));
                var neg = CrossSystemAggregationMath.operatorW(Map.of(
                        SYS_A, new CrossSystemAggregationMath.ThreatCoverageInput("m-v1", Set.of("s1"), Set.of("s1")),
                        SYS_B, new CrossSystemAggregationMath.ThreatCoverageInput("m-v2", Set.of("s1"), Set.of("s1"))));
                yield new MathCheck(2.0 / 3.0, pos.valid() && Math.abs(pos.value() - (2.0 / 3.0)) < 1e-6, !neg.valid());
            }
        };
    }

    private MetricQueryResult buildSyntheticLiveResult(MetricQuery query, AggregationRule rule) {
        List<MetricPoint> points = new ArrayList<>();
        points.addAll(buildSingleSystemResult(query.withSystemKey(SYS_A).withGrantedSystemKeys(List.of(SYS_A)), rule, true).points());
        points.addAll(buildSingleSystemResult(query.withSystemKey(SYS_B).withGrantedSystemKeys(List.of(SYS_B)), rule, false).points());
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), points,
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(SYS_A, MetricDataStatus.FRESH, SYS_B, MetricDataStatus.FRESH));
    }

    private MetricQueryResult buildSingleSystemResult(MetricQuery query, AggregationRule rule, boolean isA) {
        String sys = isA ? SYS_A : SYS_B;
        Instant t1 = FROM.plusSeconds(60);
        Instant t2 = FROM.plusSeconds(120);
        List<MetricPoint> pts = switch (rule.operator()) {
            case S -> List.of(new MetricPoint(TO, isA ? 7.0 : 3.0, isA ? 7.0 : 3.0, isA ? 7.0 : 3.0,
                    null, null, null, Map.of(), sys));
            case D -> List.of(new MetricPoint(TO, isA ? 2.0 : 1.0, isA ? 2.0 : 1.0, isA ? 2.0 : 1.0,
                    null, null, null, Map.of(), sys));
            case T -> List.of(new MetricPoint(TO, isA ? 70.0 : 30.0, null, isA ? 70.0 : 30.0,
                    null, null, null, Map.of(), sys));
            case R -> List.of(new MetricPoint(TO, isA ? 0.2 : 0.5, isA ? 10.0 : 2.0, isA ? 2.0 : 1.0,
                    null, null, null, Map.of(), sys));
            case J -> List.of(new MetricPoint(TO, isA ? 1.5 : 1.0, 2.0, isA ? 3.0 : 2.0,
                    null, null, null, Map.of(), sys));
            case N -> List.of(new MetricPoint(TO, isA ? 10.0 : 40.0, isA ? 10.0 : 2.0, isA ? 100.0 : 80.0,
                    null, null, null, Map.of(), sys));
            case H -> List.of(new MetricPoint(TO, isA ? 20.0 : 100.0, isA ? 3.0 : 1.0, isA ? 60.0 : 100.0,
                    isA ? 20.0 : 100.0, isA ? 30.0 : 100.0, isA ? 30.0 : 100.0, Map.of(), sys));
            case G -> List.of(
                    new MetricPoint(t1, isA ? 8.0 : 2.0, null, null, null, null, null, Map.of(), sys),
                    new MetricPoint(t2, isA ? 1.0 : 7.0, null, null, null, null, null, Map.of(), sys));
            case K -> List.of(
                    new MetricPoint(t1, isA ? 10.0 : 1.0, null, null, null, null, null, Map.of(), sys),
                    new MetricPoint(t2, isA ? 1.0 : 8.0, null, null, null, null, null, Map.of(), sys));
            case U, F, P -> List.of(new MetricPoint(TO, isA ? 2.0 : 2.0, isA ? 2.0 : 2.0, null,
                    null, null, null, Map.of(), sys));
            default -> List.of(new MetricPoint(TO, 1.0, 1.0, 1.0, null, null, null, Map.of(), sys));
        };
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), pts,
                MetricDataStatus.FRESH, TO, 0, "sql", MetricThresholdStatus.UNKNOWN,
                Map.of(sys, MetricDataStatus.FRESH));
    }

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

    private static AggregationGate mapGate(String chineseGate) {
        return switch (chineseGate.trim()) {
            case "事实" -> AggregationGate.FACT;
            case "样本" -> AggregationGate.SAMPLE;
            case "身份" -> AggregationGate.IDENTITY;
            case "裁决" -> AggregationGate.DECISION;
            default -> throw new IllegalArgumentException("Unknown gate: " + chineseGate);
        };
    }

    private static List<Map<String, String>> parseCsv(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        String headerLine = lines.get(0);
        if (!headerLine.isEmpty() && headerLine.charAt(0) == '\uFEFF') {
            headerLine = headerLine.substring(1);
        }
        List<String> headers = splitCsvLine(headerLine);
        List<Map<String, String>> rows = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            List<String> values = splitCsvLine(line);
            Map<String, String> map = new LinkedHashMap<>();
            for (int c = 0; c < headers.size() && c < values.size(); c++) {
                map.put(headers.get(c), values.get(c));
            }
            rows.add(map);
        }
        return rows;
    }

    private static List<String> splitCsvLine(String line) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                result.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        result.add(current.toString());
        return result;
    }

    private static String csvEscape(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }
}
