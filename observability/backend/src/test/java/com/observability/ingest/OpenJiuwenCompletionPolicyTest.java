package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenJiuwenCompletionPolicyTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void stripsNestedReasoningAndPreservesOrdinaryContent() throws Exception {
        var original = attribute("gen_ai.completion",
                """
                {"content":"answer","reasoning_content":"private-1","choices":[
                    {"delta":{"reasoningContent":"private-2","content":"body"}}]}
                """);
        var session = attribute("session.id", "test-session");
        var projected = OpenJiuwenCompletionPolicy.project(List.of(original, session), mapper);
        assertThat(mapper.readTree(projected.get(0).getValue().getStringValue())).isEqualTo(
                mapper.readTree("""
                        {"content":"answer","choices":[{"delta":{"content":"body"}}]}
                        """));
        assertThat(projected.get(1)).isSameAs(session);
        assertThat(original.getValue().getStringValue()).contains("private-1", "private-2");
    }

    @Test
    void dropsUndecodableAndAmbiguousCompletions() {
        assertThat(OpenJiuwenCompletionPolicy.project(List.of(
                attribute("gen_ai.completion", "broken"),
                attribute("gen_ai.completion", "{\"content\":1,\"content\":2}"),
                attribute("gen_ai.completion", "{} {}")), mapper)).isEmpty();
    }

    @Test
    void dropsLegacyRawCopyEvenWithoutNativeCompletion() {
        var duplicate = attribute("response_string", "synthetic raw response");
        var session = attribute("session.id", "test-session");
        assertThat(OpenJiuwenCompletionPolicy.project(List.of(duplicate, session), mapper))
                .containsExactly(session);
        assertThat(duplicate.getValue().getStringValue()).isEqualTo("synthetic raw response");
    }

    @Test
    void stripsTopLevelPrivateAliasesOnOrdinaryIntakeAndLegacyRead() {
        var session = attribute("session.id", "test-session");
        var aliases = List.of(attribute("reasoning_content", "synthetic-raw"),
                attribute("reasoningContent", "synthetic-raw"), attribute("reasoning", "synthetic-raw"), session);
        assertThat(OpenJiuwenCompletionPolicy.project(aliases, mapper)).containsExactly(session);
        var historical = Map.of("reasoning_content", "synthetic-raw", "reasoningContent", "synthetic-raw",
                "reasoning", "synthetic-raw", "response_string", "synthetic-raw", "session.id", "test-session");
        assertThat(OpenJiuwenCompletionPolicy.projectLegacyAttributes(historical, mapper))
                .containsExactlyEntriesOf(Map.of("session.id", "test-session"));
        assertThat(historical).hasSize(5);
    }

    @Test
    void projectsHistoricalCompletionWithTheOrdinaryIntakeRules() throws Exception {
        String raw = """
                {"content":"answer","reasoning_content":"private-1","choices":[
                    {"delta":{"reasoningContent":"private-2","content":"body"}},
                    {"reasoning":"private-3"}]}
                """;
        var historical = Map.of("gen_ai.completion", raw, "session.id", "test-session");
        var projected = OpenJiuwenCompletionPolicy.projectLegacyAttributes(historical, mapper);
        var intake = OpenJiuwenCompletionPolicy.project(List.of(attribute("gen_ai.completion", raw)), mapper);
        assertThat(projected.get("gen_ai.completion")).isEqualTo(intake.get(0).getValue().getStringValue());
        assertThat(mapper.readTree(projected.get("gen_ai.completion"))).isEqualTo(
                mapper.readTree("""
                        {"content":"answer","choices":[{"delta":{"content":"body"}},{}]}
                        """));
        assertThat(projected).containsEntry("session.id", "test-session");
        assertThat(historical.get("gen_ai.completion")).isEqualTo(raw);
    }

    @Test
    void dropsUnsafeHistoricalCompletionWithoutDroppingOtherAttributes() {
        for (String raw : List.of("broken", "null", "1", "{\"content\":1,\"content\":2}", "{} {}")) {
            var historical = Map.of("gen_ai.completion", raw, "session.id", "test-session");
            assertThat(OpenJiuwenCompletionPolicy.projectLegacyAttributes(historical, mapper))
                    .containsExactlyEntriesOf(Map.of("session.id", "test-session"));
        }
    }

    private static OtlpMetricPayload.Attribute attribute(String key, String text) {
        var value = new OtlpMetricPayload.Value();
        value.setStringValue(text);
        var attribute = new OtlpMetricPayload.Attribute();
        attribute.setKey(key);
        attribute.setValue(value);
        return attribute;
    }
}
