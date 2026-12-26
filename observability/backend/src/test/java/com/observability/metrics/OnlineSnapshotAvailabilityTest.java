package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/**
 * Targeted regression for PLT-TC-006: online fact-table unavailability must degrade affected
 * queries consistently to UNAVAILABLE without leaking stale values or swallowing ordinary SQL bugs.
 */
class OnlineSnapshotAvailabilityTest {
    private static final String SYSTEM = "m1-a";
    private static final Instant T0 = Instant.parse("2026-12-24T00:00:00Z");
    private static final Instant T1 = T0.plusSeconds(300);

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private JdbcTemplate db;
    private OnlineSnapshot snapshot;

    @TempDir
    Path dir;

    @BeforeEach
    void setUp() {
        var ds = new DriverManagerDataSource(
                "jdbc:h2:mem:m14_lp_" + UUID.randomUUID().toString().replace("-", "")
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                "");
        db = new JdbcTemplate(ds);
        db.execute("create table m1_state (domain_key varchar(64) primary key, revision bigint not null, generation bigint not null, test_time bigint, producers varchar(1024) not null)");
        db.execute("create table m1_seal (domain_key varchar(64), producer varchar(128), last_seq bigint not null, through_ms bigint not null, primary key(domain_key, producer))");
        db.execute("create table m1_entry (domain_key varchar(64), producer varchar(128), event_id varchar(96), point_no int, request_id varchar(96) not null, metric_id varchar(32) not null, end_ns bigint not null, digest varchar(64) not null, fact_key varchar(64) not null, replaces varchar(96), revision bigint not null, effective boolean not null, primary key(domain_key,producer,event_id,point_no))");
        db.execute("create table metric_fact (system_key varchar(64) not null, metric_id varchar(32) not null, fingerprint varchar(64) not null, metric_value double not null, tags_json varchar(1024) not null)");

        db.update("insert into m1_state values(?, 9, 4, ?, 'm1a')", SYSTEM, T1.plusSeconds(130).toEpochMilli());
        db.update("insert into m1_seal values(?, 'm1a', 3, ?)", SYSTEM, T1.toEpochMilli());

        int[] deltas = {2, 3, 4};
        int rev = 1;
        for (int i = 0; i < deltas.length; i++) {
            int idx = i + 1;
            long endNs = T0.plusSeconds(idx * 10L).getEpochSecond() * 1_000_000_000L;
            String req = "req-" + idx;
            String ev = "ev-" + idx;
            insertEntryAndFact(ev, 0, req, "RUN-011", endNs, deltas[i], rev++);
            insertEntryAndFact(ev, 1, req, "RUN-012", endNs, 1, rev++);
            insertEntryAndFact(ev, 2, req, "REL-016", endNs, 1, rev++);
        }
        snapshot = new OnlineSnapshot(SYSTEM, db, mapper, true);
    }

    private void insertEntryAndFact(
            String eventId, int pointNo, String requestId, String metricId,
            long endNs, double value, int rev) {
        String fp = "fp-" + eventId + "-" + pointNo;
        String tagsJson = mapper.valueToTree(catalog.describe(metricId).fixedTags()).toString();
        db.update("insert into m1_entry values(?, 'm1a', ?, ?, ?, ?, ?, ?, ?, null, ?, true)",
                SYSTEM, eventId, pointNo, requestId, metricId, endNs, "dg-" + rev, fp, rev);
        db.update("insert into metric_fact values(?, ?, ?, ?, ?)",
                SYSTEM, metricId, fp, value, tagsJson);
    }

