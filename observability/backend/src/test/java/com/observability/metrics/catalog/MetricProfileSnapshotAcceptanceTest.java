package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricCompatibilityGuard;
import com.observability.metrics.MetricIngestPort;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

/** Real classpath files -> startup snapshot -> production ingest -> durable SQL.
 * Mutations caught: hard-coded Jiuwen rule, runtime re-read, or failure to read new startup files. */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"observability.demo.seed-systems=true",
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
@ExtendWith(OutputCaptureExtension.class)
class MetricProfileSnapshotAcceptanceTest {
    private static final String DB = "jdbc:h2:mem:profile-snapshot-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String SOURCE = "jiuwenclaw.request.count";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB);
        registry.add("OBS_INGEST_TOKEN", () -> UUID.randomUUID().toString());
        registry.add("OBS_ACTUATOR_PASSWORD", () -> UUID.randomUUID().toString());
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "snapshot-bootstrap");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "A-" + UUID.randomUUID() + "!9");
        registry.add("server.address", () -> "127.0.0.1");
    }
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired BackendMetricCatalog catalog;
    @Autowired MetricIngestPort ingestPort;
    @Autowired MetricCompatibilityGuard compatibility;
    @Autowired MetricsAggRepository aggregates;
    @Autowired SpanRepository spans;
    @Autowired LogRepository logs;
    @Autowired SystemResolver resolver;
    @Autowired SystemDirectory directory;
    @Autowired MetricRejectionLedger ledger;
    @Autowired IngestMaskingPolicy masking;
    // External recent-list side effects only; metrics persist through the real ingestPort.
    @MockBean RedisMetricsService redis;
    @TempDir Path files;
    private Path profile;
    private String system, service;
    private Instant at;
    private final List<Map<String, Object>> evidence = new ArrayList<>();

    @BeforeEach void prepare() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:profile-snapshot-");
        }
        ledger.flush();
        jdbc.update("DELETE FROM metric_fact"); jdbc.update("DELETE FROM obs_metric_rejection");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        system = "snapshot-" + suffix; service = system + "-agent";
        jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,upstream_system_code,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
                system, system, "ACTIVE", "openjiuwen-v1", mapper.writeValueAsString(List.of(service)),
                "SNAPSHOT-" + suffix, Instant.now(), Instant.now());
        Path root = Files.createDirectories(files.resolve("semantic-mapping"));
        for (String name : List.of("legacy-default-v1.yaml", "openjiuwen-v1.yaml")) {
            try (var source = getClass().getClassLoader().getResourceAsStream("semantic-mapping/" + name)) {
                assertThat(source).as(name).isNotNull();
                Files.copy(source, root.resolve(name));
            }
        }
        profile = root.resolve("openjiuwen-v1.yaml");
        at = Instant.parse("2026-10-12T00:00:00Z");
    }

    @Test void mape08DeletingActualProfileRemovesExclusiveMappingAndRecordsUnmapped() throws Exception {
        SemanticMappingRepository initial = startSnapshot();
        OtlpParserService running = parser(initial);
        ingestAndCheck(running, SOURCE, "REL-016", "ai.agent.http.request.count");
        capture("before-delete");
        String before = sha(profile);
        Files.delete(profile); // Only JUnit-owned @TempDir; never the source/shared config.
        assertThat(Files.exists(profile)).isFalse();
        clearFacts();
        SemanticMappingRepository restarted = startSnapshot();
        assertThatThrownBy(() -> restarted.require("openjiuwen-v1"))
                .isInstanceOf(IllegalArgumentException.class);
        OtlpParserService afterRemoval = parser(restarted);
        assertThat(afterRemoval.parseMetrics(payload(SOURCE))).isEqualTo(1);
        ledger.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
        assertThat(jdbc.queryForList("SELECT system_key,source_metric_name,reason,count_value FROM obs_metric_rejection"))
                .singleElement().satisfies(row -> {
                    assertThat(row.get("system_key")).isEqualTo(system);
                    assertThat(row.get("source_metric_name")).isEqualTo(SOURCE);
                    assertThat(row.get("reason")).isEqualTo("UNMAPPED");
                    assertThat(((Number) row.get("count_value")).longValue()).isEqualTo(1);
                });
        capture("after-delete-restart-unmapped");
        // Positive controls: deleting the Jiuwen file did not disable catalog/legacy ingestion.
        ingestAndCheck(afterRemoval, "ai.agent.question.total.count", "USG-003", "ai.agent.question.total.count");
        capture("catalog-control-after-delete");
        evidence.add(Map.of("deleted_profile_sha256", before, "actual_file_absent", true));
    }

    @Test void mapv07RuntimeFileEditDoesNotReloadButNewStartupReadsIt(CapturedOutput output) throws Exception {
        SemanticMappingRepository initial = startSnapshot();
        OtlpParserService running = parser(initial);
        ingestAndCheck(running, SOURCE, "REL-016", "ai.agent.http.request.count");
        capture("startup-original");
        String before = sha(profile), original = Files.readString(profile);
        String edited = original.replace("metric_id: REL-016", "metric_id: USG-003")
                .replace("rename_canonical_to: ai.agent.http.request.count", "rename_canonical_to: ai.agent.question.total.count");
        assertThat(edited).isNotEqualTo(original);
        int logStart = output.getAll().length();
        Files.writeString(profile, edited);
        String after = sha(profile);
        assertThat(after).isNotEqualTo(before);
        clearFacts();
        ingestAndCheck(running, SOURCE, "REL-016", "ai.agent.http.request.count");
        capture("same-running-parser-after-edit");
        // New constructor really loads the edited file; not merely an immutable test fixture.
        clearFacts();
        ingestAndCheck(parser(startSnapshot()), SOURCE, "USG-003", "ai.agent.question.total.count");
        capture("new-startup-after-edit");
        String runtimeLog = output.getAll().substring(logStart);
        assertThat(runtimeLog.toLowerCase(Locale.ROOT)).doesNotContain("reload");
        ledger.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_metric_rejection", Long.class)).isZero();
        evidence.add(Map.of("before_sha256", before, "after_sha256", after,
                "log_window_characters", runtimeLog.length(), "reload_log_count", 0));
    }

    @Test void metric05UnpublishedCatalogIdPreventsActualBeanStartupAndNamesTheBadId() throws Exception {
        String edited = Files.readString(profile).replace("metric_id: REL-016", "metric_id: NEVER-PUBLISHED-999");
        Files.writeString(profile, edited);
        assertThatThrownBy(this::startSnapshot)
                .isInstanceOf(org.springframework.beans.factory.BeanCreationException.class)
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .hasStackTraceContaining("NEVER-PUBLISHED-999");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact", Long.class)).isZero();
        evidence.add(Map.of("badId", "NEVER-PUBLISHED-999", "startup", "BEAN_CREATION_FAILED", "fakeZeroFactRows", 0));
    }

    private SemanticMappingRepository startSnapshot() throws Exception {
        ClassLoader parent = Thread.currentThread().getContextClassLoader();
        // Restrict resource enumeration, NOT Java classes. No production loader hooks added.
        try (var isolated = new URLClassLoader(new URL[] {files.toUri().toURL()}, parent) {
            @Override public Enumeration<URL> getResources(String name) throws IOException {
                return name.startsWith("semantic-mapping") ? findResources(name) : super.getResources(name);
            }
            @Override public URL getResource(String name) {
                return name.startsWith("semantic-mapping") ? findResource(name) : super.getResource(name);
            }
        }) {
            Thread.currentThread().setContextClassLoader(isolated);
            try (var beans = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
                beans.registerBean(SemanticMappingRepository.class, () -> new SemanticMappingRepository(catalog));
                beans.refresh();
                return beans.getBean(SemanticMappingRepository.class);
            }
            finally { Thread.currentThread().setContextClassLoader(parent); }
        }
    }
    private OtlpParserService parser(SemanticMappingRepository mapping) {
        return new OtlpParserService(redis, aggregates, spans, logs, mapper, ingestPort, catalog,
                compatibility, false, resolver, directory, mapping, ledger, masking, false);
    }
    private void clearFacts() { jdbc.update("DELETE FROM metric_fact"); }
    private void ingestAndCheck(OtlpParserService parser, String source, String id, String canonical) throws Exception {
        assertThat(parser.parseMetrics(payload(source))).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT metric_id,canonical_name,metric_value,instrument_type,system_key FROM metric_fact"))
                .singleElement().satisfies(row -> {
                    assertThat(row.get("metric_id")).isEqualTo(id);
                    assertThat(row.get("canonical_name")).isEqualTo(canonical);
                    assertThat(((Number) row.get("metric_value")).doubleValue()).isEqualTo(7);
                    assertThat(row.get("instrument_type")).isEqualTo("COUNTER");
                    assertThat(row.get("system_key")).isEqualTo(system);
                });
    }
    private OtlpMetricPayload payload(String name) throws Exception {
        ObjectNode root = mapper.createObjectNode(), resource = root.putArray("resourceMetrics").addObject();
        resource.putObject("resource").putArray("attributes").addObject().put("key", "service.name")
                .putObject("value").put("stringValue", service);
        ObjectNode metric = resource.putArray("scopeMetrics").addObject().putArray("metrics").addObject()
                .put("name", name).put("unit", "1");
        metric.putObject("sum").put("aggregationTemporality", 1).put("isMonotonic", true)
                .putArray("dataPoints").addObject().put("asInt", "7")
                .put("startTimeUnixNano", Long.toString(at.minusSeconds(60).toEpochMilli() * 1_000_000))
                .put("timeUnixNano", Long.toString(at.toEpochMilli() * 1_000_000)).putArray("attributes");
        return mapper.treeToValue(root, OtlpMetricPayload.class);
    }
    private void capture(String phase) {
        ledger.flush();
        evidence.add(Map.of("phase", phase,
                "facts", jdbc.queryForList("SELECT metric_id,canonical_name,metric_value,instrument_type,system_key FROM metric_fact ORDER BY id"),
                "rejections", jdbc.queryForList("SELECT system_key,source_metric_name,reason,count_value FROM obs_metric_rejection ORDER BY id")));
    }
    private String sha(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }
    @AfterEach void saveEvidence(TestInfo info) throws Exception {
        Path output = Path.of("../../tmp/test/jiuwen-profile-snapshot-20261012",
                System.getProperty("task1.evidenceRun", "run-" + System.currentTimeMillis()),
                info.getTestMethod().orElseThrow().getName() + ".json").toAbsolutePath().normalize();
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), Map.of(
                "test", info.getTestMethod().orElseThrow().getName(),
                "boundary", "actual isolated classpath files/production parser/SQL; not HTTP, UI or shared deployment",
                "phases", evidence));
    }
}
