package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.*;
import com.observability.metrics.catalog.*;
import com.observability.openjiuwen.OtlpProtobufDecoder;
import com.observability.repository.*;
import com.observability.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Original SDK/R/A1 HTTP wire into real H2/query, not a new bank/LLM native run. */
@DataJpaTest(showSql=false,properties="spring.jpa.hibernate.ddl-auto=create-drop")
@EnabledIfSystemProperty(named="bank.run-start.wire.fixture",matches=".+")
class RootTaskStartActualWireFactTest {
 static final String SYSTEM="mobile-bank-jiuwen-java",NAME="ai.agent.run.count";
 @Autowired MetricFactRepository facts;
 final ObjectMapper mapper=new ObjectMapper();ObjectNode wire;OtlpParserService parser;SqlMetricQueryAdapter sql;Instant evaluation;
 @BeforeEach void prepare()throws Exception{
  byte[] raw=Files.readAllBytes(Path.of(System.getProperty("bank.run-start.wire.fixture")));
  assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw))).isEqualTo(System.getProperty("bank.run-start.wire.sha256"));
  wire=new OtlpProtobufDecoder(mapper).decode("metrics",raw);configure();
 }
 void configure(){
  var point=metric().path("sum").path("dataPoints").get(0);long nanos=Long.parseUnsignedLong(point.path("timeUnixNano").asText());evaluation=Instant.ofEpochSecond(nanos/1000000000L,nanos%1000000000L).plusSeconds(1);
  var directory=mock(SystemDirectory.class);when(directory.systems()).thenReturn(List.of(new RegisteredSystem(SYSTEM,"openjiuwen-v1",Set.of("intent-bank-router"),"owned","ACTIVE")));
  when(directory.systemKeyForProducer("owned-run-start")).thenReturn(Optional.of(SYSTEM));when(directory.systemKeyForProducer("owned-request")).thenReturn(Optional.of(SYSTEM));
  var catalog=new BackendMetricCatalog();sql=new SqlMetricQueryAdapter(facts,mapper,Clock.fixed(evaluation,ZoneOffset.UTC),Duration.ofMinutes(10));
  parser=new OtlpParserService(mock(RedisMetricsService.class),mock(MetricsAggRepository.class),mock(SpanRepository.class),mock(LogRepository.class),mapper,sql,catalog,mock(MetricCompatibilityGuard.class),false,new SystemResolver(directory),directory,new SemanticMappingRepository(catalog),MetricRejectionLedger.memoryOnly(),new IngestMaskingPolicy(),false);
 }
 ObjectNode metric(){for(var r:wire.path("resourceMetrics"))for(var s:r.path("scopeMetrics"))if("openjiuwen.root.task.start.v1".equals(s.path("scope").path("name").asText()))for(var m:s.path("metrics"))if(NAME.equals(m.path("name").asText()))return (ObjectNode)m;throw new AssertionError("actual Root task start wire missing");}
 void ingest(){parser.parseMetrics(mapper.convertValue(wire,OtlpMetricPayload.class));}
 void assertRootTags(String raw){try{assertThat(mapper.readTree(raw)).isEqualTo(mapper.valueToTree(Map.of("agent_id","owned-root","entrypoint","sdk_root_task")));}catch(Exception invalid){throw new AssertionError(invalid);}}
 MetricQuery query(String system){return new MetricQuery("AGT-001",NAME,evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(system));}
 @Test void actualThreePrivateTaskStartsAndDuplicateWireAreOneCanonicalFact(){
  assertThat(metric().path("sum").path("dataPoints").get(0).path("asInt").asLong()).isEqualTo(3);ingest();ingest();
  assertThat(facts.findAll()).singleElement().satisfies(row->{assertThat(row.getMetricId()).isEqualTo("AGT-001");assertThat(row.getValue()).isEqualTo(3);assertThat(row.getTemporality()).isEqualTo(MetricAggregationTemporality.DELTA);assertRootTags(row.getTagsJson());});
  assertThat(sql.query(query(SYSTEM)).points()).singleElement().extracting(MetricPoint::value).isEqualTo(3.0);
  assertThat(sql.query(query("foreign")).points()).isEmpty();
 }
 @Test void newRunDenominatorDoesNotInventRequestsOrTerminalsAndMissingTerminalStaysUnknown(){
  ingest();var catalog=new BackendMetricCatalog();var derived=new RecordingRuleDerivedQuery(catalog,new DerivedMetricEvaluator());
  for(String id:List.of("REL-016","RUN-002"))assertThat(sql.query(new MetricQuery(id,catalog.describe(id).canonicalName(),evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM))).points()).isEmpty();
  for(String id:List.of("REL-005","AGT-002")){
   var result=derived.evaluate(catalog.governQuery(id,null,evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM)),sql::query);
   assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);assertThat(result.points()).isEmpty();
  }
 }
 @Test void startAndActualRequestDenominatorsTogetherStillCannotInventTerminalRates()throws Exception{
  byte[] raw=Files.readAllBytes(Path.of(System.getProperty("bank.request.wire.fixture")));
  assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw))).isEqualTo(System.getProperty("bank.request.wire.sha256"));
  ingest();parser.parseMetrics(mapper.convertValue(new OtlpProtobufDecoder(mapper).decode("metrics",raw),OtlpMetricPayload.class));
  assertThat(facts.findAll()).anyMatch(row->"REL-016".equals(row.getMetricId()) && row.getValue()==5.0);
  assertThat(facts.findAll()).anyMatch(row->"AGT-001".equals(row.getMetricId()) && row.getValue()==3.0);
  assertThat(facts.findAll()).noneMatch(row->"RUN-002".equals(row.getMetricId()));
  var catalog=new BackendMetricCatalog();var derived=new RecordingRuleDerivedQuery(catalog,new DerivedMetricEvaluator());
  for(String id:List.of("AGT-002","REL-005")){
   var result=derived.evaluate(catalog.governQuery(id,null,evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM)),sql::query);
   assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);assertThat(result.points()).isEmpty();
  }
 }
 @Test void sameSystemTurnTerminalsCannotBeBorrowedAsWholeRootRunResults(){
  ingest();var catalog=new BackendMetricCatalog();var derived=new RecordingRuleDerivedQuery(catalog,new DerivedMetricEvaluator());
  for(String agent:List.of("other-agent","owned-root"))for(String result:List.of("completed","error","cancelled")){
   var observation=MetricObservation.createRaw("RUN-002",catalog.describe("RUN-002").canonicalName(),evaluation.minusSeconds(1),evaluation.minusMillis(1),"raw",100.0,1.0,100.0,null,null,null,List.of(),List.of(),Map.of("agent_id",agent,"result",result),MetricInstrument.TIMER,MetricAggregationTemporality.DELTA,"otlp",MetricDataStatus.FRESH,evaluation).withSystemKey(SYSTEM);
   assertThat(sql.ingest(observation)).isEqualTo(MetricIngestResult.INSERTED);
   assertThat(sql.query(query(SYSTEM)).points()).singleElement().extracting(MetricPoint::value).isEqualTo(3.0);
   var actualTerminal=sql.query(new MetricQuery("RUN-002",catalog.describe("RUN-002").canonicalName(),evaluation,evaluation,"5m",Map.of("result",result,"agent_id",agent)).withGrantedSystemKeys(List.of(SYSTEM)));
   assertThat(actualTerminal.points()).singleElement().extracting(MetricPoint::count).isEqualTo(1.0);

   var ratio=derived.evaluate(catalog.governQuery("AGT-002",null,evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM)),sql::query);
   assertThat(ratio.status()).isEqualTo(MetricDataStatus.NO_DATA);assertThat(ratio.points()).isEmpty();
  }
 }
 @Test void publicSystemKeyCannotOverrideRegisteredOwner() {
     WireResourceIdentity.replace(wire, "system_key", "foreign-system");
        ingest();
        assertThat(facts.findAll()).isEmpty();
        assertThat(sql.query(query(SYSTEM)).points()).isEmpty();
        assertThat(sql.query(query("foreign-system")).points()).isEmpty();
    }
 @Test void unregisteredServiceCannotBorrowBankPoint() {
     WireResourceIdentity.keepOnlyUnregisteredService(wire);
        ingest();
        assertThat(facts.findAll()).isEmpty();
        assertThat(sql.query(query(SYSTEM)).points()).isEmpty();
        assertThat(sql.query(query("foreign-system")).points()).isEmpty();
    }
 @Test void unrelatedDiagnosticNameDoesNotBecomeCanonicalRequest(){metric().put("name","bank.request.diagnostic");ingest();assertThat(facts.findAll()).noneMatch(row->"AGT-001".equals(row.getMetricId()));}

    @Test void registeredProducerAndExplicitKeyRemainAuthoritativeWhenServiceAliasChanges() {
        WireResourceIdentity.replace(wire, "service.name", "unregistered-service");
        ingest();
        assertThat(facts.findAll()).filteredOn(f -> NAME.equals(f.getCanonicalName())).singleElement()
                .satisfies(f -> assertThat(f.getSystemKey()).isEqualTo(SYSTEM));
        assertThat(sql.query(query(SYSTEM)).points()).isNotEmpty();
        assertThat(sql.query(query("foreign-system")).points()).isEmpty();
    }
}
