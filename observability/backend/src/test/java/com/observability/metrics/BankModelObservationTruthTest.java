package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.*;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.repository.*;
import com.observability.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual H2 truth isolation; common profile and non-bank source ownership remain unchanged. */
@DataJpaTest(showSql=false,properties="spring.jpa.hibernate.ddl-auto=create-drop")
class BankModelObservationTruthTest {
    static final String BANK="mobile-bank-jiuwen-java", RAW="bank.jiuwen.llm.execution.duration", REASON="OBSERVATION_ONLY_SOURCE";
    static final Instant NOW=Instant.parse("2026-11-01T00:00:00Z");
    @Autowired MetricFactRepository facts;
    final ObjectMapper json=new ObjectMapper();
    final SystemDirectory directory=mock(SystemDirectory.class);
    RedisMetricsService redis;MetricsAggRepository legacy;MetricRejectionLedger ledger;
    SqlMetricQueryAdapter sql;OtlpParserService parser;
    @BeforeEach void init(){
        registered(BANK,"openjiuwen-v1");
        redis=mock(RedisMetricsService.class);legacy=mock(MetricsAggRepository.class);ledger=MetricRejectionLedger.memoryOnly();
        var guard=mock(MetricCompatibilityGuard.class);when(guard.claim(anyString(),any())).thenReturn(true);
        var catalog=new BackendMetricCatalog();sql=new SqlMetricQueryAdapter(facts,json,Clock.fixed(NOW,ZoneOffset.UTC),Duration.ofMinutes(10));
        parser=new OtlpParserService(redis,legacy,mock(SpanRepository.class),mock(LogRepository.class),json,sql,catalog,guard,true,
                new SystemResolver(directory),directory,new SemanticMappingRepository(catalog),ledger,new IngestMaskingPolicy(),false);
    }
    void registered(String system,String profile){
        when(directory.systems()).thenReturn(List.of(new RegisteredSystem(system,profile,Set.of("owned-model-agent"),null,"ACTIVE")));
        when(directory.systemKeyForProducer("owned-model-producer")).thenReturn(Optional.of(system));
    }
    @ParameterizedTest @ValueSource(strings={"normal","explicit-id","other-scope","legacy-profile"})
    void rawBankObservationNeverPersistsOrReachesLegacy(String mode){
        if(mode.equals("legacy-profile"))registered(BANK,"legacy-default-v1");
        var metric=histogram(RAW,"ms",10000,mode.equals("explicit-id")?Map.of("ai.metric.id","RUN-005"):Map.of());
        var payload=payload(BANK,mode.equals("other-scope")?"other-observer":"bank.native-execution",metric);
        var outcome=parser.parseMetricsOutcome(payload);
        assertThat(outcome.traversed()).isEqualTo(1);assertThat(outcome.protocolRejected()).isEqualTo(1);assertThat(outcome.accepted()).isZero();
        assertThat(facts.count()).isZero();verifyNoInteractions(redis,legacy);
        assertThat(ledger.pendingCount(BANK,RAW,REASON)).isEqualTo(1);
        var query=sql.query(new MetricQuery("RUN-005","gen_ai.client.operation.duration",NOW,NOW,"5m",Map.of()).withGrantedSystemKeys(List.of(BANK)));
        assertThat(query.points()).isEmpty();assertThat(query.status()).isEqualTo(MetricDataStatus.NO_DATA);
    }
    @Test void nativeObservationScopeCannotPromoteRenamedDurationWithExplicitId(){
        var outcome=parser.parseMetricsOutcome(payload(BANK,"bank.native-execution",histogram("gen_ai.client.operation.duration","ms",10000,Map.of("ai.metric.id","RUN-005"))));
        assertThat(outcome.protocolRejected()).isEqualTo(1);assertThat(facts.count()).isZero();verifyNoInteractions(redis,legacy);
        assertThat(ledger.pendingCount(BANK,"gen_ai.client.operation.duration",REASON)).isEqualTo(1);
    }
    @Test void mixedBatchKeepsOnlyOriginalGenAiFactUnitBucketsQueryAndFingerprint()throws Exception {
        var payload=payload(BANK,"core.tracerotel",histogram("gen_ai.client.operation.duration","s",0.25,Map.of("gen_ai.request.model","owned-model")),histogram(RAW,"ms",10000,Map.of()));
        var outcome=parser.parseMetricsOutcome(payload);assertThat(outcome.traversed()).isEqualTo(2);assertThat(outcome.protocolRejected()).isEqualTo(1);
        assertThat(facts.findAll()).singleElement().satisfies(fact->{
            assertThat(fact.getMetricId()).isEqualTo("RUN-005");assertThat(fact.getSampleSum()).isEqualTo(250d);
            assertThat(fact.getValue()).isEqualTo(250d);assertThat(fact.getExplicitBoundsJson()).isEqualTo("[100.0,500.0]");
        });
        var fact=facts.findAll().get(0);String identity=fact.getFingerprint();
        var query=sql.query(new MetricQuery("RUN-005","gen_ai.client.operation.duration",NOW,NOW,"5m",Map.of()).withGrantedSystemKeys(List.of(BANK)));
        assertThat(query.status()).isEqualTo(MetricDataStatus.FRESH);assertThat(query.points()).singleElement().satisfies(point->assertThat(point.value()).isEqualTo(250d));
        parser.parseMetricsOutcome(payload);assertThat(facts.count()).isEqualTo(1);assertThat(facts.findAll().get(0).getFingerprint()).isEqualTo(identity);
        assertThat(ledger.pendingCount(BANK,RAW,REASON)).isEqualTo(2);verify(legacy,times(2)).save(any());
    }
    @ParameterizedTest @ValueSource(strings={"native-jiuwen","other-registered-system"})
    void nonBankRawNameRejectionAndCanonicalGenAiAcceptanceRemainUnchanged(String system){
        registered(system,"openjiuwen-v1");var outcome=parser.parseMetricsOutcome(payload(system,"bank.native-execution",histogram(RAW,"ms",40,Map.of())));
        // The old rule resolves an ID, but the catalog still rejects the raw non-canonical name.
        assertThat(outcome.protocolRejected()).isEqualTo(1);assertThat(facts.count()).isZero();
        assertThat(ledger.pendingCount(system,RAW,"NAME_MISMATCH")).isEqualTo(1);assertThat(ledger.pendingCount(system,RAW,REASON)).isZero();
        var canonical=parser.parseMetricsOutcome(payload(system,"bank.native-execution",histogram("gen_ai.client.operation.duration","s",0.25,Map.of("ai.metric.id","RUN-005"))));
        assertThat(canonical.protocolRejected()).isZero();assertThat(facts.findAll()).singleElement().satisfies(f->{assertThat(f.getSystemKey()).isEqualTo(system);assertThat(f.getMetricId()).isEqualTo("RUN-005");assertThat(f.getValue()).isEqualTo(250d);});
    }
    @Test void originalGenAiSourceStillUsesSecondsAndObservationScopeDoesNotBlockOtherMetricIds(){
        var genai=parser.parseMetricsOutcome(payload(BANK,"core.tracerotel",histogram("gen_ai.client.operation.duration","s",0.25,Map.of())));
        assertThat(genai.protocolRejected()).isZero();assertThat(facts.findAll()).singleElement().satisfies(f->assertThat(f.getValue()).isEqualTo(250d));
        var ttft=parser.parseMetricsOutcome(payload(BANK,"bank.native-execution",histogram("gen_ai.client.operation.time_to_first_chunk","s",0.25,Map.of())));
        assertThat(ttft.protocolRejected()).isZero();assertThat(facts.findAll()).hasSize(2);assertThat(facts.findAll().stream().map(f->f.getMetricId())).containsExactlyInAnyOrder("RUN-004","RUN-005");
    }
    @Test void nonStreamingTtftIsRejectedWhileStreamingTtftNormalizesToMs() {
        var nonStreaming=parser.parseMetricsOutcome(payload(BANK,"openjiuwen.gen_ai.model.v1",
                histogram("gen_ai.client.operation.time_to_first_chunk","s",0.25,Map.of("gen_ai.request.model","owned-model","streaming","false"))));
        assertThat(nonStreaming.protocolRejected()).isEqualTo(1);
        assertThat(facts.findAll()).isEmpty();
        assertThat(ledger.pendingCount(BANK,"gen_ai.client.operation.time_to_first_chunk","NON_STREAMING_TTFT_EXCLUDED")).isEqualTo(1);

        var streaming=parser.parseMetricsOutcome(payload(BANK,"openjiuwen.gen_ai.model.v1",
                histogram("gen_ai.client.operation.time_to_first_chunk","s",0.25,Map.of("gen_ai.request.model","owned-model","streaming","true"))));
        assertThat(streaming.protocolRejected()).isZero();
        assertThat(facts.findAll()).singleElement().satisfies(f->{
            assertThat(f.getMetricId()).isEqualTo("RUN-004");
            assertThat(f.getSampleSum()).isEqualTo(250d);
            assertThat(f.getValue()).isEqualTo(250d);
        });
    }
    @Test void finalCatalogFallbackCannotPromoteObservationWhenProfileHasNoRule(){
        registered(BANK,"bank-no-rules-v1");
        var emptyProfile=SemanticMappingRepository.fromYaml("""
            schema_version: "1.0"
            profile: bank-no-rules-v1
            semantic_mapping_version: "owned-fallback-test"
            match_rules: []
            """,new BackendMetricCatalog());
        var guard=mock(MetricCompatibilityGuard.class);when(guard.claim(anyString(),any())).thenReturn(true);
        parser=new OtlpParserService(redis,legacy,mock(SpanRepository.class),mock(LogRepository.class),json,sql,new BackendMetricCatalog(),guard,true,
                new SystemResolver(directory),directory,emptyProfile,ledger,new IngestMaskingPolicy(),false);
        var outcome=parser.parseMetricsOutcome(payload(BANK,"bank.native-execution",histogram("gen_ai.client.operation.duration","s",0.25,Map.of())));
        assertThat(outcome.protocolRejected()).isEqualTo(1);assertThat(facts.count()).isZero();verifyNoInteractions(redis,legacy);
        assertThat(ledger.pendingCount(BANK,"gen_ai.client.operation.duration",REASON)).isEqualTo(1);
    }
    OtlpMetricPayload payload(String system,String scope,Object... metrics){
        return json.convertValue(Map.of("resourceMetrics",List.of(Map.of("resource",Map.of("attributes",List.of(attr("service.name","owned-model-agent"),attr("system_key",system),attr("producer.id","owned-model-producer"))),"scopeMetrics",List.of(Map.of("scope",Map.of("name",scope),"metrics",Arrays.asList(metrics)))))),OtlpMetricPayload.class);
    }
    static final List<Double> FIXTURE_BOUNDS=List.of(0.1,0.5);

