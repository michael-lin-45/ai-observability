package com.observability.studio;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.MetricRejectionLedger;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import javax.sql.DataSource;
import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcStudioTraceSourceTest {

    @Test
    void jdbcSourceToResolverToDurableProjectionPreservesCanonicalIdentityAndMaskedPayload() {
        DataSource dataSource = newStudioDatabase();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        createProjectionTables(jdbc);
        jdbc.update("INSERT INTO trace_summary (id, trace_id, space_id, mode, status, duration, inputs) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?)",
                21L, "studio-business-trace", "BANK-A", 1, "finish", 80L,
                "{\"conversation_id\":\"session-business-21\"}");
        jdbc.update("INSERT INTO trace_detail (id, trace_id, span_id, parent_span_id, span_type, span_name, " +
                        "start_time_micros, end_time_micros, status_code, input, output, attributes) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                210L, "studio-business-trace", "span-210", null, "workflow", "Studio workflow",
                1_700_000_000_000_000L, 1_700_000_000_080_000L, "0", "13812345678", "safe output",
                "{\"component_type\":\"workflow\"}");

        SystemResolver resolver = new SystemResolver(directory());
        JdbcStudioTraceSource source = new JdbcStudioTraceSource(
                "studio-source-a", "studio-producer-a", dataSource);
        JdbcStudioProjectionStore store = new JdbcStudioProjectionStore(dataSource,
                new DataSourceTransactionManager(dataSource), new ObjectMapper().findAndRegisterModules());
        LowCodeTraceIngestService ingest = new LowCodeTraceIngestService(
                "studio-source-a", source.schemaFingerprint("studio-source-a"), source, store,
                resolver, MetricRejectionLedger.memoryOnly());

        StudioIngestResult result = ingest.readBatch(10);

        assertThat(result.projected()).isEqualTo(1);
        assertThat(store.cursor("studio-source-a")).isEqualTo(21L);
        String projectionJson = jdbc.queryForObject(
                "SELECT projection_json FROM studio_trace_projection WHERE source_instance = ? AND source_row_id = ?",
                String.class, "studio-source-a", 21L);
        assertThat(projectionJson).contains("\"systemKey\":\"bank-a\"", "\"producer\":\"studio-producer-a\"",
                "session-business-21", "138****5678").doesNotContain("13812345678");
    }

    @Test
    void readsSpaceIdAndConfiguredProducerForCanonicalSystemIdentity() {
        DataSource dataSource = newStudioDatabase();
        new JdbcTemplate(dataSource).update(
                "INSERT INTO trace_summary (id, trace_id, space_id, mode, status, duration, inputs) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                4L, "identity-trace", "BANK-A", 1, "finish", 10L, "{}");

        JdbcStudioTraceSource source = new JdbcStudioTraceSource("studio-prod-a", "studio-producer-a", dataSource);

        StudioTraceSummary summary = source.readSummariesAfter("studio-prod-a", 0L, 10).get(0);
        assertThat(summary.producer()).isEqualTo("studio-producer-a");
        assertThat(summary.spaceId()).isEqualTo("BANK-A");
    }

    @Test
    void readsPublishedSummaryAndDetailsFromConfiguredSourceAndUsesOnlyConversationId() {
        DataSource dataSource = newStudioDatabase();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO trace_summary (id, trace_id, space_id, mode, status, duration, inputs) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?)",
                12L, "studio-trace-12", "BANK-A", 1, "finish", 25L,
                "{\"conversation_id\":\"session-42\",\"session_id\":\"must-not-win\"}");
        jdbc.update("INSERT INTO trace_detail (id, trace_id, span_id, parent_span_id, span_type, span_name, " +
                        "start_time_micros, end_time_micros, status_code, input, output, attributes) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                120L, "studio-trace-12", "span-1", null, "workflow", "Published workflow",
                1_700_000_000_000_000L, 1_700_000_000_025_000L, "0", "safe input", "safe output",
                "{\"component_type\":\"workflow\",\"source\":\"published\"}");

        JdbcStudioTraceSource source = new JdbcStudioTraceSource("studio-prod-a", dataSource);

        assertThat(source.schemaFingerprint("studio-prod-a")).isNotBlank();
        var summaries = source.readSummariesAfter("studio-prod-a", 0L, 10);
        assertThat(summaries).containsExactly(new StudioTraceSummary(
                12L, "studio-trace-12", "session-42", 1, "finish", 25L, null, "BANK-A"));
        assertThat(source.readDetails("studio-prod-a", "studio-trace-12"))
                .containsExactly(new StudioTraceDetail("studio-trace-12", "span-1", null,
                        "workflow", "Published workflow", 1_700_000_000_000_000L,
                        1_700_000_000_025_000L, "0", "safe input", "safe output",
                        java.util.Map.of("component_type", "workflow", "source", "published")));
    }

    @Test
    void jdbcSourceFeedsPhaseTwoProjectorWithModeGateSessionIdentityAndMasking() {
        DataSource dataSource = newStudioDatabase();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO trace_summary (id, trace_id, space_id, mode, status, duration, inputs) " +
                "VALUES (1, 'debug', 'BANK-A', 0, 'finish', 10, '{}'), " +
                "(2, 'node-debug', 'BANK-A', 2, 'finish', 11, '{}'), " +
                "(3, 'published', 'BANK-A', 1, 'finish', 12, '{\"conversation_id\":\"session-3\"}')");
        jdbc.update("INSERT INTO trace_detail (id, trace_id, span_id, parent_span_id, span_type, span_name, " +
                        "start_time_micros, end_time_micros, status_code, input, output, attributes) " +
                        "VALUES (30, 'published', 'span-30', NULL, 'workflow', 'Published workflow', " +
                        "1700000000000000, 1700000000012000, '0', ?, 'safe output', ?)",
                "13812345678", "{\"source\":\"published\"}");
        JdbcStudioTraceSource source = new JdbcStudioTraceSource("studio-prod-a", dataSource);
        RecordingStore store = new RecordingStore();
        LowCodeTraceIngestService processor = new LowCodeTraceIngestService(
                "studio-prod-a", source.schemaFingerprint("studio-prod-a"), source, store);

        StudioIngestResult result = processor.readBatch(20);

        assertThat(result.projected()).isEqualTo(1);
        assertThat(result.filteredByMode()).isEqualTo(2);
        assertThat(store.cursor).isEqualTo(3L);
        assertThat(store.projections).containsOnlyKeys(3L);
        StudioTraceProjection projection = store.projections.get(3L);
        assertThat(projection.sessionId()).isEqualTo("session-3");
        assertThat(projection.spans().get(0).safeInput()).isEqualTo("138****5678");
        assertThat(projection.durationMetricEligible()).isTrue();
    }

    @Test
    void sourceFingerprintChangesWhenStudioSchemaChanges() {
        DataSource dataSource = newStudioDatabase();
        JdbcStudioTraceSource source = new JdbcStudioTraceSource("studio-prod-a", dataSource);
        String before = source.schemaFingerprint("studio-prod-a");

        new JdbcTemplate(dataSource).execute("ALTER TABLE trace_detail ADD COLUMN new_source_field VARCHAR(64)");

        assertThat(source.schemaFingerprint("studio-prod-a")).isNotEqualTo(before);
    }

    @Test
    void rejectsOtherSourceInstanceAndInvalidReadWindows() {
        JdbcStudioTraceSource source = new JdbcStudioTraceSource("studio-prod-a", newStudioDatabase());

        assertThatThrownBy(() -> source.schemaFingerprint("studio-prod-b"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STUDIO_SOURCE_INSTANCE_MISMATCH");
        assertThatThrownBy(() -> source.readSummariesAfter("studio-prod-a", -1L, 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STUDIO_SOURCE_CURSOR_INVALID");
        assertThatThrownBy(() -> source.readSummariesAfter("studio-prod-a", 0L, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("STUDIO_READ_LIMIT_INVALID");
    }

    private static DataSource newStudioDatabase() {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:studio_" + UUID.randomUUID() +
                ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE trace_summary (id BIGINT PRIMARY KEY, trace_id VARCHAR(100), " +
                "space_id VARCHAR(100), " +
                "mode INTEGER, status VARCHAR(16), duration BIGINT, inputs CLOB)");
        jdbc.execute("CREATE TABLE trace_detail (id BIGINT PRIMARY KEY, trace_id VARCHAR(100), " +
                "span_id VARCHAR(100), parent_span_id VARCHAR(100), span_type VARCHAR(512), " +
                "span_name VARCHAR(255), start_time_micros BIGINT, end_time_micros BIGINT, " +
                "status_code VARCHAR(20), input CLOB, output CLOB, attributes CLOB)");
        return source;
    }

    private static SystemDirectory directory() {
        List<RegisteredSystem> systems = List.of(new RegisteredSystem(
                "bank-a", "legacy-default-v1", Set.of(), "demo", "ACTIVE", "BANK-A"));
        return new SystemDirectory() {
            @Override public List<RegisteredSystem> systems() { return systems; }
            @Override public Optional<String> systemKeyForProducer(String producer) {
                return "studio-producer-a".equals(producer) ? Optional.of("bank-a") : Optional.empty();
            }
        };
    }

    private static void createProjectionTables(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE studio_ingest_cursor (source_instance VARCHAR(128) PRIMARY KEY, " +
                "source_row_id BIGINT NOT NULL, updated_at TIMESTAMP NOT NULL)");
        jdbc.execute("CREATE TABLE studio_trace_projection (source_instance VARCHAR(128) NOT NULL, " +
                "source_row_id BIGINT NOT NULL, trace_id VARCHAR(128) NOT NULL, " +
                "projection_sha256 CHAR(64) NOT NULL, projection_json CLOB NOT NULL, " +
                "projected_at TIMESTAMP NOT NULL, PRIMARY KEY (source_instance, source_row_id))");
        jdbc.execute("CREATE TABLE studio_trace_disposition (source_instance VARCHAR(128) NOT NULL, " +
                "source_row_id BIGINT NOT NULL, status VARCHAR(32) NOT NULL, recorded_at TIMESTAMP NOT NULL, " +
                "PRIMARY KEY (source_instance, source_row_id))");
        jdbc.execute("CREATE TABLE studio_trace_quarantine (source_instance VARCHAR(128) NOT NULL, " +
                "source_row_id BIGINT NOT NULL, trace_id VARCHAR(128), reason VARCHAR(96) NOT NULL, " +
                "status VARCHAR(24) NOT NULL, attempt_count INT NOT NULL, first_seen_at TIMESTAMP NOT NULL, " +
                "last_seen_at TIMESTAMP NOT NULL, PRIMARY KEY (source_instance, source_row_id))");
    }

    private static final class RecordingStore implements StudioProjectionStore {
        private long cursor;
        private final Map<Long, StudioTraceProjection> projections = new LinkedHashMap<>();

        @Override public long cursor(String sourceInstance) { return cursor; }

        @Override
        public void projectAndAdvance(String sourceInstance, long sourceRowId, StudioTraceProjection projection) {
            projections.putIfAbsent(sourceRowId, projection);
            cursor = Math.max(cursor, sourceRowId);
        }

        @Override public void skipAndAdvance(String sourceInstance, long sourceRowId) {
            cursor = Math.max(cursor, sourceRowId);
        }

        @Override public void quarantine(String sourceInstance, long sourceRowId, String traceId, String reason) { }
    }
}
