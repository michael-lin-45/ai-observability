package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** Fault-injected facts in isolated real H2; not a native SDK or bank run. */
@DataJpaTest(showSql=false,properties="spring.jpa.hibernate.ddl-auto=create-drop")
class TerminalSourceCoverageSqlTest {
 static final Instant AT=Instant.parse("2026-11-08T04:00:00Z");
 @Autowired MetricFactRepository facts;
 final BackendMetricCatalog catalog=new BackendMetricCatalog();
 final RecordingRuleDerivedQuery rules=new RecordingRuleDerivedQuery(catalog,new DerivedMetricEvaluator());
 SqlMetricQueryAdapter sql;
 @BeforeEach void setup(){sql=new SqlMetricQueryAdapter(facts,new ObjectMapper(),Clock.fixed(AT,ZoneOffset.UTC),Duration.ofMinutes(10));}
 void counter(String id,double value){seed(id,"bank",AT,Map.of(),value,null,null,MetricInstrument.COUNTER);}
 void terminal(String system,Instant at,String result,double count){seed("RUN-002",system,at,Map.of("result",result),100.0,count,count*100,MetricInstrument.TIMER);}
 void seed(String id,String system,Instant time,Map<String,String> tags,Double value,Double count,Double sum,MetricInstrument instrument){
  MetricObservation row=MetricObservation.createRaw(id,catalog.describe(id).canonicalName(),time.minusSeconds(1),time,"raw",value,count,sum,null,null,null,List.of(),List.of(),tags,instrument,MetricAggregationTemporality.DELTA,"otlp",MetricDataStatus.FRESH,time).withSystemKey(system);
  assertThat(sql.ingest(row)).isEqualTo(MetricIngestResult.INSERTED);
 }
 MetricQueryResult result(String id){return rules.evaluate(catalog.governQuery(id,null,AT,AT,"5m",Map.of()).withSystemKey("bank").withGrantedSystemKeys(List.of("bank")),sql::query);}
 void unknown(String id){assertThat(result(id).status()).isEqualTo(MetricDataStatus.NO_DATA);assertThat(result(id).points()).isEmpty();}
 @Test void denominatorFactsAloneCannotCreateSuccessfulOrErrorRateZero(){counter("AGT-001",4);counter("REL-016",4);assertThat(facts.count()).isEqualTo(2);unknown("AGT-002");unknown("REL-005");}
 @Test void completedFactsPermitZeroErrorRateAndRealSuccessRate(){counter("AGT-001",4);counter("REL-016",4);terminal("bank",AT,"completed",4);assertThat(result("REL-005").points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);assertThat(result("AGT-002").points()).singleElement().extracting(MetricPoint::value).isEqualTo(1.0);}
 @Test void errorFactsPermitZeroSuccessRate(){counter("AGT-001",4);terminal("bank",AT,"error",4);assertThat(result("AGT-002").points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);}
 @Test void foreignTerminalCannotWitnessBankZero(){counter("REL-016",4);terminal("foreign",AT,"completed",4);assertThat(facts.count()).isEqualTo(2);unknown("REL-005");}
 @Test void earlierBucketOrUnknownResultCannotWitnessZero(){counter("REL-016",4);terminal("bank",AT.minusSeconds(301),"completed",4);terminal("bank",AT,"INPUT_REQUIRED",4);unknown("REL-005");}
 @Test void actualNonzeroRatiosUseTheRequestedOutcome(){counter("AGT-001",4);counter("REL-016",4);terminal("bank",AT,"completed",3);terminal("bank",AT,"error",1);assertThat(result("AGT-002").points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.75);assertThat(result("REL-005").points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.25);}
}