    Object histogram(String name,String unit,double sum,Map<String,String> tags){
        var point=Map.of("attributes",tags.entrySet().stream().map(e->attr(e.getKey(),e.getValue())).toList(),"startTimeUnixNano",Long.toString(NOW.minusSeconds(200).getEpochSecond()*1000000000L),"timeUnixNano",Long.toString(NOW.minusSeconds(10).getEpochSecond()*1000000000L),"count","1","sum",sum,"bucketCounts",consistentBucketCounts(sum,1L,FIXTURE_BOUNDS),"explicitBounds",FIXTURE_BOUNDS);
        return Map.of("name",name,"unit",unit,"histogram",Map.of("aggregationTemporality",2,"dataPoints",List.of(point)));
    }

    /**
     * Per-bucket OTLP counts for one modelled sample set (H-M9-HIST).
     *
     * <p>Bucket populations are not a cumulative prefix. Each sample lands in exactly
     * one bucket, the upper bound is inclusive, and the sum of {@code bucketCounts}
     * equals {@code count}. Aggregation temporality describes the time window of the
     * point; it does not make the bucket array monotone. A value of {@code 10000}
     * therefore sits in the overflow bucket, not in {@code (0.1,0.5]}.</p>
     */
    static List<Long> consistentBucketCounts(double sum,long count,List<Double>bounds){
        long[] populations=new long[bounds.size()+1];
        if(count>0){
            double value=sum/count;
            int index=bounds.size();
            for(int i=0;i<bounds.size();i++){ if(value<=bounds.get(i)){ index=i; break; } }
            populations[index]=count;
        }
        List<Long> counts=new ArrayList<>(populations.length);
        for(long value:populations) counts.add(value);
        return List.copyOf(counts);
    }

