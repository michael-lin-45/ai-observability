package com.observability.metrics;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.repository.*;
import com.observability.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.*;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real SQL and legacy projections: an invalid numeric sibling must not become zero. */
@DataJpaTest(showSql=false,properties="spring.jpa.hibernate.ddl-auto=create-drop")
class OtlpRawNumberValidationTest {
    @Autowired MetricFactRepository facts;
    @Autowired ObsMetricRejectionRepository rejectionRows;
    final ObjectMapper mapper=new ObjectMapper();
    RedisMetricsService redis;
    MetricsAggRepository legacy;
    OtlpParserService parser;
    MetricRejectionLedger ledger;

    @BeforeEach void setup() {
        redis=mock(RedisMetricsService.class); legacy=mock(MetricsAggRepository.class);
        var guard=mock(MetricCompatibilityGuard.class); when(guard.claim(any(),any())).thenReturn(true);
        var catalog=new BackendMetricCatalog(); ledger=new MetricRejectionLedger(rejectionRows,64);
        var sql=new SqlMetricQueryAdapter(facts,mapper,Clock.fixed(Instant.parse("2026-10-31T00:00:00Z"),ZoneOffset.UTC),Duration.ofMinutes(10));
        parser=new OtlpParserService(redis,legacy,mock(SpanRepository.class),mock(LogRepository.class),mapper,
                sql,catalog,guard,true,com.observability.support.RegisteredOtlpFixture.resolver("test-service"), null,
                new SemanticMappingRepository(catalog),ledger,new IngestMaskingPolicy(),false);
    }

    static Stream<org.junit.jupiter.params.provider.Arguments> invalidNumbers() {
        return Stream.of("sum","gauge").flatMap(kind -> Stream.of("missing","bad-int","bool-int","array-int","object-int",
                "fraction-int","fine-fraction-int","overflow-int","precision-int","both","bad-double","bool-double",
                "object-double","array-double","nan","positive-infinity","negative-infinity","double-overflow")
                .map(mode -> org.junit.jupiter.params.provider.Arguments.of(kind,mode)));
    }

    @ParameterizedTest @MethodSource("invalidNumbers")
    void badPointIsRejectedAndHealthySiblingsSurviveRetry(String kind,String mode) throws Exception {
        var root=payload(kind); var points=(ArrayNode)root.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/"+kind+"/dataPoints");
        var bad=(ObjectNode)points.get(0).deepCopy(); bad.remove("asInt"); bad.remove("asDouble");
        switch(mode) {
            case "bad-int" -> bad.put("asInt","broken");
            case "bool-int" -> bad.put("asInt",true);
            case "array-int" -> bad.putArray("asInt").add(1);
            case "object-int" -> bad.putObject("asInt").put("value",1);
            case "fraction-int" -> bad.put("asInt","1.5");
            case "fine-fraction-int" -> bad.put("asInt","1.0000000000000001");
            case "overflow-int" -> bad.put("asInt","9223372036854775808");
            case "precision-int" -> bad.put("asInt","9007199254740993");
            case "both" -> { bad.put("asInt","1"); bad.put("asDouble",1); }
            case "bad-double" -> bad.put("asDouble","broken");
            case "bool-double" -> bad.put("asDouble",true);
            case "object-double" -> bad.putObject("asDouble").put("value",1);
            case "array-double" -> bad.putArray("asDouble").add(1);
            case "nan" -> bad.put("asDouble","NaN");
            case "positive-infinity" -> bad.put("asDouble","Infinity");
            case "negative-infinity" -> bad.put("asDouble","-Infinity");
            case "double-overflow" -> bad.put("asDouble","1e999");
            default -> { }
        }
        bad.put("timeUnixNano","1793404770000000000");
        var zero=(ObjectNode)points.get(0).deepCopy(); zero.put("asDouble",0);zero.put("timeUnixNano","1793404780000000000");
        points.add(bad);points.add(zero);
        // Parsing the original raw tree must not coerce a bad value into a successful whole-batch zero.
        assertThatCode(() -> parser.parseMetrics(mapper.treeToValue(root,OtlpMetricPayload.class))).doesNotThrowAnyException();
        parser.parseMetrics(mapper.treeToValue(root,OtlpMetricPayload.class));
        assertThat(facts.findAll()).hasSize(2).extracting(row -> row.getValue()).containsExactlyInAnyOrder(.5,0d);
        verify(legacy,times(4)).save(any()); // two healthy points on each traversal; guard is intentionally always true.
        assertThat(ledger.pendingCount("mbank-demo",kind.equals("sum") ? "gen_ai.client.token.usage" : "ai.agent.run.concurrency",
                mode.equals("precision-int") ? "METRIC_NUMBER_STORAGE_PRECISION_UNSUPPORTED" : "INVALID_METRIC_NUMBER")).isEqualTo(2);
    }

