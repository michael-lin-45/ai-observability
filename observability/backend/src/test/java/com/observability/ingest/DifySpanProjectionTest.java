package com.observability.ingest;

import com.observability.dto.OtlpMetricPayload.Attribute;
import com.observability.dto.OtlpMetricPayload.Value;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class DifySpanProjectionTest {
    private final DifyNativeAdmission admission = new DifyNativeAdmission(null, "");

    private static Attribute a(String key, String text) {
        var a = new Attribute();
        a.setKey(key);
        var v = new Value();
        v.setStringValue(text);
        a.setValue(v);
        return a;
    }

    private DifySpanProjection project(String name, Attribute... attrs) {
        return DifySpanProjection.from(admission, name, "CLIENT", List.of(attrs));
    }

    private static Map<String, String> map(DifySpanProjection p) {
        return p.attributes().stream().collect(Collectors.toMap(Attribute::getKey, a -> a.getValue().getStringValue()));
    }

    @Test void technicalNamesAreClosedVocabularyAndNeverContainProducerText() {
        var sql = project("SELECT private", a("db.system","postgresql"), a("db.statement","select private"));
        assertThat(sql.operation()).isEqualTo("Dify SQL SELECT");
        assertThat(sql.attributes()).isEmpty();
        assertThat(project("PUBLISH payload", a("db.system","redis")).operation()).isEqualTo("Dify Redis PUBLISH");
        assertThat(project("private", a("http.method","POST"), a("http.url","private")).operation()).isEqualTo("Dify HTTP POST");
        assertThat(project("private", a("db.system","redis"), a("db.operation","private")).operation()).isEqualTo("Dify Redis command");
        assertThat(project("private").operation()).isEqualTo("Dify client request");
    }

    @Test void maskWorkflowUserAndNeverInventSessionFromCeleryOrConversation() {
        var p = project("private", a("dify.app_id","a"), a("dify.workflow_id","w"), a("dify.tenant_id","t"),
                a("gen_ai.user.id","customer"), a("messaging.conversation_id","x"), a("conversation_id","y"),
                a("session.id","free-text"), a("gen_ai.usage.total_tokens","500"), a("input.value","private"));
        assertThat(map(p)).containsEntry("user.id", IngestMaskingPolicy.stableUserToken("customer"))
                .doesNotContainKeys("session.id","input.value","gen_ai.usage.total_tokens","messaging.conversation_id");
        assertThat(map(p).toString()).doesNotContain("customer","free-text");
    }

    @Test void nodeMeasurementsAreBoundedUnambiguousAndCannotCreateBusinessEntry() {
        var p = project("private", a("node.id","n"), a("node.type","llm"), a("node.execution_id","e"),
                a("gen_ai.usage.input_tokens","3"), a("gen_ai.usage.output_tokens","4"),
                a("gen_ai.usage.output_tokens","5"), a("gen_ai.usage.total_tokens","-1"),
                a("gen_ai.span.kind","LLM"), a("gen_ai.request.model","gpt-4o-mini"),
                a("llm.first_token_time","31"), a("gen_ai.tool.name","private"), a("ai.span.kind","GEN_AI"),
                a("gen_ai.operation.name","chat"), a("output.value","private"));
        assertThat(map(p)).containsEntry("gen_ai.usage.input_tokens","3").containsEntry("gen_ai.span.kind","LLM")
                .containsEntry("llm.first_token_time","31").containsEntry("gen_ai.request.model","gpt-4o-mini")
                .doesNotContainKeys("gen_ai.usage.output_tokens","gen_ai.usage.total_tokens","gen_ai.operation.name",
                        "gen_ai.tool.name","ai.span.kind","output.value");
        assertThat(project("private", a("node.type","llm"), a("gen_ai.usage.total_tokens","12")).attributes())
                .extracting(Attribute::getKey).containsExactly("node.type");
    }
}
