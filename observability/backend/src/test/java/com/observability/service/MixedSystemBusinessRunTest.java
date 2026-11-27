package com.observability.service;
import com.fasterxml.jackson.databind.*;
import com.observability.ingest.*;
import com.observability.model.*;
import com.observability.repository.*;
import com.observability.dto.*;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.*;import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class MixedSystemBusinessRunTest {
 static final String BANK="mobile-bank-jiuwen-java",RAG="mbank-demo";final ObjectMapper json=new ObjectMapper();
 final SpanRepository spanRepo=mock(SpanRepository.class);final GraphRunBindingRepository bindings=mock(GraphRunBindingRepository.class);final GraphRunExecutionRepository executions=mock(GraphRunExecutionRepository.class);final GraphTopologyRepository topologies=mock(GraphTopologyRepository.class);
 final TraceQueryService service=new TraceQueryService(spanRepo,mock(SessionRepository.class),mock(SessionTurnRepository.class),mock(RedisMetricsService.class),json);
 MixedSystemBusinessRunTest(){ReflectionTestUtils.setField(service,"graphRunBindings",bindings);ReflectionTestUtils.setField(service,"graphRunExecutions",executions);ReflectionTestUtils.setField(service,"graphTopologies",topologies);}
 JsonNode fixture(String name)throws Exception{return json.readTree(getClass().getResourceAsStream("/product-graph-intake/"+name+".json"));}
 SpanEntity span(String owner,String id,String run)throws Exception{var s=new SpanEntity();s.setSystemKey(owner);s.setTraceId("fixture-trace");s.setSpanId(id);s.setOperationName("graph.run");s.setKind("INTERNAL");s.setStartTime(Instant.parse("2026-11-27T01:20:00Z"));s.setEndTime(Instant.parse("2026-11-27T01:21:00Z"));s.setDurationMs(60000L);s.setAttributes(json.writeValueAsString(run==null?Map.of():Map.of("graph.run.id",run)));return s;}
 GraphRunBinding seed(String prefix)throws Exception{
  var input=fixture(prefix+"-run_json");var published=fixture(prefix+"-topology_json");var b=new GraphRunBinding();b.setSystemKey(input.path("systemKey").asText());b.setRunId(input.path("runId").asText());b.setGraphId(input.path("graphId").asText());b.setContentHash(input.path("contentHash").asText());b.setRevision(2);b.setTotalSteps(input.path("totalSteps").asInt());b.setFinishedAt(Instant.parse(input.path("finishedAt").asText()));
  when(bindings.findBySystemKeyAndRunId(BANK,b.getRunId())).thenReturn(Optional.of(b));var rows=new ArrayList<GraphRunExecution>();for(var x:input.path("executions")){var row=new GraphRunExecution();row.setSystemKey(BANK);row.setRunId(b.getRunId());row.setExecutionId(x.path("executionId").asText());row.setNodeId(x.path("nodeId").asText());row.setPredecessorNodeId(x.path("predecessorNodeId").isNull()?null:x.path("predecessorNodeId").asText());row.setStepIndex(x.path("index").asInt());rows.add(row);}when(executions.findBySystemKeyAndRunIdOrderByStepIndexAsc(BANK,b.getRunId())).thenReturn(rows);
  var topo=new GraphTopology();topo.setSystemKey(BANK);topo.setGraphId(b.getGraphId());topo.setContentHash(b.getContentHash());topo.setRevision(2);topo.setTopologySource(published.path("source").asText());topo.setDefinitionJson(published.path("definition").toString());when(topologies.findBySystemKeyAndGraphIdAndContentHash(BANK,b.getGraphId(),b.getContentHash())).thenReturn(Optional.of(topo));return b;
 }
 TraceDetailVO attach(List<SpanEntity> spans)throws Exception{
  var vo=new TraceDetailVO(spans.get(0).getTraceId(),List.of(),1L,"fixture");var owners=spans.stream().map(SpanEntity::getSystemKey).filter(Objects::nonNull).distinct().toList();vo.setSystemKeys(owners);vo.setSystemKey(owners.size()==1?owners.get(0):null);var m=TraceQueryService.class.getDeclaredMethod("attachBusinessRuns",TraceDetailVO.class,List.class);m.setAccessible(true);m.invoke(service,vo,spans);return vo;
 }
 @Test void derivedProductMixedOwnerFixtureKeepsGlobalNullAndReturnsOwnedSevenExecutions()throws Exception{
  // Original source run/topology payloads; SpanEntity ownership is controlled fixture
  // metadata because authenticated SpanNodeVO omitted each span's system field.
  var b=seed("product");var d=attach(List.of(span(BANK,"bank",b.getRunId()),span(RAG,"rag",null)));assertNull(d.getSystemKey());assertEquals(List.of(BANK,RAG),d.getSystemKeys());assertEquals(1,d.getBusinessRuns().size());var run=d.getBusinessRuns().get(0);assertEquals(BANK,run.systemKey());assertEquals(7,run.executions().size());assertTrue(run.executionListComplete());assertNull(d.getGraphDefinition());
 }
 @Test void originalSingleSystemAccountKeepsFourExecutions()throws Exception{var b=seed("account");var d=attach(List.of(span(BANK,"bank",b.getRunId())));assertEquals(BANK,d.getSystemKey());assertEquals(4,d.getBusinessRuns().get(0).executions().size());assertTrue(d.getBusinessRuns().get(0).executionListComplete());}
 @Test void authenticatedFilteredProductAttributesUseExplicitControlledOwnerMetadata()throws Exception{
  var b=seed("product");var f=fixture("product-trace");var spans=new ArrayList<SpanEntity>();for(var node:f.path("spans")){var s=span(BANK,node.path("spanId").asText(),null);s.setTraceId(f.path("traceId").asText());s.setParentSpanId(node.path("parentSpanId").isNull()?null:node.path("parentSpanId").asText());s.setOperationName(node.path("operationName").asText());s.setAttributes(node.path("attributes").toString());spans.add(s);}var foreign=f.path("controlledForeignSpanFixture");var r=span(RAG,foreign.path("spanId").asText(),null);r.setTraceId(f.path("traceId").asText());r.setParentSpanId(foreign.path("parentSpanId").asText());r.setOperationName(foreign.path("operationName").asText());spans.add(r);var d=attach(spans);assertNull(d.getSystemKey());assertEquals(f.path("traceId").asText(),d.getTraceId());assertEquals(b.getRunId(),d.getBusinessRuns().get(0).runId());assertEquals(7,d.getBusinessRuns().get(0).executions().size());assertTrue(d.getBusinessRuns().get(0).executionListComplete());assertNull(d.getGraphDefinition());
 }
 @Test void twoOwnersSameRunIdNeverMerge()throws Exception{
  var b=seed("product");var other=new GraphRunBinding();other.setSystemKey(RAG);other.setRunId(b.getRunId());other.setGraphId("rag.graph");other.setContentHash("other-hash");other.setRevision(1);when(bindings.findBySystemKeyAndRunId(RAG,b.getRunId())).thenReturn(Optional.of(other));when(executions.findBySystemKeyAndRunIdOrderByStepIndexAsc(RAG,b.getRunId())).thenReturn(List.of());var d=attach(List.of(span(BANK,"bank",b.getRunId()),span(RAG,"rag",b.getRunId())));assertEquals(2,d.getBusinessRuns().size());assertEquals(Set.of(BANK,RAG),new HashSet<>(d.getBusinessRuns().stream().map(BusinessRunVO::systemKey).toList()));assertEquals(7,d.getBusinessRuns().stream().filter(r->BANK.equals(r.systemKey())).findFirst().orElseThrow().executions().size());assertNull(d.getGraphDefinition());
 }
 @ParameterizedTest @ValueSource(strings={"owner","graph","hash","revision","source"}) void wrongTopologyIdentityCannotPromoteCompleteProduct(String mismatch)throws Exception{
  var b=seed("product");var t=topologies.findBySystemKeyAndGraphIdAndContentHash(BANK,b.getGraphId(),b.getContentHash()).orElseThrow();switch(mismatch){case "owner"->t.setSystemKey(RAG);case "graph"->t.setGraphId("other-graph");case "hash"->t.setContentHash("other-hash");case "revision"->t.setRevision(3);case "source"->t.setTopologySource("static_api");}var d=attach(List.of(span(BANK,"bank",b.getRunId()),span(RAG,"rag",null)));assertFalse(d.getBusinessRuns().get(0).executionListComplete());assertTrue(d.getBusinessRuns().get(0).nodes().stream().noneMatch(n->"NOT_EXECUTED".equals(n.state())));
 }
 @Test void wrongBindingOwnerIsRejectedNotReassigned()throws Exception{var b=seed("product");b.setSystemKey(RAG);var d=attach(List.of(span(BANK,"bank",b.getRunId()),span(RAG,"rag",null)));assertTrue(d.getBusinessRuns().isEmpty());verifyNoInteractions(executions);}
 @Test void unknownAndMissingOwnersDoNotBecomeBankCandidates()throws Exception{var b=seed("product");var d=attach(Arrays.asList(span(null,"missing",b.getRunId()),span(SystemResolution.UNKNOWN,"unknown",b.getRunId())));assertTrue(d.getBusinessRuns()==null||d.getBusinessRuns().isEmpty());verifyNoInteractions(bindings,executions);}
 @Test void unsafeRunIdentityFailsClosed()throws Exception{var d=attach(List.of(span(BANK,"bank","13800138000"),span(RAG,"rag",null)));assertTrue(d.getBusinessRuns().isEmpty());assertEquals(GraphIdentitySafety.SENSITIVE_ID_REDACTED,d.getGraphDefinitionUnavailableReason());verifyNoInteractions(bindings,executions);}
 @Test void ungrantedTraceSystemOrUnknownSystemDeniesBeforeGraphRepositories()throws Exception{
  when(spanRepo.findByTraceIdOrderByStartTimeAsc("fixture-trace")).thenReturn(List.of(span(BANK,"bank","run"),span(RAG,"rag",null)));assertFalse(service.findTraceDetailForRead("fixture-trace",new SystemQueryScope(null,Set.of(BANK))).isFound());when(spanRepo.findByTraceIdOrderByStartTimeAsc("fixture-trace")).thenReturn(List.of(span("unknown-external","unknown","run")));assertFalse(service.findTraceDetailForRead("fixture-trace",new SystemQueryScope(null,Set.of(BANK,RAG))).isFound());verifyNoInteractions(bindings,executions,topologies);
 }
 @Test void trustedSessionFactFallbackIsSameOwnerAndTraceOnly()throws Exception{
  var b=seed("product");var facts=mock(com.observability.session.SessionFactEventRepository.class);ReflectionTestUtils.setField(service,"sessionFactEvents",facts);var event=new com.observability.session.SessionFactEvent();ReflectionTestUtils.setField(event,"systemKey",BANK);ReflectionTestUtils.setField(event,"traceId","fixture-trace");ReflectionTestUtils.setField(event,"graphRunId",b.getRunId());ReflectionTestUtils.setField(event,"graphId",b.getGraphId());when(facts.findByTraceIdAndSystemKey("fixture-trace",BANK)).thenReturn(List.of(event));var spans=List.of(span(BANK,"bank",null),span(RAG,"rag",null));assertEquals(7,attach(spans).getBusinessRuns().get(0).executions().size());ReflectionTestUtils.setField(event,"traceId","other-trace");assertTrue(attach(spans).getBusinessRuns().isEmpty());ReflectionTestUtils.setField(event,"traceId","fixture-trace");ReflectionTestUtils.setField(event,"systemKey",RAG);assertTrue(attach(spans).getBusinessRuns().isEmpty());
 }
 @Test void originalSourcePayloadsPassActualPrivateH2IntakeAndPersistSevenPlusFour()throws Exception{
  var cfg=new org.hibernate.cfg.Configuration().addAnnotatedClass(GraphTopology.class).addAnnotatedClass(GraphRunBinding.class).addAnnotatedClass(GraphRunExecution.class).setProperty("hibernate.connection.driver_class","org.h2.Driver").setProperty("hibernate.connection.url","jdbc:h2:mem:product-graph-intake;DB_CLOSE_DELAY=-1").setProperty("hibernate.hbm2ddl.auto","create-drop");
  try(var sf=cfg.buildSessionFactory();var db=sf.openSession()){
   var tx=db.beginTransaction();var factory=new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(db);var topo=factory.getRepository(GraphTopologyRepository.class);var bind=factory.getRepository(GraphRunBindingRepository.class);var exec=factory.getRepository(GraphRunExecutionRepository.class);
   var directory=new SystemDirectory(){public List<RegisteredSystem> systems(){return List.of(new RegisteredSystem(BANK,"openjiuwen-v1",Set.of("mobile-bank-jiuwen-java-workflow"),null,"ACTIVE"));}public Optional<String> systemKeyForProducer(String p){return Optional.of(BANK);}};var principal=new com.observability.security.IngestServicePrincipal("private-component",Set.of(BANK));
   var publish=new GraphTopologyIngestService(topo,directory,json);var intake=new GraphRunIngestService(topo,bind,exec,directory);
   for(String which:List.of("product","account")){
    var t=fixture(which+"-topology_json");var r=fixture(which+"-run_json");var result=publish.publish(principal,BANK,t.path("graphId").asText(),t.path("source").asText(),null,t.path("definition"));assertEquals(r.path("contentHash").asText(),result.contentHash());var incoming=json.convertValue(r.path("executions"),GraphRunIngestService.ExecutionInput[].class);intake.submit(principal,BANK,r.path("graphId").asText(),r.path("runId").asText(),r.path("contentHash").asText(),null,Instant.parse(r.path("finishedAt").asText()),r.path("totalSteps").asInt(),Arrays.asList(incoming));
   }
   db.flush();db.clear();assertEquals(11,exec.count());var r=fixture("product-run_json");assertEquals(7,exec.findBySystemKeyAndRunIdOrderByStepIndexAsc(BANK,r.path("runId").asText()).size());ReflectionTestUtils.setField(service,"graphRunBindings",bind);ReflectionTestUtils.setField(service,"graphRunExecutions",exec);ReflectionTestUtils.setField(service,"graphTopologies",topo);var detail=attach(List.of(span(BANK,"bank",r.path("runId").asText()),span(RAG,"rag",null)));assertEquals(7,detail.getBusinessRuns().get(0).executions().size());assertTrue(detail.getBusinessRuns().get(0).executionListComplete());assertNull(detail.getGraphDefinition());tx.commit();
  }
 }
}
