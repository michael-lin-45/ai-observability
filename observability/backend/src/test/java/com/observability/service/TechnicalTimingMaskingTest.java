package com.observability.service;
import com.fasterxml.jackson.databind.*;
import com.observability.ingest.*;
import com.observability.metrics.*;
import com.observability.model.*;
import com.observability.repository.*;
import com.observability.dto.OtlpMetricPayload;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.*;import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class TechnicalTimingMaskingTest {
 final ObjectMapper json=new ObjectMapper();final IngestMaskingPolicy policy=new IngestMaskingPolicy();
 static final String ELAPSED="bank.model.time_to_first_output_ns",SYNTHETIC_PHONE_LIKE_NS="19412349700";
 TraceQueryService service(){var settings=mock(SettingsService.class);when(settings.isRedactUserData()).thenReturn(true);return new TraceQueryService(mock(SpanRepository.class),mock(SessionRepository.class),mock(SessionTurnRepository.class),mock(RedisMetricsService.class),json,settings);}
 @SuppressWarnings("unchecked") Map<String,String> read(Map<String,String> attrs)throws Exception{var m=TraceQueryService.class.getDeclaredMethod("maybeMaskAttributes",Map.class);m.setAccessible(true);return (Map<String,String>)m.invoke(service(),attrs);}
 @Test void exactThreeTechnicalLongKeysSurviveIngestAndReadMasking()throws Exception{
  var attrs=new LinkedHashMap<String,String>();attrs.put(ELAPSED,SYNTHETIC_PHONE_LIKE_NS);attrs.put("bank.model.dispatch.epoch_ns","1795737745883851500");attrs.put("bank.model.first_output.epoch_ns","1795737752819162300");
  for(var e:attrs.entrySet())assertEquals(e.getValue(),policy.maskValue(e.getKey(),e.getValue()),e.getKey());assertEquals(attrs,read(attrs));
 }
 @Test void preStorageAttributeSerializationPreservesOnlyValidTechnicalValue()throws Exception{
  var parser=new OtlpParserService(mock(RedisMetricsService.class),mock(MetricsAggRepository.class),mock(SpanRepository.class),mock(LogRepository.class),json,mock(MetricIngestPort.class),new BackendMetricCatalog(),mock(MetricCompatibilityGuard.class),false);
  var attr=new OtlpMetricPayload.Attribute();attr.setKey(ELAPSED);var value=new OtlpMetricPayload.Value();value.setStringValue(SYNTHETIC_PHONE_LIKE_NS);attr.setValue(value);
  var ordinary=new OtlpMetricPayload.Attribute();ordinary.setKey("ordinary.counter");ordinary.setValue(value);
  var method=OtlpParserService.class.getDeclaredMethod("buildAttributesJson",List.class,List.class,SpanEntity.class);method.setAccessible(true);var stored=json.readTree((String)method.invoke(parser,List.of(attr,ordinary),List.of(),null));
  assertEquals(SYNTHETIC_PHONE_LIKE_NS,stored.path(ELAPSED).asText());assertEquals("194****9700",stored.path("ordinary.counter").asText());
 }
 @ParameterizedTest @ValueSource(strings={"value=19412349700","19412349700.0","19412349700e0"," 19412349700 ","-19412349700","[19412349700]"})
 void malformedTechnicalValuesStillMaskPhoneMaterial(String value)throws Exception{assertFalse(IngestMaskingPolicy.isTechnicalNanosecondValue(ELAPSED,value));String expected = value.startsWith("[") ? "[\"194****9700\"]" : policy.maskText(value);assertEquals(expected,policy.maskValue(ELAPSED,value));assertEquals(TraceQueryService.maskSensitiveText(value),read(Map.of(ELAPSED,value)).get(ELAPSED));}
 @Test void bodyUnknownSimilarKeyAndIdentityStayProtected()throws Exception{
  for(var key:List.of("plain","bank.model.other_ns","bank.model.time_to_first_output_ns.extra","BANK.MODEL.TIME_TO_FIRST_OUTPUT_NS","bank.model.execution_id")){assertEquals("194****9700",policy.maskValue(key,SYNTHETIC_PHONE_LIKE_NS));assertEquals("194****9700",read(Map.of(key,SYNTHETIC_PHONE_LIKE_NS)).get(key));}
  assertEquals("call 194****9700",policy.maskText("call "+SYNTHETIC_PHONE_LIKE_NS));assertNotEquals(SYNTHETIC_PHONE_LIKE_NS,policy.maskValue("user.id",SYNTHETIC_PHONE_LIKE_NS));
  var body=TraceQueryService.class.getDeclaredMethod("maybeMaskIo",String.class);body.setAccessible(true);assertEquals("call 194****9700",body.invoke(service(),"call "+SYNTHETIC_PHONE_LIKE_NS));
 }
 @Test void historicalMaskedValueIsNotReconstructed()throws Exception{String historical="194****9700";assertEquals(historical,policy.maskValue(ELAPSED,historical));assertEquals(historical,read(Map.of(ELAPSED,historical)).get(ELAPSED));}
 @Test void exemptionRequiresExactKeyNonnegativeLongAndPositiveEpoch(){
  assertTrue(IngestMaskingPolicy.isTechnicalNanosecondValue(ELAPSED,"0"));assertTrue(IngestMaskingPolicy.isTechnicalNanosecondValue(ELAPSED,Long.toString(Long.MAX_VALUE)));
  for(var invalid:List.of("", "-1","1.0","true","null","NaN","9223372036854775808","00000000000000000000","194****9700"))assertFalse(IngestMaskingPolicy.isTechnicalNanosecondValue(ELAPSED,invalid));
  assertFalse(IngestMaskingPolicy.isTechnicalNanosecondValue("bank.model.dispatch.epoch_ns","0"));assertFalse(IngestMaskingPolicy.isTechnicalNanosecondValue("bank.model.first_output.epoch_ns","0"));assertFalse(IngestMaskingPolicy.isTechnicalNanosecondValue("other",SYNTHETIC_PHONE_LIKE_NS));
 }
 @Test void syntheticPhoneLikeElapsedRetainsIndependentTraceProjectionAfterBothMaskingLayers()throws Exception{
  long rootNs=1795750000000000000L,dispatch=rootNs+1000000L,elapsed=Long.parseLong(SYNTHETIC_PHONE_LIKE_NS);
  var root=new SpanEntity();root.setSystemKey(BankInputExecutionIdentity.SYSTEM);root.setTraceId("synthetic-trace");root.setSpanId("synthetic-root");root.setOperationName("workflow.input");root.setStartTime(Instant.ofEpochSecond(0,rootNs));root.setEndTime(Instant.ofEpochSecond(0,rootNs+30000000000L));root.setStatusCode("OK");
  root.setAttributes(json.writeValueAsString(Map.of("session.id","s","input.turn.id","t","input.request.id","r","bank.input.execution.id","243806f1-f3ad-4030-bf9a-76e12d9dac42","bank.input.execution.version","1","bank.input.execution.source_mode",BankInputExecutionIdentity.MODE)));
  var attrs=new LinkedHashMap<String,String>(Map.of("gen_ai.request.model","synthetic-model","agent.layer","L2","bank.model.execution_id","synthetic-execution","bank.model.first_output.source",ProviderFirstOutputTiming.SOURCE,"bank.model.first_output.kind","TEXT","bank.model.first_output.session_id","s","bank.model.first_output.turn_id","t","bank.model.first_output.request_id","r"));
  attrs.put("bank.model.dispatch.epoch_ns",Long.toString(dispatch));attrs.put("bank.model.first_output.epoch_ns",Long.toString(dispatch+elapsed));attrs.put(ELAPSED,SYNTHETIC_PHONE_LIKE_NS);attrs.replaceAll((k,v)->policy.maskValue(k,v));attrs=new LinkedHashMap<>(read(attrs));
  var model=new SpanEntity();model.setSystemKey(root.getSystemKey());model.setTraceId(root.getTraceId());model.setSpanId("synthetic-model-span");model.setParentSpanId(root.getSpanId());model.setKind("CLIENT");model.setOperationName("synthetic.model");model.setStartTime(Instant.ofEpochSecond(0,dispatch));model.setEndTime(root.getEndTime());model.setAttributes(json.writeValueAsString(attrs));
  var verified=ProviderFirstOutputTiming.resolve(List.of(root,model)).orElseThrow();assertEquals(19412,verified.modelMs());assertEquals(19413,verified.requestMs());assertEquals(SYNTHETIC_PHONE_LIKE_NS,verified.timing().get("modelElapsedNs"));
 }
 List<SpanEntity> productDerivedClockFixture()throws Exception{
  var f=json.readTree(getClass().getResourceAsStream("/ttft-masking/product.json"));var rows=new ArrayList<SpanEntity>();long rootMillis=f.path("traceStartEpochMs").asLong();
  for(var node:f.path("spans")){var s=new SpanEntity();s.setTraceId(f.path("traceId").asText());s.setSystemKey(BankInputExecutionIdentity.SYSTEM);s.setSpanId(node.path("spanId").asText());s.setParentSpanId(node.path("parentSpanId").isNull()?null:node.path("parentSpanId").asText());s.setOperationName(node.path("operationName").asText());s.setKind(node.path("kind").asText());s.setAttributes(node.path("attributes").toString());s.setClockSkewReason(node.path("clockSkewReason").isNull()?null:node.path("clockSkewReason").asText());
   // Controlled bank-system identity and derived test timestamps: mixed-system HTTP
   // omitted per-span systems and raw absolute span clocks. These are fixture-only.
   // These cannot decide whether the original clock-skew flag was a false positive.
   String dispatch=node.path("attributes").path("bank.model.dispatch.epoch_ns").asText();s.setStartTime(dispatch.isEmpty()?Instant.ofEpochMilli(rootMillis):Instant.ofEpochSecond(0,Long.parseLong(dispatch)));s.setEndTime(Instant.ofEpochMilli(rootMillis+60000));rows.add(s);
  }return rows;
 }
 @Test void productIsRecognizedAndExistingClockGateRemainsStrict()throws Exception{
  var rows=productDerivedClockFixture();var model=rows.stream().filter(s->s.getSpanId().equals("310106fcf420b26d")).findFirst().orElseThrow();assertEquals("product.interpret.model",model.getOperationName());assertEquals("CLOCK_SKEW_OUT_OF_ORDER",model.getClockSkewReason());
  var actual=ProviderFirstOutputTiming.class.getDeclaredMethod("actualModel",SpanEntity.class,JsonNode.class);actual.setAccessible(true);assertEquals(true,actual.invoke(null,model,json.readTree(model.getAttributes())));assertTrue(ProviderFirstOutputTiming.resolve(rows).isEmpty());
  // Counterfactual fixture only, never written to storage or original HTTP.
  model.setClockSkewReason(null);assertEquals(model.getSpanId(),ProviderFirstOutputTiming.resolve(rows).orElseThrow().modelSpanId());
 }
 @Test void finalProductMissingSourceCannotBorrowEarlierModelInDerivedFixture()throws Exception{
  var rows=productDerivedClockFixture();var model=rows.stream().filter(s->s.getSpanId().equals("310106fcf420b26d")).findFirst().orElseThrow();model.setClockSkewReason(null);var attrs=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(model.getAttributes());attrs.remove("bank.model.first_output.source");model.setAttributes(attrs.toString());assertTrue(ProviderFirstOutputTiming.resolve(rows).isEmpty());
 }
}
