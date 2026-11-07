package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Real retained source rows, no network/model calls and no invented historical baseline. */
class CumulativeTimerBaselineTest {
    private static final String SYSTEM="mobile-bank-jiuwen-java";
    private static final String DIAGNOSTIC="sql-cumulative-timer-baseline-missing";
    private static final Instant BOUNDARY=Instant.parse("2026-11-07T17:05:00Z");
    private static final ObjectMapper JSON=new ObjectMapper();

    @Test void actualAlignedPageMustNotPresentTwoOfFourCallsAsCompleteMean() throws Exception {
        var result=query(rows(),BOUNDARY.minusSeconds(86400),BOUNDARY.plusSeconds(1800),Map.of(),List.of(SYSTEM));
        assertThat(result.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(result.source()).isEqualTo(DIAGNOSTIC);
        assertThat(result.points()).isEmpty();
        assertThat(result.sourceUpdatedAt()).isEqualTo(Instant.parse("2026-11-07T17:05:23.057598Z"));
    }
    @Test void actualNonAlignedWindowStillContainsFourSourceCalls() throws Exception {
        var result=query(rows(),BOUNDARY.minusSeconds(870),BOUNDARY.plusSeconds(30),Map.of(),List.of(SYSTEM));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().satisfies(p->{assertThat(p.count()).isEqualTo(4d);assertThat(p.sum()).isCloseTo(8945.9751,within(1e-6));});
    }
    @Test void explicitZeroBeforeBoundaryIsAUnitControlNotHistoricalRepair() throws Exception {
        var facts=rows();addZeroControls(facts,BOUNDARY.minusMillis(1));
        var result=query(facts,BOUNDARY.plusSeconds(300),BOUNDARY.plusSeconds(300),Map.of(),List.of(SYSTEM));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().satisfies(p->assertThat(p.count()).isEqualTo(4d));
    }
    @Test void firstZeroInsideWindowIsValidBaselineWithoutInventingObservations() throws Exception {
        var facts=rows();addZeroControls(facts,BOUNDARY.plusMillis(1));
        assertThat(query(facts,BOUNDARY.plusSeconds(300),BOUNDARY.plusSeconds(300),Map.of(),List.of(SYSTEM)).points()).singleElement().satisfies(p->assertThat(p.count()).isEqualTo(4d));
    }
    @Test void knownSeriesStartsExactlyAtBoundaryNeedsNoSyntheticRow() throws Exception {
        var facts=rows();facts.forEach(f->f.setWindowStart(BOUNDARY));
        assertThat(query(facts,BOUNDARY.plusSeconds(300),BOUNDARY.plusSeconds(300),Map.of(),List.of(SYSTEM)).points()).singleElement().satisfies(p->assertThat(p.count()).isEqualTo(4d));
    }
    @Test void subsequentWindowRecoversUsingRetainedActualBaseline() throws Exception {
        var facts=rows();var next=cloneFact(facts.get(facts.size()-1));next.setWindowEnd(BOUNDARY.plusSeconds(360));next.setObservedAt(next.getWindowEnd());next.setSampleCount(next.getSampleCount()+1);next.setSampleSum(next.getSampleSum()+100);facts.add(next);
        var result=query(facts,BOUNDARY.plusSeconds(600),BOUNDARY.plusSeconds(600),Map.of(),List.of(SYSTEM));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);assertThat(result.points()).singleElement().satisfies(p->{assertThat(p.count()).isEqualTo(1d);assertThat(p.sum()).isCloseTo(100,within(1e-6));});
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void authorizedAllSystemsPreservesMissingBaselineDiagnosisRegardlessOfOrder(boolean reverse) throws Exception {
        String empty=reverse?"empty-system":"zz-empty-system";var systems=List.of(SYSTEM,empty);
        var result=query(rows(),BOUNDARY.plusSeconds(300),BOUNDARY.plusSeconds(300),Map.of(),systems);
        assertThat(result.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);assertThat(result.source()).isEqualTo(DIAGNOSTIC);assertThat(result.points()).isEmpty();assertThat(result.sourceStates()).containsEntry(SYSTEM,MetricDataStatus.UNAVAILABLE).containsEntry(empty,MetricDataStatus.NO_DATA);
    }
    @Test void ungrantedAndFilteredBadSeriesCannotPoisonHealthyResult() throws Exception {
        var bad=rows();bad.forEach(f->{f.setSystemKey("ungranted");f.setTagsJson("{\"model\":\"other-model\"}");});
        var good=rows();good.forEach(f->f.setWindowStart(BOUNDARY));good.addAll(bad);
        var result=query(good,BOUNDARY.plusSeconds(300),BOUNDARY.plusSeconds(300),Map.of("model","sensenova-6.8-flash-lite"),List.of(SYSTEM));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);assertThat(result.points()).singleElement().satisfies(p->assertThat(p.count()).isEqualTo(4d));
    }
    @Test void validOtherSystemCannotBecomeAnAllSystemsPartialValue() throws Exception {
        var facts=rows();var good=rows();good.forEach(f->{f.setSystemKey("healthy-system");f.setWindowStart(BOUNDARY);});facts.addAll(good);
        var all=query(facts,BOUNDARY.plusSeconds(300),BOUNDARY.plusSeconds(300),Map.of(),List.of(SYSTEM,"healthy-system"));
        assertThat(all.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);assertThat(all.source()).isEqualTo(DIAGNOSTIC);assertThat(all.points()).isEmpty();assertThat(all.sourceStates()).containsEntry("healthy-system",MetricDataStatus.FRESH);
        assertThat(query(facts,BOUNDARY.plusSeconds(300),BOUNDARY.plusSeconds(300),Map.of(),List.of("healthy-system")).points()).singleElement().satisfies(p->assertThat(p.count()).isEqualTo(4d));
    }
    @Test void sameSystemFilteredModelCannotPoisonHealthyResult() throws Exception {
        var bad=rows();bad.forEach(f->f.setTagsJson("{\"model\":\"other-model\"}"));
        var good=rows();good.forEach(f->f.setWindowStart(BOUNDARY));good.addAll(bad);
        assertThat(query(good,BOUNDARY.plusSeconds(300),BOUNDARY.plusSeconds(300),Map.of("model","sensenova-6.8-flash-lite"),List.of(SYSTEM)).points()).singleElement().satisfies(p->assertThat(p.count()).isEqualTo(4d));
    }
    @Test void deltaTimerDoesNotRequireCumulativeBaseline() throws Exception {
        var facts=rows();facts=facts.stream().filter(f->f.getSampleCount()==1d).limit(1).toList();facts.forEach(f->f.setTemporality(MetricAggregationTemporality.DELTA));
        assertThat(query(facts,BOUNDARY.plusSeconds(300),BOUNDARY.plusSeconds(300),Map.of(),List.of(SYSTEM)).points()).singleElement().satisfies(p->assertThat(p.count()).isEqualTo(1d));
    }
    private static MetricQueryResult query(List<MetricFact> rows,Instant from,Instant to,Map<String,String> tags,List<String> systems){
        var normalized=systems.stream().distinct().sorted().toList();
        var repository=mock(MetricFactRepository.class);when(repository.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(eq("RUN-005"),eq(normalized),any(),any())).thenAnswer(i->rows.stream().filter(f->systems.contains(f.getSystemKey())&&!f.getWindowEnd().isBefore(i.getArgument(2,Instant.class))&&!f.getWindowEnd().isAfter(i.getArgument(3,Instant.class))).sorted(Comparator.comparing(MetricFact::getWindowEnd)).toList());
        var sql=new SqlMetricQueryAdapter(repository,JSON,Clock.fixed(to,ZoneOffset.UTC),Duration.ofDays(1));
        return sql.query(new MetricQuery("RUN-005","gen_ai.client.operation.duration",from,to,"5m",tags).withGrantedSystemKeys(systems));
    }
    private static List<MetricFact> rows() throws Exception {
        var facts=new ArrayList<MetricFact>();try(var input=CumulativeTimerBaselineTest.class.getResourceAsStream("/metrics/d58-cumulative-boundary.json")){
            for(var r:JSON.readTree(Objects.requireNonNull(input)).path("rows")){
                var f=new MetricFact();f.setId(r.path("id").asLong());f.setSystemKey(r.path("system_key").asText());f.setSourceSeriesKey(r.path("source_series_key").asText());f.setMetricId("RUN-005");f.setCanonicalName("gen_ai.client.operation.duration");f.setWindowStart(instant(r.path("window_start").asText()));f.setWindowEnd(instant(r.path("window_end").asText()));f.setObservedAt(instant(r.path("observed_at").asText()));f.setAggWindow("raw");f.setSampleCount(r.path("sample_count").asDouble());f.setSampleSum(r.path("sample_sum").asDouble());f.setValue(r.path("metric_value").asDouble());f.setInstrument(MetricInstrument.TIMER);f.setTemporality(MetricAggregationTemporality.CUMULATIVE);f.setSource("otlp");f.setStatus(MetricDataStatus.FRESH);f.setTagsJson(r.path("tags_json").asText());f.setBucketCountsJson(r.path("bucket_counts_json").asText());f.setExplicitBoundsJson(r.path("explicit_bounds_json").asText());facts.add(f);
            }
        }return facts;
    }
    private static Instant instant(String value){return LocalDateTime.parse(value.replace(' ','T')).toInstant(ZoneOffset.ofHours(8));}
    private static MetricFact cloneFact(MetricFact f) {
        var c=new MetricFact();c.setId(f.getId());c.setSystemKey(f.getSystemKey());c.setSourceSeriesKey(f.getSourceSeriesKey());c.setMetricId(f.getMetricId());c.setCanonicalName(f.getCanonicalName());c.setWindowStart(f.getWindowStart());c.setWindowEnd(f.getWindowEnd());c.setObservedAt(f.getObservedAt());c.setAggWindow(f.getAggWindow());c.setSampleCount(f.getSampleCount());c.setSampleSum(f.getSampleSum());c.setValue(f.getValue());c.setInstrument(f.getInstrument());c.setTemporality(f.getTemporality());c.setSource(f.getSource());c.setStatus(f.getStatus());c.setTagsJson(f.getTagsJson());c.setBucketCountsJson(f.getBucketCountsJson());c.setExplicitBoundsJson(f.getExplicitBoundsJson());return c;
    }
    private static void addZeroControls(List<MetricFact> facts,Instant at) throws Exception {
        var seen=new HashSet<String>();var zeros=new ArrayList<MetricFact>();for(var f:facts)if(seen.add(f.getSourceSeriesKey())){var z=cloneFact(f);z.setId(-f.getId());z.setWindowEnd(at);z.setObservedAt(at);z.setSampleCount(0d);z.setSampleSum(0d);z.setValue(null);z.setBucketCountsJson("[0,0,0,0,0,0,0,0,0,0,0,0,0,0]");zeros.add(z);}facts.addAll(zeros);
    }
}
