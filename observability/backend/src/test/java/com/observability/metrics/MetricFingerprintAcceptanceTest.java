package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.BusinessEvent;
import com.observability.repository.MetricFactRepository;
import com.observability.service.BusinessEventMetricProjector;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.*;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

/** Real persisted facts: source-event identity must survive tenant-key migration unchanged. */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never",
        "spring.jpa.show-sql=false", "logging.level.org.hibernate.SQL=OFF"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class MetricFingerprintAcceptanceTest {
    private static final Instant AT = Instant.parse("2026-10-12T00:00:00Z");
    private static final String DB = "jdbc:h2:mem:fingerprint-acceptance-" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    // Independent literal oracle: pre-tenant 92afed9 createRaw material, then SHA(base + | + source).
    private static final String RAW_SHA = "1e39d07dbdb828661ccd45794f5a40867823e700de223d89c6edac361e40e59c";
    private static final String EVENT_1_SHA = "2224d73c2fb5e51fbd6d2a7e65f61a8f56e78db54ab8a9e000e4798ee0577907";
    private static final String EVENT_2_SHA = "221f8851a9b4427b040526035f2180c51b09f5118685fba3063c99a13a200386";
    private static final String ROW_42_SHA = "8b7c0cee2a2fb3214b756cafb702a88e974d81c31f6bacb3aad470da9a6e5608";
    private static final String ROLLBACK_SQL = "SELECT fingerprint, COUNT(DISTINCT system_key) AS system_count "
            + "FROM metric_fact GROUP BY fingerprint HAVING COUNT(DISTINCT system_key) > 1";

    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> DB);
    }
    @Autowired MetricFactRepository repository;
    @Autowired JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Map<String, Object>> evidence = new ArrayList<>();
    private SqlMetricQueryAdapter sql;
    private BusinessEventMetricProjector projector;

    @BeforeEach void prepare() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:fingerprint-acceptance-");
        }
        jdbc.update("DELETE FROM metric_fact");
        sql = new SqlMetricQueryAdapter(repository, mapper, Clock.fixed(AT, ZoneOffset.UTC), Duration.ofMinutes(10));
        projector = new BusinessEventMetricProjector(sql, new BackendMetricCatalog());
    }

    @Test void fp04CounterKeepsLiteralLegacyFingerprintAndRealReplayIdempotency() {
        BusinessEvent first = event("mbank_page_view", " fp-event-1 ");
        projector.project(first);
        assertThat(facts()).singleElement().satisfies(row -> {
            assertThat(row.get("fingerprint")).isEqualTo(EVENT_1_SHA);
            assertThat(row.get("metric_id")).isEqualTo("USG-002");
            assertThat(row.get("canonical_name")).isEqualTo("ai.agent.access.page.count");
            assertThat(row.get("metric_value")).isEqualTo(1d);
            assertThat(row.get("system_key")).isEqualTo("mbank-demo");
        });
        evidence.add(Map.of("step", "first_event", "sql", facts()));
        projector.project(first);
        assertThat(facts()).hasSize(1);
        evidence.add(Map.of("step", "same_event_replay", "sql", facts()));
        projector.project(event("mbank_page_view", "fp-event-2"));
        assertThat(facts()).hasSize(2).extracting(row -> row.get("fingerprint"))
                .containsExactlyInAnyOrder(EVENT_1_SHA, EVENT_2_SHA);
        assertThat(facts()).allSatisfy(row -> assertThat(row.get("tags_json").toString())
                .contains("mobile-web").doesNotContain("fp-event", "business-event", "system_key"));
        MetricQuery query = new MetricQuery("USG-002", "ai.agent.access.page.count", AT, AT, "5m", Map.of())
                .withGrantedSystemKeys(List.of("mbank-demo"));
        assertThat(sql.query(query).points()).singleElement().satisfies(point -> assertThat(point.value()).isEqualTo(2d));
        evidence.add(Map.of("step", "different_event_same_value", "sql", facts(), "query_value", 2));
    }

    @Test void fp04ClientTimingProjectsBothGovernedMetricsWithoutReplayInflation() {
        BusinessEvent timing = event("mbank_turn_client_timing", "fp-timing-1");
        timing.setDurationMs(321L);
        projector.project(timing);
        assertThat(facts()).hasSize(2).extracting(row -> row.get("metric_id"))
                .containsExactlyInAnyOrder("RUN-001", "RUN-025");
        assertThat(facts()).allSatisfy(row -> {
            assertThat(row.get("sample_count")).isEqualTo(1d);
            assertThat(row.get("sample_sum")).isEqualTo(321d);
            assertThat(row.get("instrument_type")).isEqualTo("TIMER");
            assertThat(row.get("temporality")).isEqualTo("DELTA");
            assertThat(row.get("bucket_counts_json")).isEqualTo("[0,0,0,0,0,0,1,0,0,0,0,0,0,0]");
            assertThat(row.get("explicit_bounds_json")).isEqualTo("[5.0,10.0,25.0,50.0,100.0,200.0,500.0,1000.0,2000.0,5000.0,10000.0,30000.0,60000.0]");
            assertThat(row.get("canonical_name")).isEqualTo(row.get("metric_id").equals("RUN-001")
                    ? "ai.agent.turn.client.duration" : "ai.agent.turn.text.duration");
        });
        var before = facts();
        projector.project(timing);
        assertThat(facts()).isEqualTo(before);
        evidence.add(Map.of("first", before, "replay", facts()));
    }

    @Test void fp04PersistedRowIdentityFallbackAndAbsentIdentityZeroWrite() {
        BusinessEvent persisted = event("mbank_page_view", null);
        persisted.setId(42L);
        projector.project(persisted); projector.project(persisted);
        assertThat(facts()).singleElement().satisfies(row -> assertThat(row.get("fingerprint")).isEqualTo(ROW_42_SHA));
        var before = facts();
        assertThatThrownBy(() -> projector.project(event("mbank_page_view", null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Persisted business event identity");
        assertThat(facts()).isEqualTo(before);
        assertThatThrownBy(() -> rawCounter().withSourceIdentity(" "))
                .isInstanceOf(IllegalArgumentException.class);
        evidence.add(Map.of("row_identity_sql", facts(), "absent_identity_sql_delta", 0));
    }

    @Test void fp05RealCrossSystemCollisionForbidsGlobalFingerprintRollback() {
        MetricObservation raw = rawCounter();
        assertThat(raw.fingerprint()).isEqualTo(RAW_SHA);
        MetricObservation a = raw.withSourceIdentity(" business-event:fp-event-1 ").withSystemKey("fp-system-a");
        MetricObservation b = raw.withSystemKey("fp-system-b").withSourceIdentity("business-event:fp-event-1");
        assertThat(a.fingerprint()).isEqualTo(EVENT_1_SHA);
        assertThat(b.fingerprint()).isEqualTo(EVENT_1_SHA);
        assertThat(sql.ingest(a)).isEqualTo(MetricIngestResult.INSERTED);
        assertThat(sql.ingest(a)).isEqualTo(MetricIngestResult.DUPLICATE);
        assertThat(jdbc.queryForList(ROLLBACK_SQL)).isEmpty();
        evidence.add(Map.of("step", "single_system_safe_control", "sql", facts(), "conflicts", List.of()));
        assertThat(sql.ingest(b)).isEqualTo(MetricIngestResult.INSERTED);
        assertThat(sql.ingest(b)).isEqualTo(MetricIngestResult.DUPLICATE);
        var factsBeforeRead = facts();
        var conflicts = jdbc.queryForList(ROLLBACK_SQL);
        assertThat(conflicts).singleElement().satisfies(row -> {
            assertThat(row.get("fingerprint")).isEqualTo(EVENT_1_SHA);
            assertThat(((Number) row.get("system_count")).longValue()).isEqualTo(2);
        });
        assertThat(facts()).hasSize(2).isEqualTo(factsBeforeRead);
        // This is the documented operator refusal based on the actual SQL result, not an automatic DDL gate.
        evidence.add(Map.of("step", "collision_refuse_rollback", "sql", facts(), "check_sql", ROLLBACK_SQL,
                "conflicts", conflicts, "operator_decision", "REFUSE_ROLLBACK", "ddl_executed", false,
                "automatic_ddl_gate", false));
    }

    private MetricObservation rawCounter() {
        return MetricObservation.createRaw("USG-002", "ai.agent.access.page.count", AT, AT, "raw", 1d,
                null, null, null, null, null, List.of(), List.of(), Map.of("platform", "mobile-web"),
                MetricInstrument.COUNTER, MetricAggregationTemporality.DELTA, "frontend-business-event", MetricDataStatus.FRESH, AT).withSystemKey("mbank-demo");
    }
    private BusinessEvent event(String type, String id) {
        BusinessEvent event = new BusinessEvent(); event.setSystemKey("mbank-demo"); event.setEventType(type); event.setEventId(id); event.setCreatedAt(AT);
        return event;
    }
    private List<Map<String, Object>> facts() {
        return jdbc.query("SELECT system_key,fingerprint,metric_id,canonical_name,metric_value,sample_count,sample_sum,"
                + "instrument_type,temporality,tags_json,bucket_counts_json,explicit_bounds_json FROM metric_fact ORDER BY system_key,metric_id,fingerprint", (rs, i) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            for (String field : List.of("system_key", "fingerprint", "metric_id", "canonical_name", "metric_value",
                    "sample_count", "sample_sum", "instrument_type", "temporality")) row.put(field, rs.getObject(field));
            for (String field : List.of("tags_json", "bucket_counts_json", "explicit_bounds_json")) row.put(field, rs.getString(field));
            return row;
        });
    }
    @AfterEach void save(TestInfo info) throws Exception {
        Path output = Path.of("../../tmp/test/jiuwen-fingerprint-20261012", System.getProperty("task1.evidenceRun", "run-" + System.currentTimeMillis()));
        Files.createDirectories(output);
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.resolve(info.getTestMethod().orElseThrow().getName() + ".json").toFile(),
                Map.of("test", info.getTestMethod().orElseThrow().getName(), "results", evidence,
                        "boundary", "real projector/JPA/SQL isolated H2; read-only rollback check and operator refusal; no automatic DDL gate, shared DB, MySQL, HTTP or UI"));
    }
}
