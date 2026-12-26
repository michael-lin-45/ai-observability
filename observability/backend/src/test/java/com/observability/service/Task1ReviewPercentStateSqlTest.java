package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemScopeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** Exercises the public governed pipeline, including its post-SQL percent filter. */
@DataJpaTest(showSql=false,properties="spring.jpa.hibernate.ddl-auto=create-drop")
class Task1ReviewPercentStateSqlTest {
    @Autowired MetricFactRepository facts;
    @Autowired SpanRepository spans;
    final BackendMetricCatalog catalog=new BackendMetricCatalog();
    final ObjectMapper mapper=new ObjectMapper();
    final Instant at=Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(90);
    MetricQuery query() {
        return catalog.governQuery("AGT-002",null,at.minusSeconds(600),at,"5m",Map.of())
                .withGrantedSystemKeys(List.of("a","b"));
    }
    MetricsQueryService service(MetricQueryPort port) {
        var service=new MetricsQueryService(null,null,null,spans,mapper,null,null,
                catalog,new DerivedMetricEvaluator(),new MetricThresholdEvaluator());
        service.configureGovernedMetricPorts(q -> MetricQueryResult.noData(q,"prom"),port,"sql");
        return service;
    }
    MetricsQueryService service() {
        return service(new SqlMetricQueryAdapter(facts,mapper,Duration.ofMinutes(10),catalog));
    }
    @Test void actualSqlAllInvalidAndMissingSystemRemainNoDataWithCompleteStates() {
        fact("a",at,1.4,Instant.now());
        var result=service().queryGoverned(query());
        assertThat(result.points()).isEmpty();
        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.source()).startsWith("invalid-percent:");
        assertThat(result.sourceStates()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "a",MetricDataStatus.NO_DATA,"b",MetricDataStatus.NO_DATA));
    }
    @Test void actualSqlInvalidADoesNotEraseValidFreshBInGetResponse() {
        fact("a",at,1.4,Instant.now());fact("b",at,0.6,Instant.now());
        var scope=mock(SystemScopeService.class);
        com.observability.security.ScopeBoundaryFixture.grant(scope, "a", "b");
        var controller=new com.observability.controller.MetricsQueryController(service(),catalog,Duration.ofMinutes(1),scope);
        var response=controller.queryGoverned("AGT-002",null,query().from(),query().to(),"5m",Map.of(),null);
        var result=response.getData();
        assertThat(result.points()).isNotEmpty().allSatisfy(p -> {
            assertThat(p.systemKey()).isEqualTo("b");assertThat(p.value()).isEqualTo(0.6);
        });
        assertThat(result.sourceStates()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "a",MetricDataStatus.NO_DATA,"b",MetricDataStatus.FRESH));
        // Preserve per-system data, but Topic 87 disallows a global AGT-002 value or threshold.
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.coverage()).isEqualTo("SPLIT_ONLY");
        assertThat(result.reason()).isEqualTo("DECISION_REQUIRED");
        assertThat(result.aggregatedValue()).isNull();
        assertThat(result.partialValue()).isNull();
        assertThat(result.perSystemValues().get("b").value()).isEqualTo(0.6);
        assertThat(result.thresholdStatus()).isEqualTo(MetricThresholdStatus.UNKNOWN);
        assertThat(result.points()).extracting(MetricPoint::systemKey).containsOnly("b");
        assertThat(response.getMeta().get("applied_systems")).isEqualTo(List.of("a","b"));
    }
    @Test void actualSqlInvalidADoesNotEraseStaleBInBatchResult() {
        fact("a",at,1.4,Instant.now());fact("b",at,0.6,Instant.now().minusSeconds(2000));
        // The production batch executor uses another connection: publish this fixture first.
        org.springframework.test.context.transaction.TestTransaction.flagForCommit();
        org.springframework.test.context.transaction.TestTransaction.end();
        try {
            var result=service().queryGovernedBatch(Map.of("AGT-002",query())).get("AGT-002");
            assertThat(result.sourceStates()).containsExactlyInAnyOrderEntriesOf(Map.of(
                    "a",MetricDataStatus.NO_DATA,"b",MetricDataStatus.STALE));
            assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
            assertThat(result.points()).isNotEmpty().allSatisfy(p -> assertThat(p.systemKey()).isEqualTo("b"));
        } finally { facts.deleteAll(); }
    }
    @Test void actualSqlLatestInvalidAWithOlderValidAIsStaleWhileBStaysFresh() {
        fact("a",at.minusSeconds(300),0.4,Instant.now());
        fact("a",at,1.4,Instant.now());fact("b",at,0.6,Instant.now());
        var result=service().queryGoverned(query());
        assertThat(result.sourceStates()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "a",MetricDataStatus.STALE,"b",MetricDataStatus.FRESH));
        // B's fresh value decides the merged state; A's rejected observation stays in A's own state.
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).extracting(MetricPoint::value).containsExactlyInAnyOrder(0.4,0.6);
    }
    @Test void actualSqlOlderInvalidADoesNotDowngradeItsLatestValidObservation() {
        fact("a",at.minusSeconds(300),1.4,Instant.now());fact("a",at,0.4,Instant.now());
        fact("b",at,0.6,Instant.now());
        var result=service().queryGoverned(query());
        assertThat(result.sourceStates()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "a",MetricDataStatus.FRESH,"b",MetricDataStatus.FRESH));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).extracting(MetricPoint::value).containsExactlyInAnyOrder(0.4,0.6);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value=MetricDataStatus.class,names={"FRESH","WAITING_SOURCE"})
    void emptyPhysicalFreshAndWaitingNormalizationKeepsEveryOriginalNonFreshSystem(MetricDataStatus emptyStatus) {
            var result=service(q -> MetricQueryResult.empty(q,emptyStatus,"empty-port")
                    .withSourceStates(Map.of("a",MetricDataStatus.FRESH,"b",MetricDataStatus.STALE,
                            "c",MetricDataStatus.WAITING_SOURCE,"d",MetricDataStatus.NO_DATA)))
                    .queryGoverned(catalog.governQuery("RUN-011",null,query().from(),at,"5m",Map.of())
                            .withGrantedSystemKeys(List.of("a","b","c","d")));
            assertThat(result.points()).isEmpty();
            assertThat(result.sourceStates()).containsExactlyInAnyOrderEntriesOf(Map.of(
                    "a",MetricDataStatus.NO_DATA,"b",MetricDataStatus.STALE,
                    "c",MetricDataStatus.WAITING_SOURCE,"d",MetricDataStatus.NO_DATA));
            assertThat(result.status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
            assertThat(result.source()).isEqualTo("empty-port");
    }
    void fact(String system,Instant end,double value,Instant observed) {
        MetricFact f=new MetricFact();f.setFingerprint(UUID.randomUUID().toString());f.setSystemKey(system);
        f.setMetricId("AGT-002");f.setCanonicalName(catalog.describe("AGT-002").canonicalName());
        f.setAggWindow("5m");f.setWindowStart(end.minusSeconds(300));f.setWindowEnd(end);
        f.setObservedAt(observed);f.setIngestedAt(Instant.now());f.setValue(value);
        f.setInstrument(MetricInstrument.GAUGE);f.setTemporality(MetricAggregationTemporality.DELTA);
        f.setSource("sql-percent-review-fixture");f.setStatus(MetricDataStatus.FRESH);
        f.setTagsJson(mapper.valueToTree(query().tags()).toString());facts.saveAndFlush(f);
    }
}
