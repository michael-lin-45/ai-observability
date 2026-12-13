package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.model.MetricFact;
import com.observability.model.Session;
import com.observability.repository.*;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@DataJpaTest(showSql=false,properties="spring.jpa.hibernate.ddl-auto=create-drop")
class Task1ReviewSourceSqlTest {
    @Autowired MetricFactRepository facts;
    @Autowired SessionRepository sessions;
    @Autowired SpanRepository spans;
    final BackendMetricCatalog catalog=new BackendMetricCatalog();
    final ObjectMapper mapper=new ObjectMapper();
    final SystemQueryScope scope=new SystemQueryScope(null,Set.of("a","b"));
    ScopedAuxiliaryMetrics adapter() {
        return new ScopedAuxiliaryMetrics(new SqlMetricQueryAdapter(facts,mapper,Duration.ofMinutes(10),catalog),catalog,mapper);
    }
    @Test void actualSqlFreshAAndStaleBPreserveBothSystemStates() {
        Instant at=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(90);
        fact("a",at,Instant.now(),"RUN-011");fact("b",at,Instant.now().minusSeconds(2000),"RUN-011");
        var result=adapter().query("RUN-011",at.minusSeconds(300),at.plusSeconds(30),"5m",scope);
        // A's valid value decides the merged state (2026-12-13); B keeps STALE in its own state.
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.sourceStates()).containsEntry("a",MetricDataStatus.FRESH).containsEntry("b",MetricDataStatus.STALE);
        var token=new TokenCostService(null,null,null,mapper);
        org.springframework.test.util.ReflectionTestUtils.setField(token,"scopedMetrics",adapter());
        var tokenResult=token.getTrend(at.minusSeconds(300),at.plusSeconds(30),"model",scope);
        assertThat(tokenResult).containsKey("system_source_states");
        // The page state follows the per-metric merged state; B's STALE stays in system_source_states.
        assertThat(tokenResult.get("sourceStatus")).isEqualTo("FRESH");
        assertSourceStates(tokenResult,"RUN-011");
        var agent=new AgentPerformanceService(null,spans,null,mapper);
        org.springframework.test.util.ReflectionTestUtils.setField(agent,"scopedMetrics",adapter());
        assertSourceStates(agent.getPerformance(at.minusSeconds(300),at.plusSeconds(30),"llm",scope),"RUN-011");
        assertSourceStates(agent.getBoxplotData(at.minusSeconds(300),at.plusSeconds(30),"llm",scope),"RUN-011");
        assertSourceStates(agent.getScatterData(at.minusSeconds(300),at.plusSeconds(30),"llm",scope),"RUN-011");
    }
    @Test void actualSqlFreshAAndAbsentBAndCatalogWaitingKeepTheWholeGrantSet() {
        Instant at=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(90);fact("a",at,Instant.now(),"RUN-011");
        var result=adapter().query("RUN-011",at.minusSeconds(300),at.plusSeconds(30),"5m",scope);
        assertThat(result.sourceStates()).containsEntry("a",MetricDataStatus.FRESH).containsEntry("b",MetricDataStatus.NO_DATA);
    }
    @Test void catalogWaitingCarriesEverySystemEvenWithNoSqlFacts() {
        Instant at=Instant.now();
        var waiting=adapter().query("GOV-016",at.minusSeconds(300),at,"5m",scope);
        assertThat(waiting.sourceStates()).containsEntry("a",MetricDataStatus.WAITING_EXTERNAL).containsEntry("b",MetricDataStatus.WAITING_EXTERNAL);
    }
    @Test void physicalSqlResultItselfRetainsFreshAndStaleSystems() {
        Instant at=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(90);
        fact("a",at,Instant.now(),"RUN-011");fact("b",at,Instant.now().minusSeconds(2000),"RUN-011");
        var query=catalog.governQuery("RUN-011",null,at.minusSeconds(300),at.plusSeconds(30),"5m",Map.of()).withGrantedSystemKeys(List.of("a","b"));
        var result=new SqlMetricQueryAdapter(facts,mapper,Duration.ofMinutes(10),catalog).query(query);
        assertThat(result.sourceStates()).containsEntry("a",MetricDataStatus.FRESH).containsEntry("b",MetricDataStatus.STALE);
    }
    @Test void actualSqlHistoryAndTrendMetaRetainSystemStatesIncludingMissingAndWaiting() {
        Instant at=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(90);
        fact("a",at,Instant.now(),"RUN-011");fact("b",at,Instant.now().minusSeconds(2000),"RUN-011");
        var service=new MetricsQueryService(null,null,null,spans,mapper,null,null,
                catalog,new DerivedMetricEvaluator(),new MetricThresholdEvaluator());
        org.springframework.test.util.ReflectionTestUtils.setField(service,"scopedAuxiliaryMetrics",adapter());
        var scopeService=mock(com.observability.security.SystemScopeService.class);
        when(scopeService.requireReadableSystems(null,null)).thenReturn(List.of("a","b"));
        var controller=new com.observability.controller.MetricsQueryController(service,catalog,Duration.ofMinutes(1),scopeService);
        var history=controller.getHistory(at.minusSeconds(300),at.plusSeconds(30),"5m",null,null);
        var trend=controller.getTrend(1,null,null);
        for(var meta:List.of(history.getMeta(),trend.getMeta())) {
            assertThat(meta).containsKey("system_source_states");
            @SuppressWarnings("unchecked") var states=(Map<String,Map<String,MetricDataStatus>>)meta.get("system_source_states");
            assertThat(states.get("RUN-011")).containsEntry("a",MetricDataStatus.FRESH).containsEntry("b",MetricDataStatus.STALE);
            assertThat(states.get("RUN-012")).containsEntry("a",MetricDataStatus.NO_DATA).containsEntry("b",MetricDataStatus.NO_DATA);
        }
        @SuppressWarnings("unchecked") var historyStates=(Map<String,Map<String,MetricDataStatus>>)history.getMeta().get("system_source_states");
        assertThat(historyStates.get("GOV-016")).containsEntry("a",MetricDataStatus.WAITING_EXTERNAL).containsEntry("b",MetricDataStatus.WAITING_EXTERNAL);
    }
    @Test void emptyAndEntirelyUnratedDaysHaveNoMeasuredSatisfactionRate() {
        Instant from=Instant.parse("2026-10-01T16:00:00Z"),to=from.plusSeconds(172799);
        sessions.saveAndFlush(Session.builder().systemKey("a").producer("p").sessionId("unrated")
                .startTime(from.plusSeconds(60)).satisfactionRating("invalid-rating").build());
        var result=new SatisfactionService(sessions,null,null).getSatisfaction(from,to,scope);
        @SuppressWarnings("unchecked") var trend=(List<Map<String,Object>>)result.get("trend");
        assertThat(trend).hasSize(2).allSatisfy(day -> {
            assertThat(day.get("satisfiedRate")).isNull();
            assertThat(day.get("rated")).isEqualTo(0L);
            assertThat(day.get("sourceStatus")).isEqualTo("NO_DATA");
        });
    }
    @Test void governedCatalogEarlyReturnPreservesEveryGrantedSystemsWaitingState() {
        Instant at=Instant.now();
        var service=new MetricsQueryService(null,null,null,spans,mapper,null,null,
                catalog,new DerivedMetricEvaluator(),new MetricThresholdEvaluator());
        var result=service.queryGoverned(catalog.governQuery("GOV-016",null,at.minusSeconds(300),at,"5m",Map.of())
                .withGrantedSystemKeys(List.of("a","b")));
        assertThat(result.sourceStates()).containsEntry("a",MetricDataStatus.WAITING_EXTERNAL).containsEntry("b",MetricDataStatus.WAITING_EXTERNAL);
    }
    void fact(String system,Instant end,Instant observed,String id) {
        MetricFact f=new MetricFact();f.setFingerprint(UUID.randomUUID().toString());f.setSystemKey(system);
        f.setMetricId(id);f.setCanonicalName(catalog.describe(id).canonicalName());f.setAggWindow("5m");
        f.setWindowStart(end.minusSeconds(300));f.setWindowEnd(end);f.setObservedAt(observed);f.setIngestedAt(Instant.now());
        f.setValue(10.0);f.setInstrument(MetricInstrument.COUNTER);f.setTemporality(MetricAggregationTemporality.DELTA);
        f.setSource("sql-review-fixture");f.setStatus(MetricDataStatus.FRESH);
        Map<String,String> tags=new LinkedHashMap<>(catalog.governQuery(id,null,end.minusSeconds(300),end,"5m",Map.of()).tags());
        tags.put("model","m");f.setTagsJson(mapper.valueToTree(tags).toString());facts.saveAndFlush(f);
    }
    @SuppressWarnings("unchecked") void assertSourceStates(Map<String,Object> response,String id) {
        var states=(Map<String,Map<String,MetricDataStatus>>)response.get("system_source_states");
        assertThat(states.get(id)).containsEntry("a",MetricDataStatus.FRESH).containsEntry("b",MetricDataStatus.STALE);
    }
}