    private MetricQuery query(String metricId) {
        return catalog.governQuery(metricId, null, T0, T1, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM));
    }

    @Test
    void streamingReadHonorsChangesInTagsAndFailsClosedOnInvalidOrMissingFacts() {
        var filtered = catalog.governQuery("RUN-011", null, T0, T1, "5m", Map.of("model", "alpha"))
                .withGrantedSystemKeys(List.of(SYSTEM));
        String alpha = "{\"gen_ai.token.type\":\"input\",\"model\":\"alpha\"}";
        db.update("update metric_fact set tags_json=? where fingerprint in ('fp-ev-1-0','fp-ev-3-0')", alpha);
        var result = snapshot.read(List.of(filtered), catalog).get("RUN-011");
        assertThat(result.rangeSummary().value()).isEqualTo(6.0);
        for (String invalid : List.of("{", "null")) {
            db.update("update metric_fact set tags_json=? where fingerprint='fp-ev-2-0'", invalid);
            assertThat(snapshot.read(List.of(filtered), catalog).get("RUN-011").status())
                    .isEqualTo(MetricDataStatus.WAITING_SOURCE);
        }
        db.update("update metric_fact set tags_json=? where fingerprint='fp-ev-2-0'", alpha);
        assertThat(snapshot.read(List.of(filtered), catalog).get("RUN-011").rangeSummary().value()).isEqualTo(9.0);
        db.update("update m1_entry set fact_key='missing' where fact_key='fp-ev-3-1'");
        assertThat(snapshot.read(List.of(filtered), catalog).get("RUN-011").status())
                .isEqualTo(MetricDataStatus.WAITING_SOURCE);
    }

    @Test
    void equalDirectionCountsDoNotProveRequestMembership() {
        db.update("update m1_entry set request_id='orphan' where fact_key='fp-ev-3-1'");
        var results = snapshot.read(List.of(query("REL-016"), query("RUN-011"), query("RUN-024")), catalog);
        assertThat(results.get("REL-016").rangeSummary().value()).isEqualTo(3.0);
        assertThat(results.get("RUN-011").status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
        assertThat(results.get("RUN-024").status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
    }

    @Test
    void metricFactUnavailableDegradesSingleAndBatchToUnavailableAndRecovers() {
        // 1. Healthy baseline: single and batch both return FRESH 9.0
        var beforeSingle = snapshot.read(List.of(query("RUN-011")), catalog).get("RUN-011");
        assertThat(beforeSingle.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(beforeSingle.rangeSummary()).isNotNull();
        assertThat(beforeSingle.rangeSummary().value()).isEqualTo(9.0);

        // 2. Simulate LocalPause (metric_fact temporarily renamed/unreadable)
        db.execute("alter table metric_fact rename to m1_paused");
        try {
            var pausedSingle = snapshot.read(List.of(query("RUN-011")), catalog).get("RUN-011");
            assertThat(pausedSingle.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
            assertThat(pausedSingle.rangeSummary()).isNull();
            assertThat(pausedSingle.source()).isEqualTo("fixed-batch/unavailable");

            var pausedBatch = snapshot.read(
                    List.of(query("RUN-011"), query("RUN-012"), query("RUN-014"), query("RUN-024"), query("REL-016"), query("REL-001")),
                    catalog);
            assertThat(pausedBatch).hasSize(6);
            assertThat(pausedBatch.values()).allSatisfy(r -> {
                assertThat(r.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
                assertThat(r.rangeSummary()).isNull();
                assertThat(r.source()).isEqualTo("fixed-batch/unavailable");
            });
        } finally {
            // 3. Restore metric_fact
            db.execute("alter table m1_paused rename to metric_fact");
        }

        // 4. Recovery: returns FRESH 9.0 again
        var afterBatch = snapshot.read(List.of(query("RUN-011")), catalog).get("RUN-011");
        assertThat(afterBatch.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(afterBatch.rangeSummary()).isNotNull();
        assertThat(afterBatch.rangeSummary().value()).isEqualTo(9.0);
    }

    @Test
    void ordinarySqlProgrammingErrorIsNotMaskedAsUnavailable() {
        JdbcTemplate mockDb = mock(JdbcTemplate.class);
        when(mockDb.queryForObject(anyString(), eq(Long.class), eq(SYSTEM))).thenReturn(4L);
        when(mockDb.queryForMap(anyString(), eq(SYSTEM), eq(SYSTEM))).thenReturn(
                Map.of("revision", 9L, "test_time", T1.plusSeconds(130).toEpochMilli(), "watermark", T1.toEpochMilli()));
        // SQLState 42S22 = Column not found (programming bug, NOT fact-table unavailability)
        var columnBug = new BadSqlGrammarException("select", "select bad_col from metric_fact",
                new SQLException("Column \"BAD_COL\" not found", "42S22", 42122));
        doThrow(columnBug).when(mockDb).query(anyString(), any(RowCallbackHandler.class), eq(SYSTEM), any(), any());

        var snap = new OnlineSnapshot(SYSTEM, mockDb, mapper, true);
        assertThatThrownBy(() -> snap.read(List.of(query("RUN-011")), catalog))
                .isInstanceOf(BadSqlGrammarException.class);
    }

    @Test
    void nonTargetTableMissingMustNotBeMaskedAsFactUnavailable() {
        // Real H2 exception when non-target table m1_entry is missing, while SQL text still mentions metric_fact!
        db.execute("alter table m1_entry rename to m1_entry_missing");
        try {
            assertThatThrownBy(() -> snapshot.read(List.of(query("RUN-011")), catalog))
                    .isInstanceOf(BadSqlGrammarException.class);
        } finally {
            db.execute("alter table m1_entry_missing rename to m1_entry");
        }
    }

    @Test
    void nearNameAndUnidentifiableMissingTableMustNotBeMaskedAsFactUnavailable() {
        // 1. Real H2 exception when a near-name table (metric_fact_backup) is missing while SQL mentions metric_fact.
        assertThatThrownBy(() -> {
            try {
                db.queryForList("select a.metric_id from metric_fact_backup a left join metric_fact f on a.metric_id=f.metric_id");
            } catch (org.springframework.dao.DataAccessException ex) {
                assertThat(OnlineSnapshot.isFactUnavailable(ex))
                        .as("Real H2 missing metric_fact_backup must NOT match target table metric_fact: %s", ex.getMessage())
                        .isFalse();
                throw ex;
            }
        }).isInstanceOf(BadSqlGrammarException.class);

        // 2. Explicit SQLState 42S02 variants for near-name tables and unidentifiable missing object.
        for (String msg : List.of(
                "Table \"METRIC_FACT_BACKUP\" not found; SQL statement:\nselect * from metric_fact_backup join metric_fact [42102-232]",
                "Table \"MY_METRIC_FACT\" not found; SQL statement:\nselect * from metric_fact [42102-232]",
                "Table 'obs.metric_fact_v2' doesn't exist; SQL statement: select * from metric_fact",
                "Relation unavailable; SQL statement: select * from metric_fact [42102-232]")) {
            var ex = new BadSqlGrammarException("select", "select * from metric_fact",
                    new SQLException(msg, "42S02", 42102));
            assertThat(OnlineSnapshot.isFactUnavailable(ex))
                    .as("Must NOT degrade for non-target/unidentifiable message: %s", msg)
                    .isFalse();
        }
    }

    @Test
    void uppercaseSchemaQualifiedAndMysqlMissingMetricFactDegradeToUnavailable() {
        for (String msg : List.of(
                "Table \"METRIC_FACT\" not found; SQL statement:\nselect * from m1_entry left join metric_fact [42102-232]",
                "Table \"PUBLIC\".\"METRIC_FACT\" not found; SQL statement:\nselect * from metric_fact [42102-232]",
                "Table `obs`.`metric_fact` doesn't exist",
                "Table 'metric_fact' doesn't exist")) {
            var ex = new BadSqlGrammarException("select", "select * from metric_fact",
                    new SQLException(msg, "42S02", 42102));
            assertThat(OnlineSnapshot.isFactUnavailable(ex))
                    .as("Must degrade for authentic target table missing message: %s", msg)
                    .isTrue();
        }
    }

    @Test
    void transientConnectionAndTimeoutErrorsDegradeToUnavailable() {
        for (RuntimeException ex : List.of(
                new CannotGetJdbcConnectionException("pool exhausted"),
                new QueryTimeoutException("statement timed out"),
                new DataAccessResourceFailureException("db locked"))) {
            JdbcTemplate mockDb = mock(JdbcTemplate.class);
            when(mockDb.queryForObject(anyString(), eq(Long.class), eq(SYSTEM))).thenReturn(4L);
            when(mockDb.queryForMap(anyString(), eq(SYSTEM), eq(SYSTEM))).thenReturn(
                    Map.of("revision", 9L, "test_time", T1.plusSeconds(130).toEpochMilli(), "watermark", T1.toEpochMilli()));
            doThrow(ex).when(mockDb).query(anyString(), any(RowCallbackHandler.class), eq(SYSTEM), any(), any());

            var snap = new OnlineSnapshot(SYSTEM, mockDb, mapper, true);
            var res = snap.read(List.of(query("RUN-011"), query("REL-016")), catalog);
            assertThat(res.values()).allSatisfy(r -> {
                assertThat(r.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
                assertThat(r.rangeSummary()).isNull();
                assertThat(r.source()).isEqualTo("fixed-batch/unavailable");
            });
        }
    }

    @Test
    void offlineFixedBatchBranchRemainsUnchanged() throws Exception {
        var repo = mock(MetricFactRepository.class);
        var file = dir.resolve("empty.json").toFile();
        mapper.writeValue(file, List.of());
        var port = new FixedBatchQuery(repo, catalog, mapper, file.getPath());
        var res = port.query(query("RUN-011"));
        assertThat(res.status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
        assertThat(res.source()).isEqualTo("fixed-batch/uncovered");
    }
}
