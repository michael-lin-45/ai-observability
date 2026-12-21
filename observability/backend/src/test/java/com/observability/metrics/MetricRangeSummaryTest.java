package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class MetricRangeSummaryTest {
    static final String SYSTEM = "mobile-bank-jiuwen-java";
    static final Instant FROM = Instant.parse("2026-11-06T17:05:00Z"), TO = Instant.parse("2026-11-07T17:35:00Z");
    static final ObjectMapper JSON = new ObjectMapper();
    static MetricQuery query() { return new MetricQuery("RUN-005", "gen_ai.client.operation.duration", FROM, TO, "5m", Map.of(), SYSTEM, List.of(SYSTEM)); }
    static MetricRangeSummary evaluate(MetricQuery q, List<MetricFact> rows) { return CumulativeTimerRangeSummary.evaluate(q, rows, Clock.fixed(TO, ZoneOffset.UTC), Duration.ofDays(1), true); }

    @Test void actualRetainedRowsSummarizeFourWithoutRepairingFiveMinuteBuckets() throws Exception {
        var repo = mock(MetricFactRepository.class);
        when(repo.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(any(),any(),any(),any())).thenReturn(rows());
        var sql = new SqlMetricQueryAdapter(repo, JSON, Clock.fixed(TO, ZoneOffset.UTC), Duration.ofDays(1));
        sql.configureRangeSummary(true);
        var result = sql.query(query());
        assertThat(result.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(result.source()).isEqualTo(SqlMetricQueryAdapter.INCOMPLETE_TIMER_BASELINE_SOURCE);
        assertThat(result.points()).isEmpty();
        var s = result.rangeSummary();assertThat(s.state()).isEqualTo("AVAILABLE");assertThat(s.count()).isEqualTo(4d);
        assertThat(s.sum()).isCloseTo(8945.9751, within(1e-6));assertThat(s.value()).isCloseTo(2236.493775, within(1e-6));
        verify(repo, times(1)).findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(any(),any(),any(),any());
    }
    @Test void defaultOffIsSeparateFromBadSource() throws Exception {
        var s = CumulativeTimerRangeSummary.evaluate(query(), rows(), Clock.systemUTC(), Duration.ofDays(1), false);
        assertThat(s.state()).isEqualTo("NOT_ENABLED");assertThat(s.count()).isNull();
    }
    @Test void duplicateCumulativeExportsNeverMultiplySamples() throws Exception { var r=rows();r.addAll(rows());assertThat(evaluate(query(),r).count()).isEqualTo(4d); }
    @Test void sameTimeConflictingExportMustNotBeTreatedAsAnotherSample() throws Exception {
        var data = rows();
        var conflict = rows().get(0);
        conflict.setSampleCount(conflict.getSampleCount() + 1);
        conflict.setSampleSum(conflict.getSampleSum() + 1);
        data.add(conflict);
        var result = evaluate(query(), data);
        assertThat(result.reason()).isEqualTo("SOURCE_CONFLICT");
        assertThat(result.count()).isNull();
        assertThat(result.value()).isNull();
    }

    @Test void cumulativeSumResetWithIncreasingCountRefusesWholeRange() throws Exception {
        var data = rows();
        var prior = data.stream().filter(f -> f.getSampleSum() > 0)
                .max(Comparator.comparing(MetricFact::getWindowEnd)).orElseThrow();
        var reset = rows().get(data.indexOf(prior));
        reset.setWindowEnd(prior.getWindowEnd().plusMillis(1));
        reset.setObservedAt(reset.getWindowEnd());
        reset.setSampleCount(prior.getSampleCount() + 1);
        reset.setSampleSum(0d);
        data.add(reset);
        var result = evaluate(query(), data);
        assertThat(result.reason()).isEqualTo("SOURCE_CONFLICT");
        assertThat(result.sum()).isNull();
        assertThat(result.value()).isNull();
    }

    @Test void serializedObjectOrderDoesNotChangeSourceDimensionsOrProof() throws Exception {
        var r=rows();var f=r.get(r.size()-1);var tags=JSON.readTree(f.getTagsJson());var reversed=JSON.createObjectNode();
        reversed.put(MetricRangeSourceMetadata.KEY,"{\"sourceStartVerified\":true,\"unit\":\"ms\",\"schemaVersion\":1}");
        tags.fields().forEachRemaining(e->{if(!e.getKey().equals(MetricRangeSourceMetadata.KEY))reversed.set(e.getKey(),e.getValue());});
        f.setTagsJson(JSON.writeValueAsString(reversed));assertThat(evaluate(query(),r).count()).isEqualTo(4d);
    }
    @Test void allSystemsEvenOneGrantIsNotExplicitSingleSystem() throws Exception { assertThat(evaluate(query().withSystemKey(null),rows()).reason()).isEqualTo("SINGLE_SYSTEM_REQUIRED"); }
    @Test void unresolvedOrUngrantedScopeStillThrows() { assertThatThrownBy(()->query().withSystemKey("other").readableSystemKeys()).isInstanceOf(org.springframework.security.access.AccessDeniedException.class); }
    @Test void sameKeySecondsOrMissingUnitRefusesBeforeMerge() throws Exception {for(String unit:new String[]{"s",null,"us"}){var r=rows();setProof(r.get(0),unit,true);assertThat(evaluate(query(),r).reason()).isEqualTo("UNIT_NOT_VERIFIED");assertThat(evaluate(query(),r).count()).isNull();}}
    @Test void inferredOrUnknownSourceStartRefusesEvenWithMs() throws Exception {var r=rows();setProof(r.get(0),"ms",false);assertThat(evaluate(query(),r).reason()).isEqualTo("UNKNOWN_PREFIX");}
    @Test void missingIdentityRefusesWholeSummary() throws Exception { var r=rows();r.get(0).setSourceSeriesKey(null);assertThat(evaluate(query(),r).reason()).isEqualTo("SOURCE_IDENTITY_MISSING"); }
    @Test void mixedGenerationWithSameKeyRefuses() throws Exception { var r=rows();r.get(r.size()-1).setWindowStart(FROM);assertThat(evaluate(query(),r).reason()).isEqualTo("SOURCE_CONFLICT"); }
    @Test void countResetDoesNotBecomeAnotherSuccessfulStart() throws Exception { var r=rows();r.get(r.size()-1).setSampleCount(0d);r.get(r.size()-1).setSampleSum(0d);assertThat(evaluate(query(),r).reason()).isEqualTo("SOURCE_CONFLICT"); }
    @Test void nonFiniteSumRefuses() throws Exception { var r=rows();r.get(0).setSampleSum(Double.NaN);assertThat(evaluate(query(),r).reason()).isEqualTo("INVALID_SOURCE_DATA"); }
    @Test void unsafeOrFractionalCountsRefuse() throws Exception { for(double c:new double[]{9007199254740992d,.5,-1}){var r=rows();r.get(0).setSampleCount(c);assertThat(evaluate(query(),r).reason()).isEqualTo("INVALID_SOURCE_DATA");} }
    @Test void noReceivedIntervalHasNullNumbers() { var s=evaluate(query(),List.of());assertThat(s.reason()).isEqualTo("NO_RECEIVED_INTERVALS");assertThat(s.count()).isNull();assertThat(s.value()).isNull(); }
    @Test void reportedZeroIsNotMissingOrZeroMean() throws Exception { var r=rows();r.forEach(f->{f.setSampleCount(0d);f.setSampleSum(0d);});var s=evaluate(query(),r);assertThat(s.reason()).isEqualTo("ZERO_SAMPLES");assertThat(s.count()).isZero();assertThat(s.sum()).isZero();assertThat(s.value()).isNull(); }
    @Test void trueZeroLatencyWithRealCountIsValid() throws Exception {var r=rows();r.forEach(f->f.setSampleSum(0d));var s=evaluate(query(),r);assertThat(s.state()).isEqualTo("AVAILABLE");assertThat(s.value()).isZero();assertThat(s.count()).isEqualTo(4d);}
    @Test void unknownNonZeroPrefixCannotPretendKnownStart() throws Exception {var r=rows();r.forEach(f->f.setWindowStart(f.getWindowEnd()));assertThat(evaluate(query(),r).reason()).isIn("UNKNOWN_PREFIX","SOURCE_CONFLICT");}
    @Test void insideGenerationNeedsExactLeftBoundarySample() throws Exception {var r=rows();var q=new MetricQuery("RUN-005",query().canonicalName(),Instant.parse("2026-11-07T17:05:00Z"),TO,"5m",Map.of(),SYSTEM,List.of(SYSTEM));assertThat(evaluate(q,r).reason()).isEqualTo("LEFT_BASELINE_MISSING");}
    @Test void realBoundarySnapshotAllowsOnlySubsequentDifference() throws Exception {var r=rows();var first=r.stream().min(Comparator.comparing(MetricFact::getWindowEnd)).orElseThrow();r=r.stream().filter(f->f.getSourceSeriesKey().equals(first.getSourceSeriesKey())).toList();var q=new MetricQuery("RUN-005",query().canonicalName(),first.getWindowEnd(),TO,"5m",Map.of(),SYSTEM,List.of(SYSTEM));assertThat(evaluate(q,r).state()).isEqualTo("AVAILABLE");assertThat(evaluate(q,r).count()).isEqualTo(r.get(r.size()-1).getSampleCount()-first.getSampleCount());}
    @Test void freshnessUsesSourceClockAndCannotTurnStaleFresh() throws Exception {var r=rows();var s=CumulativeTimerRangeSummary.evaluate(query(),r,Clock.fixed(TO.plusSeconds(86400),ZoneOffset.UTC),Duration.ofSeconds(30),true);assertThat(s.dataStatus()).isEqualTo(MetricDataStatus.STALE);assertThat(s.freshnessSeconds()).isGreaterThan(86400);}
    @Test void serializationAndCopyHelpersPreserveClosedExtension() throws Exception {
        var s=evaluate(query(),rows());var original=MetricQueryResult.unavailable(query(),"sql").withRangeSummary(s);
        var copy=original.withSource("sql-fallback").withSourceStates(Map.of(SYSTEM,MetricDataStatus.UNAVAILABLE)).withThresholdStatus(MetricThresholdStatus.UNKNOWN);
        assertThat(copy.rangeSummary()).isEqualTo(s);
        var mapper=JSON.copy().findAndRegisterModules();assertThat(mapper.readTree(mapper.writeValueAsBytes(copy)).path("rangeSummary").size()).isEqualTo(17);
        assertThat(mapper.readTree(mapper.writeValueAsBytes(MetricQueryResult.noData(query(),"sql"))).has("rangeSummary")).isFalse();
        var off=MetricQueryResult.noData(query(),"sql").withRangeSummary(MetricRangeSummary.empty(query(),"NOT_ENABLED","NOT_ENABLED"));assertThat(mapper.readTree(mapper.writeValueAsBytes(off)).path("rangeSummary").size()).isEqualTo(17);
    }
    static List<MetricFact> rows() throws Exception {
        var facts=new ArrayList<MetricFact>();try(var in=MetricRangeSummaryTest.class.getResourceAsStream("/metrics/d58-cumulative-boundary.json")) {
            for(var r:JSON.readTree(Objects.requireNonNull(in)).path("rows")) {
                var f=new MetricFact();f.setId(r.path("id").asLong());f.setSystemKey(SYSTEM);f.setSourceSeriesKey(r.path("source_series_key").asText());f.setMetricId("RUN-005");f.setCanonicalName("gen_ai.client.operation.duration");f.setWindowStart(instant(r.path("window_start").asText()));f.setWindowEnd(instant(r.path("window_end").asText()));f.setObservedAt(instant(r.path("observed_at").asText()));f.setAggWindow("raw");f.setSampleCount(r.path("sample_count").asDouble());f.setSampleSum(r.path("sample_sum").asDouble());f.setInstrument(MetricInstrument.TIMER);f.setTemporality(MetricAggregationTemporality.CUMULATIVE);f.setSource("otlp");f.setStatus(MetricDataStatus.FRESH);f.setTagsJson(r.path("tags_json").asText());f.setBucketCountsJson(r.path("bucket_counts_json").asText());f.setExplicitBoundsJson(r.path("explicit_bounds_json").asText());setProof(f,"ms",true);facts.add(f);
            }
        }return facts;
    }
    static void setProof(MetricFact f,String unit,boolean verified) throws Exception {
        var tags=JSON.readValue(f.getTagsJson(),new com.fasterxml.jackson.core.type.TypeReference<Map<String,String>>(){});
        f.setTagsJson(JSON.writeValueAsString(MetricRangeSourceMetadata.attach(tags,unit,verified)));
    }
    static Instant instant(String s){return LocalDateTime.parse(s.replace(' ','T')).toInstant(ZoneOffset.ofHours(8));}
}
