package com.observability.insight;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.IngestMaskingPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;

/** Captures the actual provider boundary, not a reimplementation of the whitelist. */
class InsightExplanationServiceTest {
    private static final Instant NOW=InsightEnrichmentContractTest.NOW;
    private final ObjectMapper mapper=new ObjectMapper();
    private final InsightWindow window=InsightWindow.of("30m",NOW);
    private static final Map<String,Object> RULE=Map.of("metricId","RUN-004","severity","HIGH","conclusion","original rule finding");
    private static final String VALID="""
            {"conclusion":"Supplement","impact":"Review impact","recommendedAction":"Inspect only",
             "confidence":0.75,"evidenceRefs":["metric:RUN-004"]}
            """;

    @Test void actualPayloadIsWhitelistedAndModelOutputIsMaskedWithoutReplacingRule() throws Exception {
        AtomicReference<InsightExplanationPort.Request> captured=new AtomicReference<>();
        InsightExplanationPort port=request->{ captured.set(request); return CompletableFuture.completedFuture(
                new InsightExplanationPort.Response("secret-provider-sk-modelsecret999", VALID.replace("Supplement","手机号13812345678 密钥sk-fixturesecret999"))); };
        var output=service(port).supplement(List.of(RULE),List.of(row("FRESH","DEFINED",40)),window,true).get(0);
        assertThat(output.get("conclusion")).isEqualTo("original rule finding");
        var explanation=(Map<?,?>)output.get("explanation");
        assertThat(explanation.get("status")).isEqualTo("MODEL_SUPPLEMENT");
        assertThat(explanation.get("confidence")).isEqualTo(0.75d);
        assertThat(explanation.get("advisoryOnly")).isEqualTo(true);
        assertThat(explanation.get("conclusion").toString()).contains("138****5678","[REDACTED_KEY]").doesNotContain("13812345678","fixturesecret999");
        String payload=mapper.writeValueAsString(captured.get());
        assertThat(mapper.readTree(payload).size()).isEqualTo(9);
        assertThat(payload).contains("RUN-004","50000.0","metric:RUN-004").doesNotContain("secret-tag","secret-display","safe_projection","producer","systemKey","sql");
        assertThat(explanation.get("inputHash").toString()).matches("[0-9a-f]{64}");
        assertThat(mapper.writeValueAsString(explanation)).doesNotContain("modelsecret999");
    }

    @ParameterizedTest
    @ValueSource(strings={"not-json","[]","{}",
            "{\"conclusion\":\"A\",\"impact\":\"B\",\"recommendedAction\":\"C\",\"confidence\":2,\"evidenceRefs\":[\"metric:RUN-004\"]}",
            "{\"conclusion\":\"A\",\"impact\":\"B\",\"recommendedAction\":\"C\",\"confidence\":0.8,\"evidenceRefs\":[\"fact:forged\"]}",
            "{\"conclusion\":\"A\",\"impact\":\"B\",\"recommendedAction\":\"C\",\"confidence\":0.8,\"evidenceRefs\":[]}",
            "{\"conclusion\":\"A\",\"impact\":\"B\",\"recommendedAction\":\"C\",\"confidence\":0.8,\"evidenceRefs\":[\"metric:RUN-004\"],\"execute\":true}"})
    void malformedOrForgedResponsesKeepExactRule(String json) {
        var output=service(r->CompletableFuture.completedFuture(new InsightExplanationPort.Response("test",json)))
                .supplement(List.of(RULE),List.of(row("FRESH","DEFINED",40)),window,true).get(0);
        assertThat(output.get("conclusion")).isEqualTo("original rule finding");
        assertThat(((Map<?,?>)output.get("explanation")).get("status")).isEqualTo("RULE_ONLY");
    }

    @Test void duplicateFieldsAndTrailingJsonDoNotEscapeStrictParsing() {
        for (String json:List.of(VALID+" {}",VALID.replace("\"confidence\":0.75","\"confidence\":0.75,\"confidence\":0.9"))) {
            assertThat(explanation(service(r->CompletableFuture.completedFuture(new InsightExplanationPort.Response("test",json))),true)
                    .get("reason")).isEqualTo("INVALID_JSON");
        }
    }

    @Test void unavailableAndNullProviderResultsReturnFixedReasonsWithoutExceptionText() throws Exception {
        for (InsightExplanationPort port:List.<InsightExplanationPort>of(
                r->CompletableFuture.failedFuture(new IllegalStateException("sk-privatefailure999")),
                r->CompletableFuture.completedFuture(null),r->null)) {
            var result=explanation(service(port),true);
            assertThat(result.get("reason")).isEqualTo("UNAVAILABLE");
            assertThat(mapper.writeValueAsString(result)).doesNotContain("privatefailure999");
        }
    }

    @Test void timeoutCancelsPendingWorkAndOneSharedBudgetCapsEntireFindingBatch() {
        AtomicInteger calls=new AtomicInteger();
        CompletableFuture<InsightExplanationPort.Response> pending=new CompletableFuture<>();
        var service=new InsightExplanationService(r->{calls.incrementAndGet();return pending;},mapper,new IngestMaskingPolicy(),Duration.ofMillis(20));
        var results=service.supplement(List.of(RULE,RULE),List.of(row("FRESH","DEFINED",40)),window,true);
        assertThat(((Map<?,?>)results.get(0).get("explanation")).get("reason")).isEqualTo("TIMEOUT");
        assertThat(((Map<?,?>)results.get(1).get("explanation")).get("reason")).isEqualTo("BUDGET_EXHAUSTED");
        assertThat(pending.isCancelled()).isTrue();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test void staleLowSampleAndIncompleteCoverageNeverReachProvider() {
        AtomicInteger calls=new AtomicInteger();
        var service=service(r->{calls.incrementAndGet();return CompletableFuture.completedFuture(new InsightExplanationPort.Response("test",VALID));});
        for (var row:List.of(row("STALE","STALE_REFERENCE_ONLY",40),row("FRESH","SAMPLE_BELOW_MINIMUM",2),row("NO_DATA","NO_DATA",0))) {
            var output=service.supplement(List.of(RULE),List.of(row),window,true);
            assertThat(((Map<?,?>)output.get(0).get("explanation")).get("reason")).isEqualTo("EVIDENCE_INELIGIBLE");
        }
        assertThat(explanation(service,false).get("reason")).isEqualTo("EVIDENCE_INELIGIBLE");
        assertThat(calls.get()).isZero();
    }
    private InsightExplanationService service(InsightExplanationPort port) {
        return new InsightExplanationService(port,mapper,new IngestMaskingPolicy(),Duration.ofMillis(500));
    }
    private Map<?,?> explanation(InsightExplanationService service,boolean complete) {
        return (Map<?,?>)service.supplement(List.of(RULE),List.of(row("FRESH","DEFINED",40)),window,complete).get(0).get("explanation");
    }
    private static InsightMetricCoverage row(String query,String rule,long samples) {
        return new InsightMetricCoverage("RUN-004","RUN-004","secret-display","RUN","dim","AVAILABLE",query,"P95",50_000d,
                "ms","ms",samples,"5m",1,Map.of("secret-tag","sk-fixturesecret999"),"sql",NOW,0L,NOW.minusSeconds(10),10L,
                "RISK","note","threshold",rule,"rule-id","reason","owner","");
    }
}
