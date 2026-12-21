package com.observability.openjiuwen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.service.DataCleanupService;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

/** Real normalizer, actual catalog, governed JSON and disposable SQL, no parser/repository doubles. */
class OpenJiuwenEnvelopeNormalizerTest {
    static final ObjectMapper MAPPER = new ObjectMapper();
    static JdbcTemplate jdbc;
    static final SemanticMappingRepository profiles = new SemanticMappingRepository(new BackendMetricCatalog());
    OpenJiuwenEnvelopeNormalizer normalizer;

    @BeforeAll static void schema() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:normalizer-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("db/seed-demo-systems.sql")).execute(source);
    }
    @AfterAll static void close() { jdbc.execute("SHUTDOWN"); }
    @BeforeEach void fixture() {
        jdbc.update("DELETE FROM observation_identity_quarantine");
        normalizer = build(1048576);
    }
    OpenJiuwenEnvelopeNormalizer build(int limit) {
        SystemDirectory directory = new SystemDirectory() {
            public List<RegisteredSystem> systems() { return List.of(
                    new RegisteredSystem("a", "openjiuwen-v1", Set.of("svc-a"), null, "ACTIVE", "CODE-A"),
                    new RegisteredSystem("b", "openjiuwen-v1", Set.of("svc-b"), null, "ACTIVE", "CODE-B"),
                    new RegisteredSystem("other", "langchain-v1", Set.of("langchain"), null, "ACTIVE")); }
            public Optional<String> systemKeyForProducer(String producer) {
                return "producer-a".equals(producer) ? Optional.of("a") : Optional.empty();
            }
        };
        return new OpenJiuwenEnvelopeNormalizer(MAPPER, directory, new OpenJiuwenCompatibilityRegistry(profiles),
                new ObservationIdentityQuarantine(jdbc, MAPPER, new IngestMaskingPolicy(), profiles, limit), MetricRejectionLedger.memoryOnly());
    }
    @Test void equalTrimmedAliasesAndEmptyValuesPreserveCanonicalAndSourcesWithoutChangingCaller() {
        ObjectNode input = log("svc-a");
        attr(attrs(input), "session.id", "  same  ");
        attr(attrs(input), "openjiuwen.session.id", "same");
        attr(attrs(input), "session.id", " ");
        String original = input.toString();
        var result = normalizer.normalize("logs", input);
        assertThat(result.quarantined()).isZero();
        assertThat(value(result.payload(), "session.id")).isEqualTo("same");
        assertThat(value(result.payload(), "obs.identity.session_sources"))
                .contains("item:session.id", "item:openjiuwen.session.id");
        assertThat(input.toString()).isEqualTo(original);
    }
    @Test void nonTextAliasRetainsOriginalAnyValueInQuarantine() throws Exception {
        ObjectNode input = log("svc-a");
        attrs(input).addObject().put("key", "session.id").putObject("value").put("intValue", "42");
        assertThat(normalizer.normalize("logs", input).quarantined()).isEqualTo(1);
        assertThat(reason()).isEqualTo("INVALID_SESSION_ALIAS");
        assertThat(raw().at("/item/attributes/0/value/intValue").asText()).isEqualTo("42");
    }
    @Test void duplicateSameKeyCannotSilentlyChooseLastValue() {
        ObjectNode input = log("svc-a"); attr(attrs(input), "session.id", "a"); attr(attrs(input), "session.id", "b");
        assertThat(normalizer.normalize("logs", input).quarantined()).isEqualTo(1);
        assertThat(reason()).isEqualTo("CONFLICTING_SESSION_ALIAS");
    }
    @Test void resourceAndItemAliasConflictIsRejected() {
        ObjectNode input = log("svc-a");
        attr((ArrayNode) input.at("/resourceLogs/0/resource/attributes"), "session.id", "a");
        attr(attrs(input), "openjiuwen.session.id", "b");
        assertThat(normalizer.normalize("logs", input).quarantined()).isEqualTo(1);
    }
    @Test void contradictoryMetadataCannotBeOverwritten() {
        ObjectNode input = log("svc-a");
        attr(attrs(input), "producer_flavor", "oj-java-develop");
        attr((ArrayNode) input.at("/resourceLogs/0/resource/attributes"), "producer_flavor", "oj-python-highcode");
        assertThat(normalizer.normalize("logs", input).quarantined()).isEqualTo(1);
        assertThat(reason()).isEqualTo("CONFLICTING_IDENTITY_DECLARATION");
    }
    @Test void unknownSchemaIsNeverTreatedAsNearestProfile() {
        ObjectNode input = log("svc-a"); attr(attrs(input), "source_schema", "otlp-json-v999");
        assertThat(normalizer.normalize("logs", input).quarantined()).isEqualTo(1);
        assertThat(reason()).isEqualTo("UNSUPPORTED_SOURCE_SCHEMA");
    }
    @Test void javaHttpAliasRequiresJavaCombinationNotJustSelfReportedSchema() {
        ObjectNode input = log("svc-a"); attr(attrs(input), "source_schema", "java-http-v1");
        attr(attrs(input), "conversation_id", "biz");
        assertThat(normalizer.normalize("logs", input).quarantined()).isEqualTo(1);
        assertThat(reason()).isEqualTo("UNSUPPORTED_PRODUCER_COMBINATION");
    }
    @Test void registeredJavaHttpCombinationUsesConversationAndIgnoresOldCompatibilityAlias() {
        ObjectNode input = log("svc-a"); declareJava(input, "java-http-v1");
        attr(attrs(input), "conversation_id", "biz"); attr(attrs(input), "openjiuwen.session_id", "old-not-authority");
        var result = normalizer.normalize("logs", input);
        assertThat(result.quarantined()).isZero();
        assertThat(value(result.payload(), "session.id")).isEqualTo("biz");
        assertThat(value(result.payload(), "obs.identity.service_language")).isEqualTo("java");
    }
    @Test void rawRetryAndJsonFieldReorderingAreIdempotentButSystemsDoNotCollapse() {
        ObjectNode input = log("svc-a"); conflict(input);
        normalizer.normalize("logs", input);
        ObjectNode reordered = input.deepCopy();
        ObjectNode record = (ObjectNode) reordered.at("/resourceLogs/0/scopeLogs/0/logRecords/0");
        JsonNode body = record.remove("body"); record.set("body", body);
        assertThat(reordered.toString()).isNotEqualTo(input.toString());
        normalizer.normalize("logs", reordered);
        assertThat(count()).isEqualTo(1);
        ObjectNode other = log("svc-b"); conflict(other); normalizer.normalize("logs", other);
        assertThat(count()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT system_key FROM observation_identity_quarantine ORDER BY system_key", String.class))
                .containsExactly("a", "b");
    }
    @Test void unregisteredSelfReportedProducerNeverBecomesTrustedEvidenceOwner() {
        ObjectNode input = log("svc-a"); conflict(input); attr(attrs(input), "producer", "pretend-owner");
        normalizer.normalize("logs", input);
        assertThat(jdbc.queryForObject("SELECT producer FROM observation_identity_quarantine", String.class)).isEmpty();
    }
    @Test void foreignRegisteredProducerAndResourceCannotBeSilentlyCombined() {
        ObjectNode input = log("svc-b"); attr(attrs(input), "producer", "producer-a");
        assertThat(normalizer.normalize("logs", input).quarantined()).isEqualTo(1);
        assertThat(reason()).isEqualTo("CONFLICTING_IDENTITY");
    }
    @Test void secretsAndGovernedDropAttributesDoNotLeakInFullEvidence() throws Exception {
        ObjectNode input = log("svc-a"); conflict(input);
        attr(attrs(input), "Authorization", "fixture-bearer-material");
        attr(attrs(input), "openjiuwen.stream.text", "policy-must-not-persist");
        attr(attrs(input), "openjiuwen.future.private", "unclassified-must-not-persist");
        ((ObjectNode) input.at("/resourceLogs/0/scopeLogs/0/logRecords/0"))
                .putObject("futureField").put("phone", "13800138000").put("api_key", "fixture-private-key")
                .put("openjiuwen.stream.text", "nested-policy-must-not-persist");
        normalizer.normalize("logs", input);
        String stored = raw().toString();
        assertThat(stored).doesNotContain("fixture-bearer-material", "fixture-private-key", "13800138000", "policy-must-not-persist",
                "unclassified-must-not-persist", "nested-policy-must-not-persist");
        assertThat(stored).contains("138****8000", "[REDACTED_SECRET]", "[REDACTED_POLICY]");
    }
    @Test void unavailableQuarantineStoreThrowsInsteadOfAckingAndLosingRecord() {
        ObjectNode input = log("svc-a"); conflict(input);
        jdbc.execute("ALTER TABLE observation_identity_quarantine RENAME TO identity_quarantine_offline");
        try { assertThatThrownBy(() -> normalizer.normalize("logs", input)).isInstanceOf(org.springframework.dao.DataAccessException.class); }
        finally { jdbc.execute("ALTER TABLE identity_quarantine_offline RENAME TO observation_identity_quarantine"); }
        assertThat(count()).isZero();
    }
    @Test void standardHeaderAndCompoundSecretKeysAreGovernedInUnknownRawFields() throws Exception {
        ObjectNode input = log("svc-a"); conflict(input);
        attr(attrs(input), "http.request.header.authorization", "fixture-compound-bearer");
        attr(attrs(input), "X-Api-Key", "fixture-compound-api-key");
        ((ObjectNode) input.at("/resourceLogs/0/scopeLogs/0/logRecords/0"))
                .putObject("futureField").put("client_secret", "fixture-compound-client-secret");
        normalizer.normalize("logs", input);
        assertThat(raw().toString()).doesNotContain("fixture-compound-bearer", "fixture-compound-api-key", "fixture-compound-client-secret");
    }
    @Test void oversizedEvidenceIsExplicitlyRejectedNotTruncated() {
        ObjectNode input = log("svc-a"); conflict(input);
        assertThatThrownBy(() -> build(16).normalize("logs", input)).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(413));
        assertThat(count()).isZero();
    }
    @Test void unsupportedDeclarationMetadataCannotBypassPayloadGovernance() {
        ObjectNode input = log("svc-a");
        attr(attrs(input), "source_schema", "sk-fixturesecret12345");
        attr(attrs(input), "producer_flavor", "13800138000");
        attr(attrs(input), "service_language", "fixture-untrusted-language");
        assertThat(normalizer.normalize("logs", input).quarantined()).isEqualTo(1);
        var columns = jdbc.queryForMap("SELECT source_schema,producer_flavor,service_language FROM observation_identity_quarantine");
        assertThat(columns.get("source_schema")).isEqualTo("UNSUPPORTED");
        assertThat(columns.get("producer_flavor")).isEqualTo("UNSUPPORTED");
        assertThat(columns.get("service_language")).isEqualTo("UNSUPPORTED");
    }
    @Test void otherFrameworkIsNotReinterpretedAndMetricSourceAttributesRemainUnchangedWhenUndeclared() {
        ObjectNode input = log("langchain");
        attr(attrs(input), "session.id", "biz"); attr(attrs(input), "langsmith.trace.session_id", "project");
        attr(attrs(input), "openjiuwen.session.id", "unrelated-baggage");
        attr(attrs(input), "openjiuwen.session_id", "historical-baggage");
        var result = normalizer.normalize("logs", input);
        assertThat(result.quarantined()).isZero(); assertThat(result.payload()).isEqualTo(input);
        ObjectNode metric = MAPPER.createObjectNode();
        ObjectNode resource = metric.putArray("resourceMetrics").addObject();
        attr(resource.putObject("resource").putArray("attributes"), "service.name", "svc-a");
        ObjectNode item = resource.putArray("scopeMetrics").addObject().putArray("metrics").addObject().put("name", "unchanged");
        ObjectNode point = item.putObject("gauge").putArray("dataPoints").addObject().put("asDouble", 1);
        attr(point.putArray("attributes"), "dimension", "raw");
        var metricResult = normalizer.normalize("metrics", metric);
        assertThat(metricResult.quarantined()).isZero(); assertThat(metricResult.payload()).isEqualTo(metric);
    }
    @Test void schemaReplayIsIdempotentAndDoesNotDeleteEvidence() {
        ObjectNode input = log("svc-a"); conflict(input); normalizer.normalize("logs", input);
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("db/seed-demo-systems.sql")).execute(jdbc.getDataSource());
        assertThat(count()).isEqualTo(1);
    }
    @Test void retentionZeroAndMaintenancePreserveButExplicitPositiveRetentionDeletesOnlyOldQuarantine() {
        ObjectNode input = log("svc-a"); conflict(input); normalizer.normalize("logs", input);
        jdbc.update("UPDATE observation_identity_quarantine SET received_at=?", Instant.parse("2020-01-01T00:00:00Z"));
        ObjectNode recent = log("svc-b"); conflict(recent); normalizer.normalize("logs", recent);
        var cleanup = new DataCleanupService(java.time.Clock.systemDefaultZone()); ReflectionTestUtils.setField(cleanup, "dataSource", jdbc.getDataSource());
        ReflectionTestUtils.setField(cleanup, "retentionDays", 0); cleanup.cleanupOnStartup(); assertThat(count()).isEqualTo(2);
        ReflectionTestUtils.setField(cleanup, "retentionDays", 7);
        ReflectionTestUtils.setField(cleanup, "identityMigrationMaintenance", true); cleanup.scheduledCleanup(); assertThat(count()).isEqualTo(2);
        ReflectionTestUtils.setField(cleanup, "identityMigrationMaintenance", false); cleanup.scheduledCleanup(); assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT system_key FROM observation_identity_quarantine", String.class)).isEqualTo("b");
    }

    private String value(JsonNode body, String key) {
        for (JsonNode attr : body.at("/resourceLogs/0/scopeLogs/0/logRecords/0/attributes")) {
            if (key.equals(attr.path("key").asText())) return attr.path("value").path("stringValue").asText();
        }
        return null;
    }
    private void declareJava(ObjectNode body, String schema) {
        attr(attrs(body), "producer_flavor", "oj-java-develop"); attr(attrs(body), "service_language", "java");
        attr(attrs(body), "source_schema", schema);
    }
    private void conflict(ObjectNode body) { attr(attrs(body), "session.id", "a"); attr(attrs(body), "openjiuwen.session.id", "b"); }
    private long count() { return jdbc.queryForObject("SELECT COUNT(*) FROM observation_identity_quarantine", Long.class); }
    private String reason() { return jdbc.queryForObject("SELECT reason_code FROM observation_identity_quarantine", String.class); }
    private JsonNode raw() throws Exception {
        return MAPPER.readTree(jdbc.queryForObject("SELECT payload_json FROM observation_identity_quarantine", String.class));
    }
    private ArrayNode attrs(ObjectNode body) { return (ArrayNode) body.at("/resourceLogs/0/scopeLogs/0/logRecords/0/attributes"); }
    private void attr(ArrayNode list, String key, String value) { list.addObject().put("key", key).putObject("value").put("stringValue", value); }
    private ObjectNode log(String service) {
        ObjectNode body = MAPPER.createObjectNode(); ObjectNode resource = body.putArray("resourceLogs").addObject();
        attr(resource.putObject("resource").putArray("attributes"), "service.name", service);
        ObjectNode scope = resource.putArray("scopeLogs").addObject();
        scope.putObject("scope").put("name", "actual-schema-probe");
        ObjectNode record = scope.putArray("logRecords").addObject().put("traceId", "same-trace").put("spanId", "same-span");
        record.putObject("body").put("stringValue", "fixture body"); record.putArray("attributes"); return body;
    }
}
