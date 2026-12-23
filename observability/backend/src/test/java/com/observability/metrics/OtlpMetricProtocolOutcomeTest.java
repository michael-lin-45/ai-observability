package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.rpc.Status;
import com.observability.dto.OtlpMetricPayload;
import com.observability.controller.OtlpV1Receiver;
import com.observability.controller.OTLPReceiverController;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.openjiuwen.NormalizedOtlpIngest;
import com.observability.openjiuwen.ObservationIdentityQuarantine;
import com.observability.openjiuwen.OpenJiuwenCompatibilityRegistry;
import com.observability.openjiuwen.OpenJiuwenEnvelopeNormalizer;
import com.observability.openjiuwen.OtlpProtobufDecoder;
import com.observability.openjiuwen.OtlpProtobufIngest;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricFactRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.InstrumentationScope;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.metrics.v1.AggregationTemporality;
import io.opentelemetry.proto.metrics.v1.Gauge;
import io.opentelemetry.proto.metrics.v1.Histogram;
import io.opentelemetry.proto.metrics.v1.HistogramDataPoint;
import io.opentelemetry.proto.metrics.v1.Metric;
import io.opentelemetry.proto.metrics.v1.NumberDataPoint;
import io.opentelemetry.proto.metrics.v1.ResourceMetrics;
import io.opentelemetry.proto.metrics.v1.ScopeMetrics;
import io.opentelemetry.proto.metrics.v1.Sum;
import io.opentelemetry.proto.resource.v1.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Actual decoder -> normalizer -> parser -> SQL and official protobuf ACK, not a mocked ingest outcome. */
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class OtlpMetricProtocolOutcomeTest {
    private static final String SYSTEM = "raw-protocol-system";
    private static final String SERVICE = "raw-protocol-service";
    private static final String COUNTER = "gen_ai.client.token.usage";
    private static final Instant END = Instant.parse("2026-10-31T00:00:00Z");
    @Autowired MetricFactRepository facts;
    @Autowired JdbcTemplate jdbc;
    final ObjectMapper mapper = new ObjectMapper();
    MetricRejectionLedger ledger;
    OtlpParserService parser;
    NormalizedOtlpIngest normalized;
    OtlpProtobufDecoder decoder;
    OtlpProtobufIngest protobuf;
    MetricsAggRepository legacy;
    RedisMetricsService redis;
    final List<String> claimAttempts = new ArrayList<>();

    @BeforeEach void fixture() {
        // This test owns the disposable DataJpaTest database. Quarantine is JDBC-backed, not an entity.
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS observation_identity_quarantine (
                  identity_key CHAR(64) PRIMARY KEY, system_key VARCHAR(64) NOT NULL,
                  producer VARCHAR(64) NOT NULL, signal VARCHAR(16) NOT NULL, source_schema VARCHAR(64),
                  producer_flavor VARCHAR(64), service_language VARCHAR(32), reason_code VARCHAR(64) NOT NULL,
                  payload_digest CHAR(64) NOT NULL, payload_json CLOB NOT NULL,
                  masking_policy_version VARCHAR(64) NOT NULL, received_at TIMESTAMP NOT NULL)
                """);
        jdbc.update("DELETE FROM observation_identity_quarantine");
        facts.deleteAllInBatch();
        claimAttempts.clear();
        Set<String> claimed = new HashSet<>();
        MetricCompatibilityGuard guard = (fingerprint, instant) -> {
            claimAttempts.add(fingerprint); return claimed.add(fingerprint);
        };
        SystemDirectory directory = new SystemDirectory() {
            public List<RegisteredSystem> systems() {
                return List.of(new RegisteredSystem(SYSTEM, "openjiuwen-v1", Set.of(SERVICE), null, "ACTIVE"));
            }
            public Optional<String> systemKeyForProducer(String producer) { return Optional.empty(); }
        };
        var catalog = new BackendMetricCatalog();
        var profiles = new SemanticMappingRepository(catalog);
        ledger = MetricRejectionLedger.memoryOnly();
        var masking = new IngestMaskingPolicy();
        var sql = new SqlMetricQueryAdapter(facts, mapper, Clock.fixed(END, ZoneOffset.UTC), Duration.ofMinutes(10));
        legacy = mock(MetricsAggRepository.class); redis = mock(RedisMetricsService.class);
        parser = new OtlpParserService(redis, legacy, mock(SpanRepository.class), mock(LogRepository.class),
                mapper, sql, catalog, guard, true, new SystemResolver(directory), directory, profiles, ledger, masking, false);
        var normalizer = new OpenJiuwenEnvelopeNormalizer(mapper, directory, new OpenJiuwenCompatibilityRegistry(profiles),
                new ObservationIdentityQuarantine(jdbc, mapper, masking, profiles, 1048576), ledger);
        normalized = new NormalizedOtlpIngest(normalizer, mapper, parser, ledger);
        decoder = new OtlpProtobufDecoder(mapper);
        protobuf = new OtlpProtobufIngest(decoder, normalized, ledger);
    }

    @Test void protectedMetricFieldsNeverReachFactsOrRejectionNames() throws Exception {
        String marker = "sk-" + java.util.UUID.randomUUID();
        var safe = point("safe-model").setAsInt(7).build();
        var response = protobuf.ingest("metrics", wire(
                counter(COUNTER, safe, point(marker).setAsInt(2).build(),
                        point("other").addAttributes(text(marker, "value")).setAsInt(3).build()),
                counter(marker, safe), counter(COUNTER, safe).toBuilder().setUnit(marker).build()));
        assertThat(rejected(response)).isEqualTo(4);
        assertThat(facts.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getValue()).isEqualTo(7d);
            assertThat(row.getTagsJson()).contains("safe-model").doesNotContain(marker);
        });
        assertThat(ledger.pendingCount(SYSTEM, "(restricted)", "RESTRICTED_METRIC_FIELD")).isEqualTo(1);
        assertThat(ledger.pendingCount(SYSTEM, COUNTER, "RESTRICTED_METRIC_FIELD")).isEqualTo(3);
        verify(legacy, times(1)).save(any());
    }

    @Test void runtimeRejectedPointMustReachActualProtobufPartialSuccess() throws Exception {
        byte[] input = wire(counter(COUNTER, point("healthy").setAsDouble(0.5).build()),
                Metric.newBuilder().setName(COUNTER).setUnit("{token}")
                        .setGauge(Gauge.newBuilder().addDataPoints(point("wrong-instrument").setAsInt(3))).build());
        var response = protobuf.ingest("metrics", input);
        assertThat(facts.findAll()).singleElement().satisfies(fact -> assertThat(fact.getValue()).isEqualTo(0.5));
        verify(legacy, times(1)).save(any());
        assertThat(rejected(response)).isEqualTo(1);
    }

    @Test void nonTextLogIdentityMustReachActualProtobufPartialSuccessAndQuarantine() throws Exception {
        var record = io.opentelemetry.proto.logs.v1.LogRecord.newBuilder()
                .setTimeUnixNano(nanos(END))
                .addAttributes(KeyValue.newBuilder().setKey("session.id")
                        .setValue(AnyValue.newBuilder().setIntValue(42)).build())
                .build();
        var request = io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest.newBuilder()
                .addResourceLogs(io.opentelemetry.proto.logs.v1.ResourceLogs.newBuilder()
                        .setResource(Resource.newBuilder().addAttributes(text("service.name", SERVICE)))
                        .addScopeLogs(io.opentelemetry.proto.logs.v1.ScopeLogs.newBuilder()
                                .setScope(InstrumentationScope.newBuilder().setName("raw-protocol-fixture"))
                                .addLogRecords(record)))
                .build();

        var response = protobuf.ingest("logs", request.toByteArray());
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var ack = io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceResponse.parseFrom(response.getBody());
        assertThat(ack.hasPartialSuccess()).isTrue();
        assertThat(ack.getPartialSuccess().getRejectedLogRecords()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM observation_identity_quarantine "
                + "WHERE reason_code='INVALID_SESSION_ALIAS'", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM logs", Long.class)).isZero();
    }

    @Test void identityAndNumericRejectionsMustAddWhileFractionAndExplicitZeroPersist() throws Exception {
        var badIdentity = point("bad-identity").setAsInt(1)
                .addAttributes(KeyValue.newBuilder().setKey("session.id")
                        .setValue(AnyValue.newBuilder().setIntValue(42))).build();
        byte[] input = wire(counter(COUNTER, point("fraction").setAsDouble(0.5).build(),
                point("missing-number").build(), badIdentity, point("zero").setAsDouble(0).build()));
        var response = protobuf.ingest("metrics", input);
        var rows = facts.findAll();
        long rejected = rejected(response);
        org.assertj.core.api.SoftAssertions.assertSoftly(soft -> {
            soft.assertThat(rows).hasSize(2);
            soft.assertThat(rows).extracting(fact -> fact.getValue()).containsExactlyInAnyOrder(0.5, 0.0);
            soft.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM observation_identity_quarantine", Long.class)).isEqualTo(1);
            soft.assertThat(rejected).isEqualTo(2);
        });
        verify(legacy, times(2)).save(any());
    }

    @Test void normalizedJsonAddsAcceptedWithoutChangingLegacyTraversedCount() throws Exception {
        byte[] input = wire(counter(COUNTER, point("healthy").setAsDouble(0.5).build()),
                Metric.newBuilder().setName(COUNTER).setUnit("{token}")
                        .setGauge(Gauge.newBuilder().addDataPoints(point("wrong-instrument").setAsInt(3))).build());
        var raw = decoder.decode("metrics", input);
        assertThat(parser.parseMetrics(mapper.treeToValue(raw, OtlpMetricPayload.class))).isEqualTo(2);
        var outcome = normalized.ingest("metrics", raw);
        assertThat(outcome.get("parsed")).isEqualTo(2);
        assertThat(outcome.get("accepted")).isEqualTo(1);
        assertThat(facts.count()).isEqualTo(1);
    }

    @Test void duplicateExportIsAcceptedAndDoesNotDuplicateSqlOrLegacyProjection() throws Exception {
        byte[] input = wire(counter(COUNTER, point("fraction").setAsDouble(0.5).build(),
                point("zero").setAsDouble(0).build()));
        assertThat(rejected(protobuf.ingest("metrics", input))).isZero();
        assertThat(rejected(protobuf.ingest("metrics", input))).isZero();
        assertThat(facts.findAll()).extracting(fact -> fact.getValue()).containsExactlyInAnyOrder(0.5, 0.0);
        verify(legacy, times(2)).save(any());
        assertThat(claimAttempts).hasSize(2);
    }

    @Test void emptyHistogramHeartbeatIsAcceptedButCreatesNoFreshFact() throws Exception {
        var heartbeat = HistogramDataPoint.newBuilder().setStartTimeUnixNano(nanos(END.minusSeconds(60)))
                .setTimeUnixNano(nanos(END)).setCount(0).setSum(0).addExplicitBounds(100).addBucketCounts(0).addBucketCounts(0);
        byte[] input = wire(Metric.newBuilder().setName("gen_ai.client.operation.duration").setUnit("ms")
                .setHistogram(Histogram.newBuilder().setAggregationTemporality(AggregationTemporality.AGGREGATION_TEMPORALITY_DELTA)
                        .addDataPoints(heartbeat)).build());
        assertThat(rejected(protobuf.ingest("metrics", input))).isZero();
        assertThat(facts.count()).isZero();
        verifyNoInteractions(legacy, redis);
    }

    @Test void unmappedLegacyConsumedPolicyRemainsAcceptedWithoutInventingFact() throws Exception {
        byte[] input = wire(counter("fixture.unmapped.metric", point("unmapped").setAsInt(2).build()));
        assertThat(rejected(protobuf.ingest("metrics", input))).isZero();
        assertThat(facts.count()).isZero();
        verify(legacy).save(any());
    }

    @Test void actualSqlWriteFailureRemainsRetryable500WithoutLegacyOrClaim() throws Exception {
        jdbc.execute("ALTER TABLE metric_fact ADD CONSTRAINT raw_protocol_write_failure CHECK (metric_value <> 7)");
        try {
            byte[] input = wire(counter(COUNTER, point("storage-failure").setAsInt(7).build()));
            var response = protobuf.ingest("metrics", input);
            assertThat(response.getStatusCode().value()).isEqualTo(500);
            assertThat(Status.parseFrom(response.getBody()).getMessage()).isEqualTo("OTLP_INGEST_FAILED");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
            verifyNoInteractions(legacy, redis);
            assertThat(claimAttempts).isEmpty();
        } finally {
            jdbc.execute("ALTER TABLE metric_fact DROP CONSTRAINT raw_protocol_write_failure");
        }
    }

    @ParameterizedTest @ValueSource(strings = {"/v1/metrics", "/api/v1/metrics"})
    void bothJsonAliasesRejectTinyFractionFromOriginalBytesWithoutRoundingItToInteger(String route) throws Exception {
        boolean globalBefore = mapper.isEnabled(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        var tree = decoder.decode("metrics", wire(counter(COUNTER,
                point("healthy").setAsDouble(0.5).build(), point("tiny-fraction").setAsInt(1).build())));
        ((ObjectNode) tree.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/1"))
                .put("asInt", "__numeric_lexeme__");
        byte[] original = mapper.writeValueAsString(tree).replace("\"__numeric_lexeme__\"", "1.0000000000000001")
                .getBytes(StandardCharsets.UTF_8);
        MockMvc mvc = jsonMvc();
        for (int replay = 0; replay < 2; replay++) {
            mvc.perform(post(route).contentType("application/json").content(original)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.parsed").value(2)).andExpect(jsonPath("$.data.accepted").value(1));
            assertThat(facts.findAll()).singleElement().satisfies(fact -> assertThat(fact.getValue()).isEqualTo(0.5));
        }
        verify(legacy, times(1)).save(any());
        assertThat(mapper.isEnabled(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)).isEqualTo(globalBefore);
    }

    @ParameterizedTest
    @CsvSource({"/v1/metrics,1.0,1.0", "/api/v1/metrics,1.0,1.0",
            "/v1/metrics,1e2,100.0", "/api/v1/metrics,1e2,100.0",
            "/v1/metrics,null-int,0.25", "/api/v1/metrics,null-int,0.25"})
    void bothJsonAliasesPreserveIntegralFractionExponentAndNullAsUnset(String route, String lexeme, double expected) throws Exception {
        boolean globalBefore = mapper.isEnabled(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        var tree = decoder.decode("metrics", wire(counter(COUNTER,
                point("healthy").setAsDouble(0.5).build(), point("valid-number").setAsInt(1).build())));
        var point = (ObjectNode) tree.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/1");
        if ("null-int".equals(lexeme)) point.putNull("asInt").put("asDouble", expected);
        else point.put("asInt", "__numeric_lexeme__").putNull("asDouble");
        byte[] original = mapper.writeValueAsString(tree).replace("\"__numeric_lexeme__\"", lexeme)
                .getBytes(StandardCharsets.UTF_8);
        MockMvc mvc = jsonMvc();
        for (int replay = 0; replay < 2; replay++) {
            mvc.perform(post(route).contentType("application/json").content(original)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.parsed").value(2)).andExpect(jsonPath("$.data.accepted").value(2));
            assertThat(facts.findAll()).extracting(fact -> fact.getValue()).containsExactlyInAnyOrder(0.5, expected);
        }
        verify(legacy, times(2)).save(any());
        assertThat(mapper.isEnabled(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)).isEqualTo(globalBefore);
    }

    private MockMvc jsonMvc() {
        return MockMvcBuilders.standaloneSetup(new OtlpV1Receiver(normalized, protobuf),
                new OTLPReceiverController(normalized, protobuf)).build();
    }

    @ParameterizedTest
    @CsvSource({"/v1/metrics,asDouble,quoted","/v1/metrics,asDouble,integer","/v1/metrics,asDouble,floating","/v1/metrics,asInt,quoted","/v1/metrics,asInt,integer","/v1/metrics,asInt,floating","/api/v1/metrics,asDouble,quoted","/api/v1/metrics,asDouble,integer","/api/v1/metrics,asDouble,floating","/api/v1/metrics,asInt,quoted","/api/v1/metrics,asInt,integer","/api/v1/metrics,asInt,floating"})
    void signedZeroKeepsHistoricalLegacyClaimAcrossJsonAliases(String route,String field,String kind) throws Exception {
        var raw=decoder.decode("metrics",wire(counter(COUNTER,point("healthy").setAsDouble(.5).build(),
                point("signed-zero").setAsDouble(-0.0).build())));
        var zero=(ObjectNode)raw.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/1");
        zero.remove("asDouble"); zero.put(field,"__lexeme__");
        String spelling=kind.equals("quoted") ? "\"-0\"" : kind.equals("integer") ? "-0" : "-0.0";
        byte[] body=mapper.writeValueAsString(raw).replace("\"__lexeme__\"",spelling).getBytes(StandardCharsets.UTF_8);
        // Simulate the historical MVC reader before replay through the new raw-bytes route.
        parser.parseMetrics(mapper.treeToValue(mapper.readTree(body),OtlpMetricPayload.class));
        jsonMvc().perform(post(route).contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accepted").value(2));
        verify(legacy,times(2)).save(any());
        assertThat(claimAttempts.get(0)).isEqualTo(claimAttempts.get(1));
    }

    @ParameterizedTest
    @CsvSource({"/v1/metrics,asDouble","/api/v1/metrics,asDouble","/v1/metrics,asInt","/api/v1/metrics,asInt"})
    void extremeNumericExponentRejectsOnlyItsPoint(String route,String field) throws Exception {
        var raw=decoder.decode("metrics",wire(counter(COUNTER,point("healthy").setAsDouble(.5).build(),
                point("extreme").setAsInt(1).build())));
        var bad=(ObjectNode)raw.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/1");
        bad.remove("asInt");bad.put(field,"__lexeme__");
        byte[] body=mapper.writeValueAsString(raw).replace("\"__lexeme__\"","1e9999999999").getBytes(StandardCharsets.UTF_8);
        jsonMvc().perform(post(route).contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accepted").value(1));
        assertThat(facts.findAll()).singleElement().satisfies(f -> assertThat(f.getValue()).isEqualTo(.5));
        verify(legacy).save(any());
    }

    @ParameterizedTest
    @CsvSource({"/v1/metrics,asDouble,quoted","/v1/metrics,asDouble,integer","/v1/metrics,asDouble,floating","/v1/metrics,asInt,quoted","/v1/metrics,asInt,integer","/v1/metrics,asInt,floating","/api/v1/metrics,asDouble,quoted","/api/v1/metrics,asDouble,integer","/api/v1/metrics,asDouble,floating","/api/v1/metrics,asInt,quoted","/api/v1/metrics,asInt,integer","/api/v1/metrics,asInt,floating"})
    void zeroEncodingKeepsAuthoritativeFactIdentityAcrossJsonAliases(String route,String field,String kind) throws Exception {
        boolean negative=!kind.equals("integer");
        var baseline=decoder.decode("metrics",wire(counter(COUNTER,point("healthy").setAsDouble(.5).build(),
                point("signed-zero").setAsDouble(negative ? -0.0d : 0.0d).build())));
        parser.parseMetrics(mapper.treeToValue(baseline,OtlpMetricPayload.class));
        var point=(ObjectNode)baseline.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/1");
        point.remove("asDouble");point.put(field,"__lexeme__");
        String spelling=kind.equals("quoted") ? "\"-0\"" : kind.equals("integer") ? "-0" : "-0.0";
        byte[] original=mapper.writeValueAsString(baseline).replace("\"__lexeme__\"",spelling).getBytes(StandardCharsets.UTF_8);
        jsonMvc().perform(post(route).contentType("application/json").content(original)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accepted").value(2));
        assertThat(facts.count()).isEqualTo(2); // .5 and the same signed-zero fact, never a new fingerprint.
    }

    @Test void correctedNumericPointIsNotSuppressedByRejectedBatchFingerprint() throws Exception {
        var raw=decoder.decode("metrics",wire(counter(COUNTER,point("healthy").setAsDouble(.5).build(),
                point("corrected").setAsInt(1).build())));
        var bad=(com.fasterxml.jackson.databind.node.ObjectNode)raw.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/1");
        bad.put("asInt","__numeric_lexeme__");
        byte[] first=mapper.writeValueAsString(raw).replace("\"__numeric_lexeme__\"","1.0000000000000001")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] corrected=mapper.writeValueAsString(raw).replace("\"__numeric_lexeme__\"","1.0")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(normalized.ingestMetricsJson(first).get("accepted")).isEqualTo(1);
        assertThat(normalized.ingestMetricsJson(first).get("accepted")).isEqualTo(1);
        assertThat(normalized.ingestMetricsJson(corrected).get("accepted")).isEqualTo(2);
        assertThat(normalized.ingestMetricsJson(corrected).get("accepted")).isEqualTo(2);
        assertThat(facts.findAll()).extracting(f -> f.getValue()).containsExactlyInAnyOrder(.5,1d);
        verify(legacy,times(3)).save(any()); // bad batch's healthy point, then both corrected-batch points.
        assertThat(claimAttempts.get(0)).isNotEqualTo(claimAttempts.get(2));
    }

    private static long rejected(ResponseEntity<byte[]> response) throws Exception {
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return ExportMetricsServiceResponse.parseFrom(response.getBody()).getPartialSuccess().getRejectedDataPoints();
    }
    private static Metric counter(String name, NumberDataPoint... points) {
        return Metric.newBuilder().setName(name).setUnit("{token}").setSum(Sum.newBuilder()
                .setIsMonotonic(true).setAggregationTemporality(AggregationTemporality.AGGREGATION_TEMPORALITY_CUMULATIVE)
                .addAllDataPoints(List.of(points))).build();
    }
    private static NumberDataPoint.Builder point(String model) {
        return NumberDataPoint.newBuilder().setStartTimeUnixNano(nanos(END.minusSeconds(60))).setTimeUnixNano(nanos(END))
                .addAttributes(text("gen_ai.token.type", "input")).addAttributes(text("gen_ai.request.model", model));
    }
    private static KeyValue text(String key, String value) {
        return KeyValue.newBuilder().setKey(key).setValue(AnyValue.newBuilder().setStringValue(value)).build();
    }
    private static byte[] wire(Metric... metrics) {
        return ExportMetricsServiceRequest.newBuilder().addResourceMetrics(ResourceMetrics.newBuilder()
                .setResource(Resource.newBuilder().addAttributes(text("service.name", SERVICE)))
                .addScopeMetrics(ScopeMetrics.newBuilder().setScope(InstrumentationScope.newBuilder().setName("raw-protocol-fixture"))
                        .addAllMetrics(List.of(metrics)))).build().toByteArray();
    }
    private static long nanos(Instant instant) { return instant.getEpochSecond() * 1_000_000_000L + instant.getNano(); }
}
