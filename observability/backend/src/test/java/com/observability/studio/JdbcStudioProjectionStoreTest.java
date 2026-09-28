package com.observability.studio;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcStudioProjectionStoreTest {
    @Test
    void projectionAndCursorSurviveStoreRecreationAndRepeatedDeliveryIsIdempotent() {
        DataSource dataSource = newDatabase();
        StudioProjectionStore firstInstance = store(dataSource);
        StudioTraceProjection projection = projection(11, "trace-11", "session-11", "safe text");

        firstInstance.projectAndAdvance("studio-a", 11, projection);
        StudioProjectionStore restartedInstance = store(dataSource);
        restartedInstance.projectAndAdvance("studio-a", 11, projection);

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(restartedInstance.cursor("studio-a")).isEqualTo(11L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM studio_trace_projection", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT projection_json FROM studio_trace_projection",
                String.class)).contains("session-11", "safe text");
        assertThat(jdbc.queryForObject("SELECT status FROM studio_trace_disposition",
                String.class)).isEqualTo("PROJECTED");
    }

    @Test
    void sameSourceRowCannotBeReusedForDifferentProjectionContent() {
        DataSource dataSource = newDatabase();
        StudioProjectionStore store = store(dataSource);
        store.projectAndAdvance("studio-a", 12, projection(12, "trace-12", "session-12", "safe"));

        assertThatThrownBy(() -> store.projectAndAdvance(
                "studio-a", 12, projection(12, "trace-12", "session-12", "changed")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("STUDIO_SOURCE_ROW_IDENTITY_CHANGED");
        assertThat(store.cursor("studio-a")).isEqualTo(12L);
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT COUNT(*) FROM studio_trace_projection", Integer.class)).isEqualTo(1);
    }

    @Test
    void quarantineDoesNotAdvanceCursorAndProjectionResolvesTheDurableQuarantine() {
        DataSource dataSource = newDatabase();
        StudioProjectionStore store = store(dataSource);
        store.quarantine("studio-a", 13, "trace-13", "MISSING_TRACE_DETAIL");

        assertThat(store.cursor("studio-a")).isZero();
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT status FROM studio_trace_quarantine WHERE source_instance = ? AND source_row_id = ?",
                String.class, "studio-a", 13L)).isEqualTo("OPEN");

        store.projectAndAdvance("studio-a", 13, projection(13, "trace-13", "session-13", "safe"));

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(store.cursor("studio-a")).isEqualTo(13L);
        assertThat(jdbc.queryForObject(
                "SELECT status FROM studio_trace_quarantine WHERE source_instance = ? AND source_row_id = ?",
                String.class, "studio-a", 13L)).isEqualTo("RESOLVED");
    }

    @Test
    void filteredRowsAdvanceCursorWithDurableDispositionScopedBySourceInstance() {
        DataSource dataSource = newDatabase();
        StudioProjectionStore store = store(dataSource);

        store.skipAndAdvance("studio-a", 14);
        store.skipAndAdvance("studio-a", 14);

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(store.cursor("studio-a")).isEqualTo(14L);
        assertThat(store.cursor("studio-b")).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM studio_trace_disposition",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM studio_trace_disposition",
                String.class)).isEqualTo("FILTERED_BY_MODE");
    }

    private static StudioProjectionStore store(DataSource dataSource) {
        return new JdbcStudioProjectionStore(dataSource,
                new DataSourceTransactionManager(dataSource),
                new ObjectMapper().findAndRegisterModules(),
                Clock.fixed(Instant.parse("2026-09-28T00:00:00Z"), ZoneId.of("UTC")));
    }

    private static StudioTraceProjection projection(long rowId, String traceId, String sessionId, String safeText) {
        StudioProjectedSpan span = new StudioProjectedSpan(traceId, "span-" + rowId, null,
                "workflow", "WORKFLOW", Instant.parse("2026-09-28T00:00:00Z"),
                Instant.parse("2026-09-28T00:00:01Z"), 1000L, "OK", safeText, safeText, Map.of());
        return new StudioTraceProjection("studio-a", rowId, traceId, sessionId, 1, "finish",
                1000L, true, false, true, List.of(span),
                new StudioTopologyProjection(List.of(new StudioTopologyNode(
                        span.spanId(), null, "WORKFLOW", "workflow", null, null, null)), List.of()));
    }

    private static DataSource newDatabase() {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:studio_projection_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE studio_ingest_cursor (
                    source_instance VARCHAR(128) PRIMARY KEY,
                    source_row_id BIGINT NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                )
                """);
        jdbc.execute("""
                CREATE TABLE studio_trace_projection (
                    source_instance VARCHAR(128) NOT NULL,
                    source_row_id BIGINT NOT NULL,
                    trace_id VARCHAR(128) NOT NULL,
                    projection_sha256 CHAR(64) NOT NULL,
                    projection_json CLOB NOT NULL,
                    projected_at TIMESTAMP NOT NULL,
                    PRIMARY KEY (source_instance, source_row_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE studio_trace_disposition (
                    source_instance VARCHAR(128) NOT NULL,
                    source_row_id BIGINT NOT NULL,
                    status VARCHAR(32) NOT NULL,
                    recorded_at TIMESTAMP NOT NULL,
                    PRIMARY KEY (source_instance, source_row_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE studio_trace_quarantine (
                    source_instance VARCHAR(128) NOT NULL,
                    source_row_id BIGINT NOT NULL,
                    trace_id VARCHAR(128),
                    reason VARCHAR(96) NOT NULL,
                    status VARCHAR(24) NOT NULL,
                    attempt_count INT NOT NULL,
                    first_seen_at TIMESTAMP NOT NULL,
                    last_seen_at TIMESTAMP NOT NULL,
                    PRIMARY KEY (source_instance, source_row_id)
                )
                """);
        return source;
    }
}
