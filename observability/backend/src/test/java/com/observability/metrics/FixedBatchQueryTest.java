package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

import static com.observability.metrics.FixedBatchQuery.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FixedBatchQueryTest {
    static final Instant START = Instant.parse("2026-12-22T23:55:00Z");
    static final Instant MID = START.plusSeconds(300), END = MID.plusSeconds(300);
    static final String SYSTEM = "test-a";
    final BackendMetricCatalog catalog = new BackendMetricCatalog();
    final MetricFactRepository repo = mock(MetricFactRepository.class);
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    @TempDir Path dir;
    final List<MetricFact> facts = new ArrayList<>();
    final Set<String> origins = new HashSet<>();
    List<Coverage> coverage = List.of(new Coverage(MID,null,List.of(),true,true),
            new Coverage(END,null,List.of(),true,true));
    Instant asOf = END.plusSeconds(120);
    int missing;

    MetricFact add(String id, Instant at, double value) {
        var f = new MetricFact();
        f.setMetricId(id);
        f.setSystemKey(SYSTEM);
        f.setFingerprint("fp" + facts.size());
        f.setWindowEnd(at);
        f.setWindowStart(at.minusMillis(1));
        f.setValue(value);
        f.setIngestedAt(END);
        f.setSourceSeriesKey(id);
        f.setSource("otlp");
        f.setAggWindow("raw");
        f.setInstrument(MetricInstrument.COUNTER);
        f.setTemporality(MetricAggregationTemporality.DELTA);
        f.setStatus(MetricDataStatus.FRESH);
        f.setCanonicalName(catalog.describe(id).canonicalName());
        f.setTagsJson(mapper.valueToTree(catalog.describe(id).fixedTags()).toString());
        facts.add(f);
        return f;
    }

    MetricQuery query(String id) {
        return catalog.governQuery(id,null,START,END,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM));
    }

    FixedBatchQuery port() throws Exception {
        List<Proof> proofs = new ArrayList<>();
        for (var f : facts) proofs.add(new Proof(f.getFingerprint(),"a", proofs.size()+1,
                origins.contains(f.getFingerprint()),digest(f)));
        var batch = new Batch(SYSTEM,"v1",catalog.catalogVersion(),catalog.contentSha256(),START,END,asOf,END,
                Map.of("a",proofs.size()+missing),proofs,coverage);
        var file = dir.resolve(UUID.randomUUID()+".json").toFile();
        mapper.writeValue(file,List.of(batch));
        when(repo.findBySystemKeyAndMetricIdInAndWindowEndGreaterThanAndWindowEndLessThanEqualOrderByWindowEndAsc(
                SYSTEM, RAW,START,END)).thenAnswer(call -> facts.stream()
                .sorted(Comparator.comparing(MetricFact::getWindowEnd)).toList());
        return new FixedBatchQuery(repo,catalog,mapper,file.getPath());
    }

    @ParameterizedTest
    @ValueSource(strings={"missing", "first", "input", "output", "zero", "full", "outside"})
    void completenessFollowsEffectiveCohort(String scenario) throws Exception {
        boolean reverse = scenario.equals("first");
        Instant known = reverse ? END : MID, other = reverse ? MID : END;
        var a = List.of("a","b");
        var b = List.of("c","d","e");
        boolean outside = scenario.equals("outside");
        boolean full = scenario.equals("full"), zero = scenario.equals("zero");
        coverage = List.of(new Coverage(known,a,a,true,true),
                new Coverage(other,b,outside ? List.of() : b,full || zero,true));
        add("REL-016",known,2);
        add("REL-016",other,3);
        add("RUN-011",known,150);
        add("RUN-012",known,50);
        if (full || zero || scenario.equals("input")) add("RUN-011",other,zero ? 0 : 240);
        if (full || zero || scenario.equals("output")) add("RUN-012",other,zero ? 0 : 60);
        var ids = List.of("REL-016","RUN-014","RUN-024","RUN-011","RUN-012");
        var reader = port();
        var results = reader.queryAll(ids.stream().map(this::query).toList());
        assertThat(results.get("REL-016").rangeSummary().value()).isEqualTo(5d);
        if (scenario.equals("missing")) {
            org.junit.jupiter.api.Assertions.assertAll(
                    () -> assertThat(results.get("RUN-014").rangeSummary()).isNull(),
                    () -> assertThat(results.get("RUN-024").rangeSummary()).isNull());
        }
        for (var id : ids) {
            var summary = results.get(id).rangeSummary();
            assertThat(reader.query(query(id)).rangeSummary()).isEqualTo(summary);
            if (id.equals("REL-016")) continue;
            if (!full && !zero && !outside) {
                assertThat(summary).as(id).isNull();
            } else {
                assertThat(summary.value()).isEqualTo(switch (id) {
                    case "RUN-011" -> full ? 390d : 150d;
                    case "RUN-012" -> full ? 110d : 50d;
                    case "RUN-014" -> full ? 500d : 200d;
                    default -> zero ? 40d : 100d;
                });
            }
        }
    }

    @Test void twoBucketsUseSameCohortAndOneRead() throws Exception {
        coverage = List.of(new Coverage(MID,List.of("1"),List.of("1"),true,true),
                new Coverage(END,List.of("2","3","4","5"),List.of("2","3","4"),true,true));
        add("RUN-011",MID,7);
        add("RUN-012",MID,3);
        add("REL-016",MID,1);
        add("RUN-011",END,72);
        add("RUN-012",END,18);
        add("REL-016",END,4);
        var actual = port().queryAll(List.of(query("RUN-024"),query("REL-016"),query("RUN-014")));
        assertThat(actual.get("RUN-024").points()).extracting(MetricPoint::value).containsExactly(10d,30d);
        assertThat(actual.get("RUN-024").rangeSummary().value()).isEqualTo(25d);
        assertThat(actual.get("RUN-014").rangeSummary().value()).isEqualTo(100d);
        assertThat(actual.get("REL-016").rangeSummary().value()).isEqualTo(5d);
        verify(repo).findBySystemKeyAndMetricIdInAndWindowEndGreaterThanAndWindowEndLessThanEqualOrderByWindowEndAsc(
                SYSTEM,RAW,START,END);
    }

    @Test void twoPublicationsCannotSplitOneBatch() throws Exception {
        add("RUN-011",MID,7);
        add("RUN-012",MID,3);
        var reader = port();
        var queries = List.of(query("RUN-011"),query("RUN-012"),query("RUN-014"));
        var docs = catalog.listCatalog().stream()
                .map(e -> com.observability.metrics.catalog.MetricCatalogDocument.fromEntry(e,mapper)).toList();
        var first = catalog.prepareSnapshot("revision-a",catalog.sourceSha256(),"a",docs);
        var second = catalog.prepareSnapshot("revision-b",catalog.sourceSha256(),"b",docs);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var attempting = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        doAnswer(invocation -> {
            entered.countDown();
            assertThat(release.await(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            return facts;
        }).when(repo).findBySystemKeyAndMetricIdInAndWindowEndGreaterThanAndWindowEndLessThanEqualOrderByWindowEndAsc(
                SYSTEM,RAW,START,END);
        try {
            var read = pool.submit(() -> reader.queryAll(queries));
            assertThat(entered.await(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var write = pool.submit(() -> {
                attempting.countDown();
                for (var version : List.of(first,second))
                    catalog.withExclusivePublication(() -> { catalog.replaceSnapshot(version); return null; });
            });
            assertThat(attempting.await(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> write.get(100,java.util.concurrent.TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            release.countDown();
            assertThat(read.get(10,java.util.concurrent.TimeUnit.SECONDS).get("RUN-014").rangeSummary().value()).isEqualTo(10d);
            write.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(catalog.catalogVersion()).isEqualTo("revision-b");
            assertThat(reader.queryAll(queries).values()).allMatch(v -> v.status()==MetricDataStatus.WAITING_SOURCE);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test void nineTurnsExcludeLeftEdgeAndUseMinutePeak() throws Exception {
        var cohort = java.util.stream.IntStream.range(0,9).mapToObj(Integer::toString).toList();
        coverage = List.of(new Coverage(END,cohort,cohort,true,true));
        add("REL-016",MID,120);
        add("REL-016",MID.plusSeconds(60),3);
        add("REL-016",MID.plusSeconds(120),6);
        add("RUN-011",END,70);
        add("RUN-012",END,20);
        var reader = port();
        for (var e : Map.of("RUN-024",10d,"RUN-014",90d,"REL-016",9d,"REL-001",0.1d).entrySet()) {
            var q = catalog.governQuery(e.getKey(),null,MID,END,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM));
            assertThat(reader.query(q).rangeSummary().value()).isEqualTo(e.getValue());
        }
    }

    @Test void d95MergesMinuteEndpointsBeforeTakingPeak() throws Exception {
        add("REL-016",MID,120);
        add("REL-016",END,3);
        add("REL-016",MID.plusSeconds(60),2);
        add("REL-016",MID.plusSeconds(60),4);
        var q = catalog.governQuery("REL-001",null,MID,END,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM));
        assertThat(port().query(q).rangeSummary().value()).isEqualTo(0.1);
        coverage = List.of(new Coverage(END,null,List.of(),true,false));
        assertThat(port().query(q).status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
        facts.subList(1,4).clear();
        assertThat(port().query(q).status()).isEqualTo(MetricDataStatus.NO_DATA);
    }

    @Test void midnightAndGraceRespectWatermarkAndSequence() throws Exception {
        add("RUN-011",MID.plusMillis(1),2);
        add("RUN-012",MID.plusMillis(1),1);
        add("RUN-011",MID,10);
        add("RUN-012",MID,3);
        asOf = END.plusSeconds(119);
        var partial = port().query(query("RUN-014")).rangeSummary();
        assertThat(partial.to()).isEqualTo(MID);
        assertThat(partial.value()).isEqualTo(13);
        asOf = END.plusSeconds(120);
        missing = 1;
        assertThat(port().query(query("RUN-014")).status()).isEqualTo(MetricDataStatus.WAITING_EVALUATION);
        missing = 0;
        assertThat(port().query(query("RUN-014")).rangeSummary().value()).isEqualTo(16);
    }

    @ParameterizedTest @ValueSource(ints={0,7,14})
    void deltaIsIndependentOfScrapePhase(int offset) throws Exception {
        for (int i : List.of(4,2,3)) add("REL-016",START.plusSeconds(offset+15L*i),i);
        assertThat(port().query(query("REL-016")).rangeSummary().value()).isEqualTo(9);
    }

    @Test void missingZeroTamperAndScope() throws Exception {
        add("RUN-011",MID,0);
        assertThat(port().query(query("RUN-014")).points()).isEmpty();
        add("RUN-012",MID,0);
        add("REL-016",MID,1);
        coverage = List.of(new Coverage(MID,List.of("failed"),List.of("failed"),true,true),
                new Coverage(END,null,List.of(),false,false));
        var p = port();
        assertThat(p.query(query("RUN-024")).rangeSummary().value()).isZero();
        assertThatThrownBy(() -> p.query(query("RUN-011").withSystemKey("test-b")))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(p.query(query("RUN-011").withGrantedSystemKeys(List.of())).points()).isEmpty();
        facts.get(0).setValue(47d);
        assertThat(p.query(query("RUN-014")).status()).isEqualTo(MetricDataStatus.WAITING_EVALUATION);
        doThrow(new IllegalStateException()).when(repo)
                .findBySystemKeyAndMetricIdInAndWindowEndGreaterThanAndWindowEndLessThanEqualOrderByWindowEndAsc(
                        SYSTEM,RAW,START,END);
        assertThat(p.query(query("RUN-014")).status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
    }

    @Test void trustedAndUnknownCumulativeOriginsNeverCrossGenerations() throws Exception {
        var first = add("RUN-011", START.plusSeconds(1),5);
        first.setTemporality(MetricAggregationTemporality.CUMULATIVE);
        assertThat(port().query(query("RUN-011")).points()).isEmpty();
        add("RUN-011", START.plusSeconds(2),8).setTemporality(MetricAggregationTemporality.CUMULATIVE);
        assertThat(port().query(query("RUN-011")).rangeSummary().value()).isEqualTo(3);
        origins.add(first.getFingerprint());
        for (int i : List.of(2,4)) {
            var next = add("RUN-011",START.plusSeconds(i+5),i);
            next.setTemporality(MetricAggregationTemporality.CUMULATIVE);
            next.setSourceSeriesKey("next");
            if (i==2) origins.add(next.getFingerprint());
        }
        assertThat(port().query(query("RUN-011")).rangeSummary().value()).isEqualTo(12);
        facts.get(3).setValue(1d);
        assertThat(port().query(query("RUN-011")).points()).isEmpty();
    }
}