    /** Returns every OTLP histogram contradiction; empty means self-consistent. */
    static List<String> histogramInconsistencies(long count,double sum,List<Long> counts,List<Double>bounds){
        List<String> problems=new ArrayList<>();
        if(counts==null||counts.size()!=bounds.size()+1){ problems.add("SIZE_MISMATCH"); return problems; }
        long bucketSum=0;
        int populatedIndex=-1;
        int populatedBuckets=0;
        for(int i=0;i<counts.size();i++){
            long bucket=counts.get(i);
            if(bucket<0){ problems.add("NEGATIVE_BUCKET"); return problems; }
            bucketSum+=bucket;
            if(bucket>0){ populatedBuckets++; populatedIndex=i; }
        }
        if(bucketSum!=count) problems.add("BUCKET_SUM_NE_COUNT");
        if(count>0 && populatedBuckets==1){
            double value=sum/count;
            boolean withinLow=populatedIndex==0 || value>bounds.get(populatedIndex-1);
            boolean withinHigh=populatedIndex==bounds.size() || value<=bounds.get(populatedIndex);
            if(!(withinLow&&withinHigh)) problems.add("VALUE_OUTSIDE_POPULATED_BUCKET");
        }
        return problems;
    }

    /**
     * H-M9-HIST 独立证明：夹具的桶/count/sum 三者自洽，且校验器对旧的不自洽形态能判红。
     *
     * <p>范围声明：本用例只证明**负控夹具本身**不再自相矛盾，并把判红能力独立钉住。
     * 它**不**构成真实 SDK 样本证据，因此不销 EVT-10/EVT-12 的「缺真实源」结论。</p>
     */
    @Test void modelledHistogramsAreBucketCountSumConsistentAndDriftIsDetected(){
        for(double sum:new double[]{0.25,10000,40,0.05,0.5}){
            List<Long> counts=consistentBucketCounts(sum,1L,FIXTURE_BOUNDS);
            assertThat(histogramInconsistencies(1L,sum,counts,FIXTURE_BOUNDS))
                    .as("fixture sum %s must be self-consistent",sum).isEmpty();
            assertThat(counts.stream().mapToLong(Long::longValue).sum()).isEqualTo(1L);
        }
        assertThat(consistentBucketCounts(0.25,1L,FIXTURE_BOUNDS)).containsExactly(0L,1L,0L);
        assertThat(consistentBucketCounts(0.05,1L,FIXTURE_BOUNDS)).containsExactly(1L,0L,0L);
        assertThat(consistentBucketCounts(10000,1L,FIXTURE_BOUNDS)).containsExactly(0L,0L,1L);
        // 非单调的单桶计数是合法 OTLP；大数仍落在中间桶、以及桶合计不等于 count，必须判红
        assertThat(histogramInconsistencies(1L,0.25,List.of(0L,1L,0L),FIXTURE_BOUNDS)).isEmpty();
        assertThat(histogramInconsistencies(1L,10000,List.of(0L,1L,0L),FIXTURE_BOUNDS))
                .containsExactly("VALUE_OUTSIDE_POPULATED_BUCKET");
        assertThat(histogramInconsistencies(1L,0.25,List.of(0L,1L,1L),FIXTURE_BOUNDS))
                .containsExactly("BUCKET_SUM_NE_COUNT");
        assertThat(histogramInconsistencies(2L,0.5,List.of(0L,1L,0L),FIXTURE_BOUNDS))
                .containsExactly("BUCKET_SUM_NE_COUNT");
        assertThat(histogramInconsistencies(1L,0.25,List.of(0L,1L),FIXTURE_BOUNDS))
                .containsExactly("SIZE_MISMATCH");
        // 真实解析路径上产出的点也必须自洽，而不只是辅助函数自洽
        var payload=payload(BANK,"core.tracerotel",histogram("gen_ai.client.operation.duration","s",0.25,Map.of()));
        var point=payload.getResourceMetrics().get(0).getScopeMetrics().get(0).getMetrics().get(0)
                .getHistogram().getDataPoints().get(0);
        assertThat(histogramInconsistencies(Long.parseLong(point.getCount()),point.getSum(),
                point.getBucketCounts(),point.getExplicitBounds())).isEmpty();
    }
    static Object attr(String key,String value){return Map.of("key",key,"value",Map.of("stringValue",value));}
}
