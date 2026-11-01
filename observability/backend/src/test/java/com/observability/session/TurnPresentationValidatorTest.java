package com.observability.session;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TurnPresentationValidatorTest {

    @Test
    void contractExampleIsAcceptedAndCanonicalized() {
        Map<String, Object> value = TurnPresentationValidator.validate(Map.of(
                "schema_version", "1",
                "capture_state", "CAPTURED",
                "first_body_ms", 123,
                "segments", List.of(
                        Map.of("kind", "THINK", "offset_ms", 50, "summary", "已收到独立思考事件"),
                        Map.of("kind", "BODY", "offset_ms", 123)),
                "truncated", false));
        assertThat(value.get("first_body_ms")).isEqualTo(123L);
        assertThat((List<?>) value.get("segments")).hasSize(2);
    }

    @Test
    void rawReasoningTextAndUnknownSummariesAreRejected() {
        Map<String, Object> rawThinking = Map.of(
                "schema_version", "1", "capture_state", "CAPTURED",
                "segments", List.of(Map.of("kind", "THINK", "offset_ms", 5, "summary", "用户想查余额所以我要调用工具")),
                "truncated", false);
        assertThatThrownBy(() -> TurnPresentationValidator.validate(rawThinking))
                .hasMessageContaining("PRESENTATION_INVALID");

        Map<String, Object> bodySummary = Map.of(
                "schema_version", "1", "capture_state", "CAPTURED",
                "segments", List.of(Map.of("kind", "BODY", "offset_ms", 5, "summary", "已收到独立思考事件")),
                "truncated", false);
        assertThatThrownBy(() -> TurnPresentationValidator.validate(bodySummary))
                .hasMessageContaining("PRESENTATION_INVALID");
    }

    @Test
    void unknownFieldsBadKindsNonWholeOffsetsAndBadTruncationAreRejected() {
        Map<String, Object> unknownField = Map.of(
                "schema_version", "1", "capture_state", "CAPTURED",
                "segments", List.of(Map.of("kind", "BODY", "offset_ms", 1)), "truncated", false,
                "reasoning", "leak");
        assertThatThrownBy(() -> TurnPresentationValidator.validate(unknownField)).isInstanceOf(IllegalArgumentException.class);

        Map<String, Object> badKind = Map.of(
                "schema_version", "1", "capture_state", "CAPTURED",
                "segments", List.of(Map.of("kind", "PLAIN", "offset_ms", 1)), "truncated", false);
        assertThatThrownBy(() -> TurnPresentationValidator.validate(badKind)).isInstanceOf(IllegalArgumentException.class);

        Map<String, Object> fractionalOffset = Map.of(
                "schema_version", "1", "capture_state", "CAPTURED",
                "segments", List.of(Map.of("kind", "BODY", "offset_ms", 1.5)), "truncated", false);
        assertThatThrownBy(() -> TurnPresentationValidator.validate(fractionalOffset)).isInstanceOf(IllegalArgumentException.class);

        Map<String, Object> negativeFirstBody = Map.of(
                "schema_version", "1", "capture_state", "CAPTURED", "first_body_ms", -1,
                "segments", List.of(Map.of("kind", "BODY", "offset_ms", 0)), "truncated", false);
        assertThatThrownBy(() -> TurnPresentationValidator.validate(negativeFirstBody)).isInstanceOf(IllegalArgumentException.class);

        Map<String, Object> metadataWithoutTruncation = Map.of(
                "schema_version", "1", "capture_state", "CAPTURED",
                "segments", List.of(Map.of("kind", "BODY", "offset_ms", 0)), "truncated", false,
                "think_events", 3);
        assertThatThrownBy(() -> TurnPresentationValidator.validate(metadataWithoutTruncation))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void truncatedMetadataIsAcceptedAndZeroOffsetIsRealZero() {
        Map<String, Object> value = TurnPresentationValidator.validate(Map.of(
                "schema_version", "1", "capture_state", "CAPTURED",
                "segments", List.of(Map.of("kind", "BODY", "offset_ms", 0)),
                "truncated", true, "think_events", 9));
        assertThat(value.get("truncated")).isEqualTo(true);
        assertThat(value.get("think_events")).isEqualTo(9L);
    }
}
