package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.repository.*;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** R19: real JSON -> parser -> SQL + persistent, value-free rejection ledger. */
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class OtlpSourceIdentityRejectionTest {
    @Autowired MetricFactRepository facts;
    @Autowired ObsMetricRejectionRepository rejectionRows;
    final ObjectMapper mapper = new ObjectMapper();
    final Instant now = Instant.parse("2026-10-08T08:00:00Z");
    RedisMetricsService redis;
    MetricsAggRepository legacy;
    MetricRejectionLedger ledger;
    OtlpParserService parser;

    @BeforeEach void setup() {
        redis = mock(RedisMetricsService.class);
        legacy = mock(MetricsAggRepository.class);
        var guard = mock(MetricCompatibilityGuard.class);
        when(guard.claim(any(), any())).thenReturn(true);
        ledger = new MetricRejectionLedger(rejectionRows, 64);
        var catalog = new BackendMetricCatalog();
        parser = new OtlpParserService(redis, legacy, mock(SpanRepository.class), mock(LogRepository.class),
                mapper, new SqlMetricQueryAdapter(facts, mapper, Clock.fixed(now, ZoneOffset.UTC), Duration.ofMinutes(10)),
                catalog, guard, true, com.observability.support.RegisteredOtlpFixture.resolver("fixture","other-service"), null,
                new SemanticMappingRepository(catalog), ledger,
                new IngestMaskingPolicy(), false);
    }

    @ParameterizedTest @ValueSource(strings = {"arrayValue", "kvlistValue", "bytesValue", "futureValue"})
    void unknownOrCompositePointValueIsNotSilentlyHashedAsEmpty(String field) throws Exception {
        var json = counter();
        addUnsupported(point(json).withArray("attributes"), field);
        ingest(json);
        assertRejected(1);
    }

    @ParameterizedTest @ValueSource(strings = {"arrayValue", "kvlistValue", "bytesValue"})
    void resourceCompositeValueDoesNotCollapseDistinctResources(String field) throws Exception {
        var json = counter();
        addUnsupported(resource(json).withArray("attributes"), field);
        ingest(json);
        assertRejected(1);
    }

    @Test void populatedScopeAttributesAreRejectedEvenWhenScalar() throws Exception {
        var json = counter();
        scope(json).withArray("attributes").add(mapper.readTree("""
                {"key":"library.instance","value":{"stringValue":"private-instance"}}
                """));
        ingest(json);
        assertRejected(1);
    }

    @ParameterizedTest @ValueSource(strings = {"resource", "scope"})
    void droppedSourceAttributesCannotClaimExactIdentity(String location) throws Exception {
        var json = counter();
        (location.equals("resource") ? resource(json) : scope(json)).put("droppedAttributesCount", 1);
        ingest(json);
        assertRejected(1);
    }

    @Test void duplicateAttributeKeysCannotChooseLastValue() throws Exception {
        var json = counter();
        point(json).withArray("attributes").add(mapper.readTree("""
                {"key":"model","value":{"stringValue":"another-model"}}
                """));
        ingest(json);
        assertRejected(1);
    }

    @Test void multipleScalarOneofMembersAreRejected() throws Exception {
        var json = counter();
        ((ObjectNode) point(json).withArray("attributes").get(0).get("value")).put("intValue", 0);
        ingest(json);
        assertRejected(1);
    }

    @Test void badPointDoesNotDiscardValidSiblingOrWriteLegacyForBadPoint() throws Exception {
        var json = counter();
        var bad = point(json).deepCopy();
        addUnsupported(bad.withArray("attributes"), "arrayValue");
        ((ArrayNode) json.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints")).add(bad);
        ingest(json);
        assertThat(facts.count()).isEqualTo(1);
        assertThat(facts.findAll().get(0).getValue()).isEqualTo(2.0);
        assertThat(ledger.pendingCount("mbank-demo", "gen_ai.client.token.usage", "UNSUPPORTED_SOURCE_IDENTITY"))
                .isEqualTo(1);
        verify(legacy, times(1)).save(any());
        verifyNoInteractions(redis);
    }

    @Test void rawRagHistogramCannotBypassSourceIdentityGuard() throws Exception {
        var json = counter();
        var metric = (ObjectNode) json.at("/resourceMetrics/0/scopeMetrics/0/metrics/0");
        metric.remove("sum");
        metric.put("name", RagHitRateProjection.RAW_CANONICAL_NAME);
        metric.put("unit", "1");
        var histogram = metric.putObject("histogram");
        histogram.put("aggregationTemporality", 1);
        var dp = histogram.putArray("dataPoints").addObject();
        dp.put("count", "1").put("sum", 1).put("timeUnixNano", "1791446370000000000");
        dp.putArray("bucketCounts").add(1);
        dp.putArray("explicitBounds");
        addUnsupported(dp.putArray("attributes"), "bytesValue");
        ingest(json);
        assertRejected(1, RagHitRateProjection.RAW_CANONICAL_NAME);
    }

    @Test void emptyScopeAndMeaningfulScalarZeroFalseEmptyRemainSupported() throws Exception {
        var json = counter();
        scope(json).putArray("attributes");
        scope(json).put("droppedAttributesCount", 0);
        resource(json).put("droppedAttributesCount", 0);
        var attrs = point(json).withArray("attributes");
        attrs.add(mapper.readTree("""
                {"key":"zero","value":{"intValue":"0"}}
                """));
        attrs.add(mapper.readTree("""
                {"key":"false","value":{"boolValue":false}}
                """));
        attrs.add(mapper.readTree("""
                {"key":"empty","value":{"stringValue":""}}
                """));
        attrs.add(mapper.readTree("""
                {"key":"none","value":{}}
                """));
        ingest(json);
        assertThat(facts.count()).isEqualTo(1);
        assertThat(ledger.pendingCount("mbank-demo", "gen_ai.client.token.usage", "UNSUPPORTED_SOURCE_IDENTITY"))
                .isZero();
        assertThat(facts.findAll().get(0).getSourceSeriesKey()).hasSize(64);
    }

    @Test void supportedSourceV1KeyRemainsStableForExistingScalarInput() throws Exception {
        ingest(counter());
        assertThat(facts.findAll()).singleElement().satisfies(row ->
                assertThat(row.getSourceSeriesKey()).isEqualTo(
                        "db8528f05bff43d4f3339d442209370d8fb8a3fb07c1329e32df1f1783848442"));
    }

    @ParameterizedTest @ValueSource(strings = {"gauge", "histogram"})
    void remainingInstrumentBranchesRejectBeforeCatalogOrLegacyWrites(String instrument) throws Exception {
        var json = counter();
        var bad = point(json).deepCopy();
        addUnsupported(bad.withArray("attributes"), "kvlistValue");
        var metric = (ObjectNode) json.at("/resourceMetrics/0/scopeMetrics/0/metrics/0");
        metric.remove("sum");
        if (instrument.equals("histogram")) {
            metric.put("name", "gen_ai.client.operation.duration").put("unit", "s");
            bad.put("count", "1").put("sum", .5);
            bad.putArray("bucketCounts").add(1);
            bad.putArray("explicitBounds");
        }
        metric.putObject(instrument).putArray("dataPoints").add(bad);
        ingest(json);
        assertRejected(1, metric.get("name").asText());
    }

    @Test void unsupportedServiceNameCannotAbortTheWholeBatchBeforeRejection() throws Exception {
        var json = counter();
        var value = (ObjectNode) resource(json).withArray("attributes").get(0).get("value");
        value.remove("stringValue");
        value.putObject("arrayValue").putArray("values");
        ingest(json);
        assertThat(facts.count()).isZero();
        verifyNoInteractions(redis, legacy);
        ledger.flush();
        assertThat(rejectionRows.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getReason()).isEqualTo("UNREGISTERED_SYSTEM");
            assertThat(row.getCountValue()).isEqualTo(1);
        });
    }

    @Test void duplicateResourceKeysCannotChooseLastInstance() throws Exception {
        var json = counter();
        resource(json).withArray("attributes").add(mapper.readTree("""
                {"key":"service.name","value":{"stringValue":"other-service"}}
                """));
        ingest(json);
        assertRejected(1);
    }

    private void assertRejected(int count) { assertRejected(count, "gen_ai.client.token.usage"); }
    private void assertRejected(int count, String metric) {
        assertThat(facts.count()).isZero();
        verifyNoInteractions(redis, legacy);
        ledger.flush();
        assertThat(rejectionRows.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getReason()).isEqualTo("UNSUPPORTED_SOURCE_IDENTITY");
            assertThat(row.getCountValue()).isEqualTo(count);
            assertThat(row.getDetail()).isEqualTo("reason=UNSUPPORTED_SOURCE_IDENTITY");
            assertThat(row.getSourceMetricName()).isEqualTo(metric);
            assertThat(row.getSampleHash()).hasSize(64);
        });
    }
    private void ingest(ObjectNode json) throws Exception {
        parser.parseMetrics(mapper.readValue(mapper.writeValueAsBytes(json), OtlpMetricPayload.class));
    }
    private void addUnsupported(ArrayNode attrs, String field) {
        var value = attrs.addObject().put("key", "private-raw-identity").putObject("value");
        // Presence matters, including empty complex values. Nothing is persisted in the rejection detail.
        if (field.equals("bytesValue")) value.put(field, "");
        else value.putObject(field);
    }
    private ObjectNode resource(ObjectNode json) { return (ObjectNode) json.at("/resourceMetrics/0/resource"); }
    private ObjectNode scope(ObjectNode json) { return (ObjectNode) json.at("/resourceMetrics/0/scopeMetrics/0/scope"); }
    private ObjectNode point(ObjectNode json) {
        return (ObjectNode) json.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0");
    }
    private ObjectNode counter() throws Exception {
        return (ObjectNode) mapper.readTree("""
                {"resourceMetrics":[{"resource":{"attributes":[
                  {"key":"service.name","value":{"stringValue":"fixture"}}]},
                  "scopeMetrics":[{"scope":{"name":"fixture-scope","version":"1"},"metrics":[{
                  "name":"gen_ai.client.token.usage","unit":"{token}","sum":{
                  "aggregationTemporality":2,"dataPoints":[{"asInt":"2",
                  "startTimeUnixNano":"1791446200000000000","timeUnixNano":"1791446370000000000",
                  "attributes":[{"key":"model","value":{"stringValue":"model"}},
                  {"key":"gen_ai.token.type","value":{"stringValue":"input"}}]}]}}]}]}]}
                """);
    }
}
