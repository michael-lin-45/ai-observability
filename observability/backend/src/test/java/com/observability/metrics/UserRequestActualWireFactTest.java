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
@EnabledIfSystemProperty(named="bank.request.wire.fixture",matches=".+")
class UserRequestActualWireFactTest {
 static final String SYSTEM="mobile-bank-jiuwen-java",NAME="ai.agent.http.request.count";
 @Autowired MetricFactRepository facts;
 final ObjectMapper mapper=new ObjectMapper();ObjectNode wire;OtlpParserService parser;SqlMetricQueryAdapter sql;Instant evaluation;
 @BeforeEach void prepare()throws Exception{
  byte[] raw=Files.readAllBytes(Path.of(System.getProperty("bank.request.wire.fixture")));
  assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw))).isEqualTo(System.getProperty("bank.request.wire.sha256"));
  wire=new OtlpProtobufDecoder(mapper).decode("metrics",raw);configure();
 }
 void configure(){
  var point=metric().path("sum").path("dataPoints").get(0);long nanos=Long.parseUnsignedLong(point.path("timeUnixNano").asText());evaluation=Instant.ofEpochSecond(nanos/1000000000L,nanos%1000000000L).plusSeconds(1);
  var directory=mock(SystemDirectory.class);when(directory.systems()).thenReturn(List.of(new RegisteredSystem(SYSTEM,"openjiuwen-v1",Set.of("intent-bank-router"),"owned","ACTIVE")));
  when(directory.systemKeyForProducer("owned-request")).thenReturn(Optional.of(SYSTEM));
  var catalog=new BackendMetricCatalog();sql=new SqlMetricQueryAdapter(facts,mapper,Clock.fixed(evaluation,ZoneOffset.UTC),Duration.ofMinutes(10));
  parser=new OtlpParserService(mock(RedisMetricsService.class),mock(MetricsAggRepository.class),mock(SpanRepository.class),mock(LogRepository.class),mapper,sql,catalog,mock(MetricCompatibilityGuard.class),false,new SystemResolver(directory),directory,new SemanticMappingRepository(catalog),MetricRejectionLedger.memoryOnly(),new IngestMaskingPolicy(),false);
 }
 ObjectNode metric(){for(var r:wire.path("resourceMetrics"))for(var s:r.path("scopeMetrics"))if("openjiuwen.user.request.v1".equals(s.path("scope").path("name").asText()))for(var m:s.path("metrics"))if(NAME.equals(m.path("name").asText()))return (ObjectNode)m;throw new AssertionError("actual REL016 wire missing");}
 void ingest(){parser.parseMetrics(mapper.convertValue(wire,OtlpMetricPayload.class));}
 MetricQuery query(String system){return new MetricQuery("REL-016",NAME,evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(system));}
 @Test void actualFiveAdmittedMessagesAndDuplicateWireAreOneCanonicalFact(){
  assertThat(metric().path("sum").path("dataPoints").get(0).path("asInt").asLong()).isEqualTo(5);ingest();ingest();
  assertThat(facts.findAll()).singleElement().satisfies(row->{assertThat(row.getMetricId()).isEqualTo("REL-016");assertThat(row.getValue()).isEqualTo(5);assertThat(row.getTemporality()).isEqualTo(MetricAggregationTemporality.DELTA);assertThat(row.getTagsJson()).isEqualTo("{\"agent_id\":\"owned-root\"}");});
  assertThat(sql.query(query(SYSTEM)).points()).singleElement().extracting(MetricPoint::value).isEqualTo(5.0);
  assertThat(sql.query(query("foreign")).points()).isEmpty();
 }
 @Test void newRequestDenominatorDoesNotInventRunOrTerminalAndMissingTerminalStaysUnknown(){
  ingest();var catalog=new BackendMetricCatalog();var derived=new RecordingRuleDerivedQuery(catalog,new DerivedMetricEvaluator());
  for(String id:List.of("AGT-001","RUN-002"))assertThat(sql.query(new MetricQuery(id,catalog.describe(id).canonicalName(),evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM))).points()).isEmpty();
  for(String id:List.of("REL-005","AGT-002")){
   var result=derived.evaluate(catalog.governQuery(id,null,evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM)),sql::query);
   assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);assertThat(result.points()).isEmpty();
  }
 }
 @Test void originalMinuteCountCanDerivePeakRateWithinItsActualBucket(){
  ingest();var catalog=new BackendMetricCatalog();var derived=new RecordingRuleDerivedQuery(catalog,new DerivedMetricEvaluator());
  var result=derived.evaluate(catalog.governQuery("REL-001",null,evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM)),sql::query);
  assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(5.0/60.0);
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
 @Test void unrelatedDiagnosticNameDoesNotBecomeCanonicalRequest(){metric().put("name","bank.request.diagnostic");ingest();assertThat(facts.findAll()).noneMatch(row->"REL-016".equals(row.getMetricId()));}

    @Test void registeredProducerAndExplicitKeyRemainAuthoritativeWhenServiceAliasChanges() {
        WireResourceIdentity.replace(wire, "service.name", "unregistered-service");
        ingest();
        assertThat(facts.findAll()).filteredOn(f -> NAME.equals(f.getCanonicalName())).singleElement()
                .satisfies(f -> assertThat(f.getSystemKey()).isEqualTo(SYSTEM));
        assertThat(sql.query(query(SYSTEM)).points()).isNotEmpty();
        assertThat(sql.query(query("foreign-system")).points()).isEmpty();
    }
}
