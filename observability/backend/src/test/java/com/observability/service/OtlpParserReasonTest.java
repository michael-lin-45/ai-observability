package com.observability.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rejection reason is the only thing an operator sees, so it must name the real cause.
 *
 * <p>Measured 1103 in a live window: the java native-execution meter really emitted
 * {@code bank.jiuwen.tool.execution.count}, and the platform refused it with
 * {@code NATIVE_TOOL_SOURCE_OWNER_REQUIRED} — but the ledger recorded
 * {@code reason=NAME_MISMATCH}, because the message matched no known branch and the fallback
 * is that label. Chasing a metric-name problem for a governance refusal wastes a round.</p>
 */
class OtlpParserReasonTest {

    @Test
    @DisplayName("工具计数被 owner 守卫拒收：标签必须说治理，不是指标名")
    void toolSourceOwnerRefusalIsNotLabelledAsANameProblem() {
        assertThat(OtlpParserService.reasonOf(
                new IllegalArgumentException("NATIVE_TOOL_SOURCE_OWNER_REQUIRED")))
                .isEqualTo("TOOL_SOURCE_OWNER_REQUIRED");
    }

    @Test
    @DisplayName("既有分支保持不变：只有名字/单位/仪表类问题才落到各自标签")
    void existingMappingsStayAsTheyWere() {
        assertThat(OtlpParserService.reasonOf(
                new IllegalArgumentException("Unknown metric: foo.bar")))
                .isEqualTo("NAME_MISMATCH");
        assertThat(OtlpParserService.reasonOf(
                new IllegalArgumentException("source unit is not convertible")))
                .isEqualTo("UNIT_MISMATCH");
        assertThat(OtlpParserService.reasonOf(
                new IllegalArgumentException("instrument kind mismatch")))
                .isEqualTo("INSTRUMENT_MISMATCH");
        assertThat(OtlpParserService.reasonOf(
                new IllegalArgumentException("Metric identity is absent or ambiguous in catalog")))
                .isEqualTo("UNMAPPED");
    }

    @Test
    @DisplayName("未分类异常仍兜底，但兜底不再是唯一出路")
    void unknownReasonStillFallsBack() {
        assertThat(OtlpParserService.reasonOf(new IllegalArgumentException("something else")))
                .isEqualTo("NAME_MISMATCH");
    }

    @Test
    @DisplayName("任何以稳定码自述的守卫都直接成为标签，不落进指标名兜底")
    void selfDescribingGuardTokenBecomesTheLabel() {
        assertThat(OtlpParserService.reasonOf(new IllegalArgumentException("FIXED_TAG_OWNER_REQUIRED")))
                .isEqualTo("FIXED_TAG_OWNER_REQUIRED");
        assertThat(OtlpParserService.reasonOf(new IllegalArgumentException("SOME_FUTURE_GUARD_CODE")))
                .isEqualTo("SOME_FUTURE_GUARD_CODE");
        // Not a pure token: stays on the fallback so real prose is never mistaken for a code.
        assertThat(OtlpParserService.reasonOf(new IllegalArgumentException("Bad Value (42)")))
                .isEqualTo("NAME_MISMATCH");
    }
}
