package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceDetailVO;
import com.observability.ingest.BankInputExecutionIdentity;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProviderFirstOutputTimingTest {
    private final ObjectMapper json=new ObjectMapper();
    private static final long T=1_795_750_000_000_000_000L;
    private final String system=BankInputExecutionIdentity.SYSTEM, producer=BankInputExecutionIdentity.PRODUCER;
    private Map<String,Object> rootAttrs() {
        return new LinkedHashMap<>(Map.of("session.id","s","input.turn.id","t","input.request.id","r",
                "bank.input.execution.id","243806f1-f3ad-4030-bf9a-76e12d9dac42",
                "bank.input.execution.version","1","bank.input.execution.source_mode",BankInputExecutionIdentity.MODE));
    }
    private Map<String,Object> modelAttrs() {
        var a=new LinkedHashMap<String,Object>();
        a.put("agent.layer","L2");a.put("gen_ai.request.model","actual-model");a.put("gen_ai.operation.name","chat");
        a.put("bank.model.first_output.source",ProviderFirstOutputTiming.SOURCE);a.put("bank.model.first_output.kind","TEXT");
        a.put("bank.model.execution_id","model-execution-1");
        a.put("bank.model.dispatch.epoch_ns",Long.toString(T+200_000_000));
        a.put("bank.model.first_output.epoch_ns",Long.toString(T+500_000_123));
        a.put("bank.model.time_to_first_output_ns","300000123");
        a.put("bank.model.first_output.session_id","s");a.put("bank.model.first_output.turn_id","t");a.put("bank.model.first_output.request_id","r");
        return a;
    }
    private SpanEntity span(String id,String parent,String op,long start,Map<String,Object> attrs) throws Exception {
        var s=new SpanEntity();s.setSpanId(id);s.setParentSpanId(parent);s.setTraceId("trace");s.setSystemKey(system);
        s.setOperationName(op);s.setKind("INTERNAL");s.setStartTime(Instant.ofEpochSecond(0,start));
        s.setEndTime(Instant.ofEpochSecond(0,T+2_000_000_000));s.setDurationMs(2000L);s.setStatusCode("UNSET");
        s.setAttributes(json.writeValueAsString(attrs));return s;
    }
    private List<SpanEntity> spans(Map<String,Object> model,Map<String,Object> root) throws Exception {
        return List.of(span("root",null,"workflow.input",T,root),span("model","root","product.interpret.model",T+100_000_000,model));
    }
    private TraceQueryService traceService() {
        return new TraceQueryService(mock(SpanRepository.class),mock(SessionRepository.class),mock(SessionTurnRepository.class),mock(RedisMetricsService.class),json);
    }
    private TraceDetailVO detail(List<SpanEntity> spans) throws Exception {
        var m=TraceQueryService.class.getDeclaredMethod("assembleTraceDetail",String.class,List.class);m.setAccessible(true);
        return (TraceDetailVO)m.invoke(traceService(),"trace",spans);
    }
    @Test void exactNanosecondsAndTwoDifferentDenominatorsWithoutProducerAttribute() throws Exception {
        var source=spans(modelAttrs(),rootAttrs());var value=ProviderFirstOutputTiming.resolve(source).orElseThrow();
        assertEquals(500,value.requestMs());assertEquals(300,value.modelMs());assertEquals(producer,value.identity().producer());
        assertEquals(Long.toString(T+500_000_123),value.timing().get("firstOutputEpochNs"));
        var vo=detail(source);assertEquals(500L,vo.getTtftMs());assertEquals(300L,vo.getModelFirstOutputMs());
        assertEquals("AVAILABLE",((Map<?,?>)vo.getFieldEvidence().get("ttft")).get("status"));
        assertEquals(500L,traceService().computeTTFT(source));
    }
    @ParameterizedTest @ValueSource(strings={"source","kind","execution_id","dispatch.epoch_ns","first_output.epoch_ns","time_to_first_output_ns","first_output.session_id","first_output.turn_id","first_output.request_id"})
    void missingAnyFrozenFieldDoesNotPromote(String key) throws Exception {
        String name=key.equals("source")||key.equals("kind")?"first_output."+key:key;
        var a=modelAttrs();a.remove("bank.model."+name);assertTrue(ProviderFirstOutputTiming.resolve(spans(a,rootAttrs())).isEmpty());
    }
    @ParameterizedTest @ValueSource(strings={"-1","1.0","1e9","9223372036854775808","300000.123","NaN"})
    void elapsedMustBeExactNonnegativeLong(String value) throws Exception {
        var a=modelAttrs();a.put("bank.model.time_to_first_output_ns",value);assertTrue(ProviderFirstOutputTiming.resolve(spans(a,rootAttrs())).isEmpty());
    }
    @Test void mismatchedClockOrMillisecondEpochDoesNotPromote() throws Exception {
        var a=modelAttrs();a.put("bank.model.first_output.epoch_ns",Long.toString(T+500_000_124));
        assertTrue(ProviderFirstOutputTiming.resolve(spans(a,rootAttrs())).isEmpty());
        a=modelAttrs();a.put("bank.model.dispatch.epoch_ns","1795750000200");a.put("bank.model.first_output.epoch_ns","1795750000500");a.put("bank.model.time_to_first_output_ns","300");
        assertTrue(ProviderFirstOutputTiming.resolve(spans(a,rootAttrs())).isEmpty());
    }
    @Test void missingConflictingAndUnknownProtectedRootDoNotPromote() throws Exception {
        var r=rootAttrs();r.remove("bank.input.execution.version");assertTrue(ProviderFirstOutputTiming.resolve(spans(modelAttrs(),r)).isEmpty());
        r=rootAttrs();r.put("obs.producer","other");assertTrue(ProviderFirstOutputTiming.resolve(spans(modelAttrs(),r)).isEmpty());
        r=rootAttrs();r.put("session_id","other");assertTrue(ProviderFirstOutputTiming.resolve(spans(modelAttrs(),r)).isEmpty());
        var s=spans(modelAttrs(),rootAttrs());s.forEach(x->x.setSystemKey("other-system"));assertTrue(ProviderFirstOutputTiming.resolve(s).isEmpty());
    }
    @Test void identityMismatchOnModelOrExplicitProducerDoesNotPromote() throws Exception {
        for(String field:List.of("session_id","turn_id","request_id")) {
            var a=modelAttrs();a.put("bank.model.first_output."+field,"other");assertTrue(ProviderFirstOutputTiming.resolve(spans(a,rootAttrs())).isEmpty());
        }
        var a=modelAttrs();a.put("producer.id","other");assertTrue(ProviderFirstOutputTiming.resolve(spans(a,rootAttrs())).isEmpty());
        a=modelAttrs();a.put("session.id","other");assertTrue(ProviderFirstOutputTiming.resolve(spans(a,rootAttrs())).isEmpty());
    }
    @Test void disconnectedCycleAndConflictingRootsDoNotPromote() throws Exception {
        var s=spans(modelAttrs(),rootAttrs());s.get(1).setParentSpanId("not-collected");assertTrue(ProviderFirstOutputTiming.resolve(s).isEmpty());
        s=spans(modelAttrs(),rootAttrs());s.get(0).setParentSpanId("model");assertTrue(ProviderFirstOutputTiming.resolve(s).isEmpty());
        var list=new ArrayList<>(spans(modelAttrs(),rootAttrs()));list.add(span("root2",null,"workflow.input",T,rootAttrs()));assertTrue(ProviderFirstOutputTiming.resolve(list).isEmpty());
    }
    @Test void finalActualModelMissingWitnessOrModelNameCannotBorrowEarlierOutput() throws Exception {
        var list=new ArrayList<>(spans(modelAttrs(),rootAttrs()));
        list.add(span("later","root","product.interpret.model",T+700_000_000,Map.of("agent.layer","L2","gen_ai.request.model","later-model")));
        assertTrue(ProviderFirstOutputTiming.resolve(list).isEmpty());assertNull(traceService().computeTTFT(list));
        list.get(2).setAttributes("{\"agent.layer\":\"L2\"}");assertTrue(ProviderFirstOutputTiming.resolve(list).isEmpty());
    }
    @Test void wrappersCannotSupplyFirstOutputAndFailureDoesNotEraseValidFirstEvent() throws Exception {
        var s=spans(modelAttrs(),rootAttrs());s.get(1).setOperationName("graph.run");assertTrue(ProviderFirstOutputTiming.resolve(s).isEmpty());
        s=spans(modelAttrs(),rootAttrs());s.get(1).setStatusCode("ERROR");s.get(0).setStatusCode("ERROR");
        assertEquals(500L,ProviderFirstOutputTiming.resolve(s).orElseThrow().requestMs());assertEquals("ERROR",detail(s).getStatusCode());
        var a=modelAttrs();a.put("bank.model.first_output.kind","TOOL_CALL");assertEquals("TOOL_CALL",ProviderFirstOutputTiming.resolve(spans(a,rootAttrs())).orElseThrow().kind());
    }
    private Map<String,Object> turnProjection(List<SpanEntity> spans,String owner) throws Exception {
        var repository=mock(SpanRepository.class);when(repository.findByTraceIdAndSystemKeyOrderByStartTimeAsc("trace",system)).thenReturn(spans);
        var service=new SessionService(mock(SessionRepository.class),mock(SessionTurnRepository.class),repository);
        var t=SessionTurn.builder().systemKey(system).producer(owner).sessionId("s").turnId("t").traceId("trace").build();
        var method=SessionService.class.getDeclaredMethod("toTurnVO",SessionTurn.class);method.setAccessible(true);
        @SuppressWarnings("unchecked") var result=(Map<String,Object>)method.invoke(service,t);
        assertNull(t.getTokens());verify(repository).findByTraceIdAndSystemKeyOrderByStartTimeAsc("trace",system);return result;
    }
    @Test void sessionUsesSameVerifiedTraceIdentityAndDifferentProducerRemainsUnknown() throws Exception {
        var s=spans(modelAttrs(),rootAttrs());var good=turnProjection(s,producer);
        assertEquals(500L,good.get("ttftMs"));assertEquals(300L,good.get("modelFirstOutputMs"));
        assertEquals("AVAILABLE",((Map<?,?>)((Map<?,?>)good.get("fieldEvidence")).get("ttft")).get("status"));
        var bad=turnProjection(s,"other");assertNull(bad.get("ttftMs"));assertFalse(bad.containsKey("firstOutputTiming"));
        assertNotEquals("AVAILABLE",((Map<?,?>)((Map<?,?>)bad.get("fieldEvidence")).get("ttft")).get("status"));
    }
    @Test void tiesAmongEarlierLowerModelsDoNotHideUnambiguousFinalModel() throws Exception {
        var list=new ArrayList<>(spans(modelAttrs(),rootAttrs()));
        for(int i=0;i<2;i++) list.add(span("early"+i,"root","routing.model",T+10_000_000,Map.of("agent.layer","L1","gen_ai.request.model","router")));
        assertEquals(500L,ProviderFirstOutputTiming.resolve(list).orElseThrow().requestMs());
        list.add(span("same-time","root","other.model",T+100_000_000,Map.of("agent.layer","L2","gen_ai.request.model","other")));
        assertTrue(ProviderFirstOutputTiming.resolve(list).isEmpty());
    }
    @Test void duplicateModelExecutionAndClockSkewDoNotPromote() throws Exception {
        var list=new ArrayList<>(spans(modelAttrs(),rootAttrs()));var a=modelAttrs();a.put("agent.layer","L1");
        list.add(span("duplicate","root","earlier.model",T+10_000_000,a));assertTrue(ProviderFirstOutputTiming.resolve(list).isEmpty());
        var s=spans(modelAttrs(),rootAttrs());s.get(0).setClockSkewReason("CLOCK_SKEW_OUT_OF_ORDER");assertTrue(ProviderFirstOutputTiming.resolve(s).isEmpty());
    }
    @Test void duplicateJsonAndUnknownVersionDoNotPromote() throws Exception {
        var s=spans(modelAttrs(),rootAttrs());String raw=s.get(1).getAttributes();
        s.get(1).setAttributes(raw.substring(0,raw.length()-1)+",\"bank.model.first_output.kind\":\"TEXT\"}");
        assertTrue(ProviderFirstOutputTiming.resolve(s).isEmpty());
        var a=modelAttrs();a.put("bank.model.first_output.source","V2");assertTrue(ProviderFirstOutputTiming.resolve(spans(a,rootAttrs())).isEmpty());
    }
    @Test void independentEpochBasesDoNotRequireNanosecondContainmentOrInventSkew() throws Exception {
        var s=spans(modelAttrs(),rootAttrs());
        s.get(1).setStartTime(Instant.ofEpochSecond(0,T+200_000_080));
        s.get(1).setEndTime(Instant.ofEpochSecond(0,T+500_000_000));
        s.get(0).setEndTime(Instant.ofEpochSecond(0,T+500_000_010));
        assertEquals(500L,ProviderFirstOutputTiming.resolve(s).orElseThrow().requestMs());
        assertNull(s.get(0).getClockSkewReason());assertNull(s.get(1).getClockSkewReason());
        assertEquals(300L,detail(s).getModelFirstOutputMs());
    }
}