    static Stream<String> validValues() {
        return Stream.of("\"asInt\":0","\"asInt\":\"0\"","\"asInt\":1.0","\"asInt\":\"1.0\"",
                "\"asInt\":1e2","\"asInt\":\"1e2\"","\"asInt\":\"9007199254740992\"",
                "\"asInt\":\"9007199254740994\"","\"asDouble\":0.5","\"asDouble\":\"0.5\"",
                "\"asDouble\":1e-2","\"asDouble\":0,\"asInt\":null");
    }

    @ParameterizedTest @MethodSource("validValues")
    void validProtoJsonNumbersAreNotMistakenForMissing(String fields) throws Exception {
        var root=payload("sum"); var point=(ObjectNode)root.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0");
        point.remove("asDouble");point.setAll((ObjectNode)mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree("{"+fields+"}"));
        parser.parseMetrics(mapper.treeToValue(root,OtlpMetricPayload.class));assertThat(facts.count()).isEqualTo(1);
    }

    @Test void negativeFiniteGaugeRemainsValid() throws Exception {
        var root=payload("gauge");((ObjectNode)root.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/gauge/dataPoints/0")).put("asDouble",-.5);
        parser.parseMetrics(mapper.treeToValue(root,OtlpMetricPayload.class));
        assertThat(facts.findAll()).singleElement().satisfies(row -> assertThat(row.getValue()).isEqualTo(-.5));
    }

    @Test void validLegacyDtoFingerprintsRemainByteCompatibleWithPreFixClasses() throws Exception {
        // Frozen from the independently launched pre-fix compiled DTO; not regenerated from this implementation.
        String[][] cases={
                {"\"asDouble\":0.5","5495b5713da1b55692576af5c123cf0a1a96ef1eaec0b79962af420be671c86f"},
                {"\"asDouble\":\"0.5\"","5495b5713da1b55692576af5c123cf0a1a96ef1eaec0b79962af420be671c86f"},
                {"\"asInt\":\"2\"","fc4d5230cbb40b8c6971e04b78973cf70fd1d041be9ce8adcb5135e674f5f762"},
                {"\"asInt\":1e2","3800c0e0511dd76ca20d7f78b4987a313a9f7a2e2ac2532dab959fadec6e1697"}};
        for(var sample:cases) {
            String body="{\"resourceMetrics\":[{\"scopeMetrics\":[{\"metrics\":[{\"name\":\"fixture\",\"sum\":{\"dataPoints\":[{"+sample[0]+"}]}}]}]}]}";
            var raw=mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(body);
            var dto=mapper.treeToValue(raw,OtlpMetricPayload.class);
            assertThat(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(mapper.writeValueAsBytes(dto)))).isEqualTo(sample[1]);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"-0","-0.0","-0e2"})
    void signedIntegerZeroDoesNotCreateAnotherFactForTheSameSourcePoint(String encoding) throws Exception {
        var root=payload("sum");
        var point=(ObjectNode)root.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0");
        point.put("asDouble",-0.0);
        parser.parseMetrics(mapper.treeToValue(root,OtlpMetricPayload.class));
        point.remove("asDouble");point.put("asInt",encoding);
        parser.parseMetrics(mapper.treeToValue(root,OtlpMetricPayload.class));
        assertThat(facts.count()).as("historically both encodings projected negative zero").isEqualTo(1);
    }

    private ObjectNode payload(String kind) throws Exception {
        var root=(ObjectNode)mapper.readTree("""
            {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"test-service"}}]},
            "scopeMetrics":[{"scope":{"name":"test"},"metrics":[{"name":"gen_ai.client.token.usage","unit":"{token}",
            "sum":{"aggregationTemporality":2,"isMonotonic":true,"dataPoints":[{"startTimeUnixNano":"1793404600000000000",
            "timeUnixNano":"1793404790000000000","asDouble":0.5,"attributes":[{"key":"gen_ai.token.type","value":{"stringValue":"input"}}]}]}}]}]}]}
            """);
        if(kind.equals("gauge")) {
            var metric=(ObjectNode)root.at("/resourceMetrics/0/scopeMetrics/0/metrics/0");
            var points=metric.get("sum").get("dataPoints");metric.remove("sum");metric.putObject("gauge").set("dataPoints",points);
            metric.put("name","ai.agent.run.concurrency").put("unit","1");((ObjectNode)points.get(0)).putArray("attributes");
        }
        return root;
    }
}
