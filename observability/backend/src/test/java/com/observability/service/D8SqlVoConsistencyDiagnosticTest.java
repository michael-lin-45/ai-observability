package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.observability.dto.TraceListVO;
import com.observability.ingest.BankInputExecutionIdentity;
import com.observability.ingest.JpaSystemDirectory;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemProducer;
import com.observability.ingest.ObsSystemProducerRepository;
import com.observability.ingest.ObsSystemRepository;
import com.observability.ingest.SystemDirectory;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanBusinessCandidate;
import com.observability.repository.SpanCandidateBackfill;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import com.observability.session.SessionEventIngestRequest;
import com.observability.session.SessionFactEvent;
import com.observability.session.SessionFactEventRepository;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * D8 Real-SQL Consistency Diagnostic Suite (75th M1 handover §3 & 74th §3).
 *
 * Uses REAL H2 (MODE=MySQL), REAL SpanRepository native SQL queries, REAL SessionFactEventRepository,
 * REAL ObsSystem/ObsSystemProducer via JpaSystemDirectory, and REAL TraceQueryService.
 * Only RedisMetricsService is mocked (non-SQL dependency).
 *
 * Produces structured diagnostic JSON at Y/wp2-d8/d8-diagnostic-report.json in @AfterAll.
 * Assertions encode the strict SQL-vs-VO / cross-domain / pagination / read-budget contract
 * so confirmed production deviations remain visible as RED behavioral failures.
 */
@DataJpaTest(showSql = false, properties = {
        "spring.datasource.url=jdbc:h2:mem:d8_real_sql_diag;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.observability.service.D8SqlVoConsistencyDiagnosticTest$SqlRecorder",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class D8SqlVoConsistencyDiagnosticTest {

    private static final String REPORT_PATH =
            "D:/m14obs/parallel-m1-20261224-2233/ext-m1-r75-20261225-1710-31c7e25a/wp2-d8/d8-diagnostic-report.json";
    private static final Instant T0 = Instant.parse("2026-12-25T05:00:00Z");
    private static final String SYS_BANK = BankInputExecutionIdentity.SYSTEM;
    private static final String PROD_BANK = BankInputExecutionIdentity.PRODUCER;
    private static final String SYS_OTHER = "other-system";
    private static final String PROD_OTHER = "other-service";

    private static final String EXEC_1 = "11111111-1111-4111-8111-111111111101";
    private static final String EXEC_2 = "11111111-1111-4111-8111-111111111102";
    private static final String EXEC_3 = "11111111-1111-4111-8111-111111111103";
    private static final String EXEC_4 = "11111111-1111-4111-8111-111111111104";
    private static final String EXEC_5 = "11111111-1111-4111-8111-111111111105";
    private static final String EXEC_6 = "11111111-1111-4111-8111-111111111106";
    private static final String EXEC_7 = "11111111-1111-4111-8111-111111111107";
    private static final String EXEC_8 = "11111111-1111-4111-8111-111111111108";
    private static final String EXEC_9 = "11111111-1111-4111-8111-111111111109";
    private static final String EXEC_10 = "11111111-1111-4111-8111-111111111110";
    private static final String EXEC_11 = "11111111-1111-4111-8111-111111111111";
    private static final String EXEC_12 = "11111111-1111-4111-8111-111111111112";
    private static final String EXEC_13 = "11111111-1111-4111-8111-111111111113";
    private static final String EXEC_14 = "11111111-1111-4111-8111-111111111114";

    private static final Map<String, Object> REPORT = new LinkedHashMap<>();
    private static final List<Map<String, Object>> SCENARIOS = new ArrayList<>();
    private static final List<Map<String, Object>> DEVIATIONS = new ArrayList<>();

    public static class SqlRecorder implements StatementInspector {
        static volatile boolean enabled = false;
        static final List<String> statements = new CopyOnWriteArrayList<>();

        static void reset() {
            statements.clear();
            enabled = true;
        }

        static List<String> stop() {
            enabled = false;
            return new ArrayList<>(statements);
        }

        @Override
        public String inspect(String sql) {
            if (enabled && sql != null) {
                statements.add(sql);
            }
            return sql;
        }
    }

    @Autowired private SpanRepository spanRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private SessionTurnRepository sessionTurnRepository;
    @Autowired private SessionFactEventRepository sessionFactEventRepository;
    @Autowired private ObsSystemRepository obsSystemRepository;
    @Autowired private ObsSystemProducerRepository obsSystemProducerRepository;
    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;

    private ObjectMapper objectMapper;
    private TraceQueryService service;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        jdbc.execute("DELETE FROM session_fact_events");
        jdbc.execute("DELETE FROM spans");
        jdbc.execute("DELETE FROM obs_system_producer");
        jdbc.execute("DELETE FROM obs_system");

        ObsSystem bank = new ObsSystem();
        bank.setSystemKey(SYS_BANK);
        bank.setDisplayName("Mobile Bank Jiuwen Java");
        bank.setStatus("ACTIVE");
        bank.setMappingProfile("jiuwen-v1");
        bank.setResourceServiceNames("[\"" + PROD_BANK + "\",\"mobile-bank-jiuwen-java\"]");
        bank.setDeploymentEnvironment("prod");
        bank.setCreatedAt(T0);
        bank.setUpdatedAt(T0);
        obsSystemRepository.saveAndFlush(bank);

        ObsSystemProducer bankProd = new ObsSystemProducer();
        bankProd.setProducer(PROD_BANK);
        bankProd.setSystemKey(SYS_BANK);
        bankProd.setCreatedAt(T0);
        obsSystemProducerRepository.saveAndFlush(bankProd);

        ObsSystem other = new ObsSystem();
        other.setSystemKey(SYS_OTHER);
        other.setDisplayName("Other Domain");
        other.setStatus("ACTIVE");
        other.setMappingProfile("generic-v1");
        other.setResourceServiceNames("[\"" + PROD_OTHER + "\"]");
        other.setDeploymentEnvironment("prod");
        other.setCreatedAt(T0);
        other.setUpdatedAt(T0);
        obsSystemRepository.saveAndFlush(other);

        ObsSystemProducer otherProd = new ObsSystemProducer();
        otherProd.setProducer(PROD_OTHER);
        otherProd.setSystemKey(SYS_OTHER);
        otherProd.setCreatedAt(T0);
        obsSystemProducerRepository.saveAndFlush(otherProd);

        SystemDirectory directory = new JpaSystemDirectory(
                obsSystemRepository, obsSystemProducerRepository, objectMapper);
        service = new TraceQueryService(
                spanRepository, sessionRepository, sessionTurnRepository,
                mock(RedisMetricsService.class), objectMapper);
        ReflectionTestUtils.setField(service, "systemDirectory", directory);
        ReflectionTestUtils.setField(service, "sessionFactEvents", sessionFactEventRepository);
        ReflectionTestUtils.setField(service, "candidateProjectionEnabled", true);
    }

    @AfterAll
    static void writeReport() throws Exception {
        REPORT.put("suite", "D8SqlVoConsistencyDiagnosticTest");
        REPORT.put("executedAt", Instant.now().toString());
        REPORT.put("scenarios", SCENARIOS);
        REPORT.put("confirmedDeviations", DEVIATIONS);
        REPORT.put("minimalFixRecommendation", List.of(
                Map.of(
                        "file", "observability/backend/src/main/java/com/observability/repository/SpanBusinessCandidate.java",
                        "change", "Add `AND s2.system_key = spans.system_key` to `UNIQUE_ROOT_SQL` so unrelated foreign domains with the same trace_id cannot hide a valid same-domain trusted entry root."
                ),
                Map.of(
                        "file", "observability/backend/src/main/java/com/observability/repository/SpanBusinessCandidate.java",
                        "change", "Tighten `TRUSTED_ENTRY_ROOT_SQL` (and/or reconcile in SQL) for legacy NULL rows and `SpanCandidateBackfill.runBatch`: require session key, turn key, valid UUID shape for execution id, and avoid promoting invalid NULL rows to `business_candidate_v1=TRUE`. Note: JSON duplicate-key / cross-alias conflict / receipt consistency cannot be expressed safely with LIKE alone."
                ),
                Map.of(
                        "file", "observability/backend/src/main/java/com/observability/repository/SpanCandidateBackfill.java",
                        "change", "Have `runBatch` classify `workflow.input` trusted-root candidates using `parseTrustedEntryRoot` (in addition to `LEGACY_SQL` for non-trusted-root spans) instead of pure `LEGACY_SQL`, so legacy NULL rows missing turn/session or with conflicting aliases are NOT promoted to `business_candidate_v1=TRUE`."
                ),
                Map.of(
                        "file", "observability/backend/src/main/java/com/observability/service/TraceQueryService.java",
                        "change", "In `listTracesPageBySql`, batch-load `SessionFactEvent` receipts (`findByTraceIdInAndSystemKey`) and cache `SystemDirectory` lookup once per page instead of issuing 3 SQL queries per trusted-root trace (`obs_system`, `obs_system_producer`, `session_fact_events`). For SQL-vs-VO exact `totalElements` and non-short pages when post-ingest receipts conflict or legacy NULL rows fail strict JSON validation, either filter conflicting/invalid trusted roots via a shared SQL/receipt join or project conflict state (or scan/buffer safely within D8 boundary without using current-page length as totalElements)."
                ),
                Map.of(
                        "file", "observability/backend/src/main/java/com/observability/session/SessionFactEventRepository.java",
                        "change", "Add batch lookup `findByTraceIdInAndSystemKey(Collection<String> traceIds, String systemKey)` to eliminate per-trace N+1 receipt queries on list pages."
                )
        ));

        Path out = Path.of(REPORT_PATH);
        Files.createDirectories(out.getParent());
        ObjectMapper pretty = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        pretty.writeValue(out.toFile(), REPORT);
    }

    @Test
    @Order(1)
    void s01_and_s02_validTrustedRootsWithoutAndWithConsistentReceipt() {
        String t1 = "t01-valid-no-receipt";
        String t2 = "t02-valid-with-receipt";
        insertRawSpan(t1, "s01", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(10), validAttrs(EXEC_1, "sess-1", "turn-1", "req-1"), true);
        insertRawSpan(t2, "s02", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "OK",
                T0.plusSeconds(20), validAttrs(EXEC_2, "sess-2", "turn-2", "req-2"), true);
        insertReceipt("ev-s02", PROD_BANK, SYS_BANK, "sess-2", "turn-2", 1L, t2,
                "{\"input_execution_id\":\"" + EXEC_2 + "\",\"request_id\":\"req-2\"}");

        SystemQueryScope scope = new SystemQueryScope(SYS_BANK, Set.of(SYS_BANK));

        Map<String, Object> proj = listDefault(scope, true, 0, 10);
        Map<String, Object> leg = listDefault(scope, false, 0, 10);
        Map<String, Object> exact1 = listExact(scope, t1);
        Map<String, Object> exact2 = listExact(scope, t2);

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", "S1_S2_valid_trusted_roots");
        s.put("expectedIds", List.of(t2, t1));
        s.put("projectionDefaultTotal", proj.get("totalElements"));
        s.put("projectionDefaultIds", idsOf(proj));
        s.put("legacyDefaultTotal", leg.get("totalElements"));
        s.put("legacyDefaultIds", idsOf(leg));
        s.put("exact1Ids", idsOf(exact1));
        s.put("exact2Ids", idsOf(exact2));
        s.put("pass", idsOf(proj).equals(List.of(t2, t1))
                && idsOf(leg).equals(List.of(t2, t1))
                && Integer.valueOf(2).equals(proj.get("totalElements"))
                && Integer.valueOf(2).equals(leg.get("totalElements"))
                && idsOf(exact1).equals(List.of(t1))
                && idsOf(exact2).equals(List.of(t2)));
        SCENARIOS.add(s);

        assertThat(proj.get("totalElements")).isEqualTo(2);
        assertThat(idsOf(proj)).containsExactly(t2, t1);
        assertThat(leg.get("totalElements")).isEqualTo(2);
        assertThat(idsOf(leg)).containsExactly(t2, t1);
        assertThat(idsOf(exact1)).containsExactly(t1);
        assertThat(idsOf(exact2)).containsExactly(t2);
    }

    @Test
    @Order(2)
    void s03_legacyNullInvalidExecutionGroupRowsInflateSqlTotalAndBackfillWrongly() throws Exception {
        String tValid = "t03-valid-control";
        String tMissTurn = "t03a-null-missing-turn";
        String tMissSess = "t03b-null-missing-session";
        String tConfSess = "t03c-null-conflict-session";
        String tBadUuid = "t03d-null-bad-exec-uuid";

        insertRawSpan(tValid, "s-v", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(10), validAttrs(EXEC_3, "sess-3", "turn-3", "req-3"), true);
        insertRawSpan(tMissTurn, "s-mt", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(50), "{\"bank.input.execution.id\":\"" + EXEC_4 + "\","
                        + "\"bank.input.execution.version\":\"1\","
                        + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                        + "\"session.id\":\"sess-4\"}", null);
        insertRawSpan(tMissSess, "s-ms", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(40), "{\"bank.input.execution.id\":\"" + EXEC_5 + "\","
                        + "\"bank.input.execution.version\":\"1\","
                        + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                        + "\"input.turn.id\":\"turn-5\"}", null);
        insertRawSpan(tConfSess, "s-cs", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(30), "{\"bank.input.execution.id\":\"" + EXEC_6 + "\","
                        + "\"bank.input.execution.version\":\"1\","
                        + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                        + "\"session.id\":\"sess-a\",\"session_id\":\"sess-b\",\"input.turn.id\":\"turn-6\"}", null);
        insertRawSpan(tBadUuid, "s-bu", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(20), "{\"bank.input.execution.id\":\"not-a-uuid\","
                        + "\"bank.input.execution.version\":\"1\","
                        + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                        + "\"session.id\":\"sess-7\",\"input.turn.id\":\"turn-7\"}", null);

        SystemQueryScope scope = new SystemQueryScope(SYS_BANK, Set.of(SYS_BANK));
        List<Object[]> rawProjSql = spanRepository.findBusinessTracePageSince(Instant.EPOCH, 10, 0, List.of(SYS_BANK));
        List<Object[]> rawLegSql = spanRepository.findBusinessTracePageSinceLegacy(Instant.EPOCH, 10, 0, List.of(SYS_BANK));
        Map<String, Object> projPage0Size2 = listDefault(scope, true, 0, 2);
        Map<String, Object> projPage0Size10 = listDefault(scope, true, 0, 10);
        Map<String, Object> legPage0Size10 = listDefault(scope, false, 0, 10);
        Map<String, Object> exactMissTurn = listExact(scope, tMissTurn);
        Map<String, Object> exactConfSess = listExact(scope, tConfSess);
        Map<String, Object> exactBadUuid = listExact(scope, tBadUuid);

        // Also check what SpanCandidateBackfill.runBatch writes to business_candidate_v1 for these invalid NULL rows
        Map<String, Boolean> backfilledFlags = new LinkedHashMap<>();
        long maxId = jdbc.queryForObject("SELECT MAX(id) FROM spans", Long.class);
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            SpanCandidateBackfill.Batch batch = SpanCandidateBackfill.runBatch(conn, 0, maxId, 100);
            conn.commit();
            jdbc.query("SELECT trace_id, business_candidate_v1 FROM spans ORDER BY id", rs -> {
                backfilledFlags.put(rs.getString(1), (Boolean) rs.getObject(2));
            });
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("id", "S3_legacy_null_invalid_execution_group");
            s.put("expectedValidCount", 1);
            s.put("expectedValidIds", List.of(tValid));
            s.put("rawProjectedSqlIds", rawProjSql.stream().map(r -> (String) r[0]).toList());
            s.put("rawProjectedSqlTotal", rawProjSql.isEmpty() ? 0 : ((Number) rawProjSql.get(0)[1]).longValue());
            s.put("rawLegacySqlIds", rawLegSql.stream().map(r -> (String) r[0]).toList());
            s.put("rawLegacySqlTotal", rawLegSql.isEmpty() ? 0 : ((Number) rawLegSql.get(0)[1]).longValue());
            s.put("projPage0Size2Total", projPage0Size2.get("totalElements"));
            s.put("projPage0Size2Ids", idsOf(projPage0Size2));
            s.put("projPage0Size10Total", projPage0Size10.get("totalElements"));
            s.put("projPage0Size10Ids", idsOf(projPage0Size10));
            s.put("legPage0Size10Total", legPage0Size10.get("totalElements"));
            s.put("legPage0Size10Ids", idsOf(legPage0Size10));
            s.put("exactMissTurnTotal", exactMissTurn.get("totalElements"));
            s.put("exactConfSessTotal", exactConfSess.get("totalElements"));
            s.put("exactBadUuidTotal", exactBadUuid.get("totalElements"));
            s.put("backfillRunBatchScanned", batch.scanned());
            s.put("backfillRunBatchUpdated", batch.updated());
            s.put("flagsAfterRunBatch", backfilledFlags);
            boolean deviated = !Integer.valueOf(1).equals(projPage0Size10.get("totalElements"))
                    || !Integer.valueOf(1).equals(legPage0Size10.get("totalElements"))
                    || idsOf(projPage0Size2).isEmpty();
            s.put("pass", !deviated);
            SCENARIOS.add(s);

            if (deviated) {
                DEVIATIONS.add(Map.of(
                        "code", "D8_DEV_01_LEGACY_NULL_SQL_LOOSER_THAN_VO",
                        "severity", "HIGH",
                        "files", List.of(
                                "SpanBusinessCandidate.java:28-34",
                                "SpanCandidateBackfill.java:25-30",
                                "TraceQueryService.java:260-292"),
                        "summary", "TRUSTED_ENTRY_ROOT_SQL matches legacy NULL workflow.input rows missing input.turn.id, missing session.id, with conflicting session.id/session_id, or with non-UUID execution id. SQL COUNT(*) OVER() reports totalElements="
                                + projPage0Size10.get("totalElements") + " (expected 1), page 0 with size=2 returns "
                                + idsOf(projPage0Size2).size() + " items (empty short page while valid item sits on page 2!), and SpanCandidateBackfill.runBatch permanently sets business_candidate_v1=TRUE on all 4 invalid rows."
                ));
            }
        }

        assertThat(projPage0Size10.get("totalElements"))
                .as("SQL totalElements must match valid VO count (1), not include invalid legacy NULL rows")
                .isEqualTo(1);
        assertThat(legPage0Size10.get("totalElements")).isEqualTo(1);
        assertThat(idsOf(projPage0Size2)).containsExactly(tValid);
    }

    @Test
    @Order(3)
    void s04_projectedTrueWithLaterConflictingReceiptInflatesTotalAndCausesShortPage() {
        String tValid = "t04-valid-tail";
        String tConfSess = "t04a-true-conflict-session";
        String tConfTurn = "t04b-true-conflict-turn";
        String tConfExec = "t04c-true-conflict-exec-id";
        String tConfProd = "t04d-true-conflict-producer";

        insertRawSpan(tConfSess, "s-cs", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(50), validAttrs(EXEC_7, "sess-7", "turn-7", "req-7"), true);
        insertReceipt("ev-cs", PROD_BANK, SYS_BANK, "DIFFERENT-SESSION", "turn-7", 1L, tConfSess,
                "{\"input_execution_id\":\"" + EXEC_7 + "\"}");

        insertRawSpan(tConfTurn, "s-ct", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(40), validAttrs(EXEC_8, "sess-8", "turn-8", "req-8"), true);
        insertReceipt("ev-ct", PROD_BANK, SYS_BANK, "sess-8", "DIFFERENT-TURN", 1L, tConfTurn,
                "{\"input_execution_id\":\"" + EXEC_8 + "\"}");

        insertRawSpan(tConfExec, "s-ce", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(30), validAttrs(EXEC_9, "sess-9", "turn-9", "req-9"), true);
        insertReceipt("ev-ce", PROD_BANK, SYS_BANK, "sess-9", "turn-9", 1L, tConfExec,
                "{\"input_execution_id\":\"" + EXEC_10 + "\"}");

        insertRawSpan(tConfProd, "s-cp", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(20), validAttrs(EXEC_11, "sess-11", "turn-11", "req-11"), true);
        insertReceipt("ev-cp", "forged-producer", SYS_BANK, "sess-11", "turn-11", 1L, tConfProd,
                "{\"input_execution_id\":\"" + EXEC_11 + "\"}");

        insertRawSpan(tValid, "s-ok", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "OK",
                T0.plusSeconds(10), validAttrs(EXEC_12, "sess-12", "turn-12", "req-12"), true);

        SystemQueryScope scope = new SystemQueryScope(SYS_BANK, Set.of(SYS_BANK));
        Map<String, Object> projP0 = listDefault(scope, true, 0, 2);
        Map<String, Object> projP1 = listDefault(scope, true, 1, 2);
        Map<String, Object> projP2 = listDefault(scope, true, 2, 2);
        Map<String, Object> legAll = listDefault(scope, false, 0, 10);

        Map<String, Object> exactConfSess = listExact(scope, tConfSess);
        Map<String, Object> exactConfTurn = listExact(scope, tConfTurn);
        Map<String, Object> exactConfExec = listExact(scope, tConfExec);
        Map<String, Object> exactConfProd = listExact(scope, tConfProd);
        Map<String, Object> exactValid = listExact(scope, tValid);

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", "S4_projected_true_conflicting_receipts");
        s.put("expectedValidCount", 1);
        s.put("expectedValidIds", List.of(tValid));
        s.put("projPage0Size2", Map.of("total", projP0.get("totalElements"), "totalPages", projP0.get("totalPages"), "ids", idsOf(projP0)));
        s.put("projPage1Size2", Map.of("total", projP1.get("totalElements"), "totalPages", projP1.get("totalPages"), "ids", idsOf(projP1)));
        s.put("projPage2Size2", Map.of("total", projP2.get("totalElements"), "totalPages", projP2.get("totalPages"), "ids", idsOf(projP2)));
        s.put("legAll", Map.of("total", legAll.get("totalElements"), "ids", idsOf(legAll)));
        s.put("exactTotals", Map.of(
                tConfSess, exactConfSess.get("totalElements"),
                tConfTurn, exactConfTurn.get("totalElements"),
                tConfExec, exactConfExec.get("totalElements"),
                tConfProd, exactConfProd.get("totalElements"),
                tValid, exactValid.get("totalElements")
        ));
        boolean deviated = !Integer.valueOf(1).equals(projP0.get("totalElements"))
                || !idsOf(projP0).equals(List.of(tValid));
        s.put("pass", !deviated);
        SCENARIOS.add(s);

        if (deviated) {
            DEVIATIONS.add(Map.of(
                    "code", "D8_DEV_02_CONFLICTING_RECEIPT_NOT_EXCLUDED_BY_SQL",
                    "severity", "HIGH",
                    "files", List.of(
                            "SpanBusinessCandidate.java:46-50",
                            "TraceQueryService.java:260-292",
                            "TraceQueryService.java:2589-2615"),
                    "summary", "Projected TRUE rows (and legacy SQL rows) do not check session_fact_events receipt conflicts. When conflicting receipts (sessionId/turnId/input_execution_id/producer) arrive later, SQL COUNT(*) OVER() reports totalElements="
                            + projP0.get("totalElements") + " (expected 1), page 0 and page 1 return empty content while the single valid trace is stranded on page 2! Exact-ID rejects all 4 conflicted traces (0)."
            ));
        }

        assertThat(projP0.get("totalElements")).isEqualTo(1);
        assertThat(idsOf(projP0)).containsExactly(tValid);
        assertThat(legAll.get("totalElements")).isEqualTo(1);
    }

    @Test
    @Order(4)
    void s05_legacyFalseUpgradeAndRollbackBehavior() throws Exception {
        String tValidFalse = "t05-legacy-false-valid";
        String tInvalidFalse = "t05-legacy-false-missing-turn";
        String tChildFalse = "t05-legacy-false-child";
        String tNoiseFalse = "t05-legacy-false-noise";

        insertRawSpan(tValidFalse, "s-vf", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(40), validAttrs(EXEC_13, "sess-13", "turn-13", "req-13"), false);
        insertRawSpan(tInvalidFalse, "s-if", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(30), "{\"bank.input.execution.id\":\"" + EXEC_14 + "\","
                        + "\"bank.input.execution.version\":\"1\","
                        + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                        + "\"session.id\":\"sess-14\"}", false);
        insertRawSpan(tChildFalse, "s-cf", "parent-01", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(20), validAttrs(EXEC_13, "sess-13", "turn-13", "req-13"), false);
        insertRawSpan(tNoiseFalse, "s-nf", "", SYS_BANK, PROD_BANK, "HTTP POST /api/chat", "SERVER", "ERROR",
                T0.plusSeconds(10), "{\"ai.span.kind\":\"HTTP\"}", false);

        SystemQueryScope scope = new SystemQueryScope(SYS_BANK, Set.of(SYS_BANK));
        Map<String, Object> beforeProj = listDefault(scope, true, 0, 10);
        Map<String, Object> beforeLeg = listDefault(scope, false, 0, 10);
        Map<String, Object> beforeExact = listExact(scope, tValidFalse);

        long maxId = jdbc.queryForObject("SELECT MAX(id) FROM spans", Long.class);
        SpanCandidateBackfill.Batch upgrade;
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            upgrade = SpanCandidateBackfill.runTrustedRootUpgradeBatch(conn, 0, maxId, 100);
            conn.commit();
        }
        Map<String, Boolean> flagsAfter = new LinkedHashMap<>();
        jdbc.query("SELECT trace_id, business_candidate_v1 FROM spans ORDER BY id", rs -> {
            flagsAfter.put(rs.getString(1), (Boolean) rs.getObject(2));
        });

        Map<String, Object> afterProj = listDefault(scope, true, 0, 10);
        Map<String, Object> afterLeg = listDefault(scope, false, 0, 10);
        Map<String, Object> afterExact = listExact(scope, tValidFalse);

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", "S5_legacy_false_upgrade_and_rollback");
        s.put("beforeUpgradeProjection", Map.of("total", beforeProj.get("totalElements"), "ids", idsOf(beforeProj)));
        s.put("beforeUpgradeLegacyRollback", Map.of("total", beforeLeg.get("totalElements"), "ids", idsOf(beforeLeg)));
        s.put("beforeUpgradeExactValid", idsOf(beforeExact));
        s.put("upgradeBatch", Map.of("scanned", upgrade.scanned(), "updated", upgrade.updated()));
        s.put("flagsAfterUpgrade", flagsAfter);
        s.put("afterUpgradeProjection", Map.of("total", afterProj.get("totalElements"), "ids", idsOf(afterProj)));
        s.put("afterUpgradeLegacyRollback", Map.of("total", afterLeg.get("totalElements"), "ids", idsOf(afterLeg)));
        s.put("afterUpgradeExactValid", idsOf(afterExact));

        boolean rollbackDeviation = !Integer.valueOf(1).equals(afterLeg.get("totalElements"));
        s.put("pass", Integer.valueOf(0).equals(beforeProj.get("totalElements"))
                && idsOf(afterProj).equals(List.of(tValidFalse))
                && Integer.valueOf(1).equals(afterProj.get("totalElements"))
                && Integer.valueOf(1).equals(afterLeg.get("totalElements"))
                && Boolean.TRUE.equals(flagsAfter.get(tValidFalse))
                && Boolean.FALSE.equals(flagsAfter.get(tInvalidFalse))
                && Boolean.FALSE.equals(flagsAfter.get(tChildFalse))
                && Boolean.FALSE.equals(flagsAfter.get(tNoiseFalse)));
        SCENARIOS.add(s);

        if (rollbackDeviation) {
            DEVIATIONS.add(Map.of(
                    "code", "D8_DEV_03_LEGACY_ROLLBACK_COUNTS_INVALID_FALSE_MISSING_TURN",
                    "severity", "HIGH",
                    "files", List.of("SpanBusinessCandidate.java:28-34", "SpanBusinessCandidate.java:43-44"),
                    "summary", "runTrustedRootUpgradeBatch properly upgraded ONLY t05_legacy_false_valid (TRUE) and kept t05_legacy_false_missing_turn FALSE, so projection mode after upgrade is exact (1). However, legacy rollback mode (candidateProjectionEnabled=false) re-evaluates TRUSTED_ENTRY_ROOT_SQL and counts t05_legacy_false_missing_turn, inflating totalElements from 1 to "
                            + afterLeg.get("totalElements") + "."
            ));
        }

        assertThat(flagsAfter.get(tValidFalse)).isTrue();
        assertThat(flagsAfter.get(tInvalidFalse)).isFalse();
        assertThat(flagsAfter.get(tChildFalse)).isFalse();
        assertThat(flagsAfter.get(tNoiseFalse)).isFalse();
        assertThat(afterProj.get("totalElements")).isEqualTo(1);
        assertThat(idsOf(afterProj)).containsExactly(tValidFalse);
        assertThat(afterLeg.get("totalElements"))
                .as("Legacy rollback SQL totalElements must match valid count (1)")
                .isEqualTo(1);
    }

    @Test
    @Order(5)
    void s06_crossDomainSameTraceIdForeignRootWronglyHidesValidDomainRoot() {
        String tShared = "t06-shared-trace-foreign-root";
        String tSharedChild = "t06-shared-trace-foreign-child";

        // Valid bank root + unrelated foreign-domain ROOT span sharing the same trace_id
        insertRawSpan(tShared, "bank-root-1", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(20), validAttrs(EXEC_1, "sess-6a", "turn-6a", "req-6a"), true);
        insertRawSpan(tShared, "other-root-1", "", SYS_OTHER, PROD_OTHER, "foreign.entry", "SERVER", "OK",
                T0.plusSeconds(21), "{}", false);

        // Control: valid bank root + unrelated foreign-domain CHILD span sharing the same trace_id
        insertRawSpan(tSharedChild, "bank-root-2", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(10), validAttrs(EXEC_2, "sess-6b", "turn-6b", "req-6b"), true);
        insertRawSpan(tSharedChild, "other-child-2", "other-parent", SYS_OTHER, PROD_OTHER, "foreign.child", "INTERNAL", "OK",
                T0.plusSeconds(11), "{}", false);

        SystemQueryScope bankOnly = new SystemQueryScope(SYS_BANK, Set.of(SYS_BANK));
        SystemQueryScope bothDomains = new SystemQueryScope(null, Set.of(SYS_BANK, SYS_OTHER));

        Map<String, Object> projBankOnly = listDefault(bankOnly, true, 0, 10);
        Map<String, Object> legBankOnly = listDefault(bankOnly, false, 0, 10);
        Map<String, Object> exactSharedBankOnly = listExact(bankOnly, tShared);
        Map<String, Object> exactChildBankOnly = listExact(bankOnly, tSharedChild);
        Map<String, Object> projBothDomains = listDefault(bothDomains, true, 0, 10);
        Map<String, Object> exactSharedBothDomains = listExact(bothDomains, tShared);

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", "S6_cross_domain_same_trace_id");
        s.put("bankOnlyScope", Map.of(
                "expectedVisibleIds", List.of(tShared, tSharedChild),
                "projDefaultTotal", projBankOnly.get("totalElements"),
                "projDefaultIds", idsOf(projBankOnly),
                "legDefaultTotal", legBankOnly.get("totalElements"),
                "legDefaultIds", idsOf(legBankOnly),
                "exactSharedIds", idsOf(exactSharedBankOnly),
                "exactSharedTotal", exactSharedBankOnly.get("totalElements"),
                "exactChildIds", idsOf(exactChildBankOnly)
        ));
        s.put("bothDomainsScope", Map.of(
                "projDefaultTotal", projBothDomains.get("totalElements"),
                "projDefaultIds", idsOf(projBothDomains),
                "exactSharedTotal", exactSharedBothDomains.get("totalElements"),
                "exactSharedIds", idsOf(exactSharedBothDomains)
        ));
        boolean deviated = !idsOf(projBankOnly).contains(tShared) || !idsOf(legBankOnly).contains(tShared);
        s.put("pass", !deviated);
        SCENARIOS.add(s);

        if (deviated) {
            DEVIATIONS.add(Map.of(
                    "code", "D8_DEV_04_UNIQUE_ROOT_SQL_CROSS_DOMAIN_INTERFERENCE",
                    "severity", "HIGH",
                    "files", List.of("SpanBusinessCandidate.java:25-27"),
                    "summary", "UNIQUE_ROOT_SQL checks `s2.trace_id = spans.trace_id AND s2.span_id <> spans.span_id` WITHOUT `AND s2.system_key = spans.system_key`. An unrelated domain's root span with the same trace_id hides mobile-bank-jiuwen-java's valid root from default list (projection & legacy both return "
                            + idsOf(projBankOnly) + ", total=" + projBankOnly.get("totalElements")
                            + "), while exact-ID query for the same bank-only caller strips the foreign span via onlyReadableSpans and returns "
                            + idsOf(exactSharedBankOnly) + " (total=" + exactSharedBankOnly.get("totalElements") + ")."
            ));
        }

        assertThat(idsOf(exactSharedBankOnly)).containsExactly(tShared);
        assertThat(idsOf(projBankOnly))
                .as("Default projected list must agree with exact-ID list for bank-only caller on cross-domain shared trace_id")
                .containsExactly(tShared, tSharedChild);
        assertThat(idsOf(legBankOnly)).containsExactly(tShared, tSharedChild);
    }

    @Test
    @Order(6)
    void s07_multiPagePaginationConsistencyAcrossProjectionAndLegacyRollback() {
        // 5 valid items (expected exact set in DESC order)
        String v1 = "t07-v1-valid-with-receipt";
        String v2 = "t07-v2-valid-no-receipt";
        String v3 = "t07-v3-valid-shared-foreign-root";
        String v4 = "t07-v4-valid-legacy-null";
        String v5 = "t07-v5-valid-with-other-biz";

        // 2 invalid rows that SQL currently leaks into COUNT(*) OVER() / pages
        String badNull = "t07-bad-null-missing-turn";
        String badConflict = "t07-bad-true-conflicting-receipt";

        // Negative controls that must be excluded everywhere
        String negHttp200 = "t07-neg-http200";
        String negHttp503 = "t07-neg-http503";
        String negOutbox = "t07-neg-outbox";
        String negForgedOp = "t07-neg-forged-op";
        String negSameDomainMultiRoot = "t07-neg-multi-root";

        insertRawSpan(v1, "s-v1", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "OK",
                T0.plusSeconds(100), validAttrs(EXEC_1, "s1", "u1", "r1"), true);
        insertReceipt("ev-p1", PROD_BANK, SYS_BANK, "s1", "u1", 1L, v1, "{\"input_execution_id\":\"" + EXEC_1 + "\"}");

        insertRawSpan(badNull, "s-bn", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(90), "{\"bank.input.execution.id\":\"" + EXEC_2 + "\","
                        + "\"bank.input.execution.version\":\"1\","
                        + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                        + "\"session.id\":\"s2\"}", null);

        insertRawSpan(v2, "s-v2", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(80), validAttrs(EXEC_3, "s3", "u3", "r3"), true);

        insertRawSpan(badConflict, "s-bc", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(70), validAttrs(EXEC_4, "s4", "u4", "r4"), true);
        insertReceipt("ev-p2", PROD_BANK, SYS_BANK, "WRONG-SESS", "u4", 1L, badConflict, "{}");

        insertRawSpan(v3, "s-v3", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(60), validAttrs(EXEC_5, "s5", "u5", "r5"), true);
        insertRawSpan(v3, "s-v3-other", "", SYS_OTHER, PROD_OTHER, "foreign.root", "SERVER", "OK",
                T0.plusSeconds(61), "{}", false);

        insertRawSpan(v4, "s-v4", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(50), validAttrs(EXEC_6, "s6", "u6", "r6"), null);

        insertRawSpan(v5, "s-v5", "", SYS_BANK, PROD_BANK, "L0-DomainRouter", "INTERNAL", "OK",
                T0.plusSeconds(40), "{\"session.id\":\"s7\"}", true);

        insertRawSpan(negHttp200, "s-n1", "", SYS_BANK, PROD_BANK, "HTTP POST /api/chat", "SERVER", "OK",
                T0.plusSeconds(35), "{\"ai.span.kind\":\"HTTP\",\"http.response.status_code\":\"200\"}", false);
        insertRawSpan(negHttp503, "s-n2", "", SYS_BANK, PROD_BANK, "HTTP POST /api/chat", "SERVER", "ERROR",
                T0.plusSeconds(34), "{\"ai.span.kind\":\"HTTP\",\"http.response.status_code\":\"503\"}", false);
        insertRawSpan(negOutbox, "s-n3", "", SYS_BANK, "SessionOutboxDispatcher", "SessionOutboxDispatcher.dispatchOnce", "INTERNAL", "OK",
                T0.plusSeconds(33), "{}", false);
        insertRawSpan(negForgedOp, "s-n4", "", SYS_BANK, PROD_BANK, "HTTP POST /api/jiuwen/workflow-bank/chat", "SERVER", "ERROR",
                T0.plusSeconds(32), validAttrs(EXEC_7, "s7", "u7", "r7"), false);
        insertRawSpan(negSameDomainMultiRoot, "s-mr1", "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                T0.plusSeconds(31), validAttrs(EXEC_8, "s8", "u8", "r8"), true);
        insertRawSpan(negSameDomainMultiRoot, "s-mr2", "", SYS_BANK, PROD_BANK, "workflow.other", "INTERNAL", "OK",
                T0.plusSeconds(31), "{}", false);

        SystemQueryScope scope = new SystemQueryScope(SYS_BANK, Set.of(SYS_BANK));
        List<String> expectedOrder = List.of(v1, v2, v3, v4, v5);

        // Verify exact-ID oracle for every trace
        Map<String, Integer> exactTotals = new LinkedHashMap<>();
        for (String tid : List.of(v1, v2, v3, v4, v5, badNull, badConflict,
                negHttp200, negHttp503, negOutbox, negForgedOp, negSameDomainMultiRoot)) {
            exactTotals.put(tid, (Integer) listExact(scope, tid).get("totalElements"));
        }

        Map<String, Object> projRun = paginateAll(scope, true, 2, 3, 5);
        Map<String, Object> legRun = paginateAll(scope, false, 2, 3, 5);

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", "S7_multi_page_pagination_size2");
        s.put("expectedValidOrder", expectedOrder);
        s.put("exactIdOracleTotals", exactTotals);
        s.put("projectionMode", projRun);
        s.put("legacyRollbackMode", legRun);
        boolean pass = expectedOrder.equals(projRun.get("unionIds"))
                && expectedOrder.equals(legRun.get("unionIds"))
                && Integer.valueOf(5).equals(projRun.get("page0Total"))
                && Integer.valueOf(5).equals(legRun.get("page0Total"))
                && Integer.valueOf(2).equals(projRun.get("page0Size"))
                && Integer.valueOf(2).equals(projRun.get("page1Size"))
                && Integer.valueOf(1).equals(projRun.get("page2Size"))
                && Integer.valueOf(0).equals(projRun.get("oobPage5Size"))
                && Integer.valueOf(5).equals(projRun.get("oobPage5Total"));
        s.put("pass", pass);
        SCENARIOS.add(s);

        assertThat(projRun.get("page0Total")).isEqualTo(5);
        assertThat(projRun.get("unionIds")).isEqualTo(expectedOrder);
        assertThat(projRun.get("page0Size")).isEqualTo(2);
        assertThat(projRun.get("page1Size")).isEqualTo(2);
        assertThat(projRun.get("page2Size")).isEqualTo(1);
        assertThat(legRun.get("page0Total")).isEqualTo(5);
        assertThat(legRun.get("unionIds")).isEqualTo(expectedOrder);
    }

    @Test
    @Order(7)
    void s08_readBudgetAndPerTraceNPlusOneSqlQueryCount() {
        for (int i = 0; i < 6; i++) {
            String exec = String.format("22222222-2222-4222-8222-2222222222%02d", i);
            insertRawSpan("t08-tr-" + i, "s08-" + i, "", SYS_BANK, PROD_BANK, "workflow.input", "INTERNAL", "ERROR",
                    T0.plusSeconds(10 + i), validAttrs(exec, "sess-" + i, "turn-" + i, "req-" + i), true);
        }
        SystemQueryScope scope = new SystemQueryScope(SYS_BANK, Set.of(SYS_BANK));

        SqlRecorder.reset();
        Map<String, Object> pageSize2 = listDefault(scope, true, 0, 2);
        List<String> sqlSize2 = SqlRecorder.stop();

        SqlRecorder.reset();
        Map<String, Object> pageSize6 = listDefault(scope, true, 0, 6);
        List<String> sqlSize6 = SqlRecorder.stop();

        long receiptQueries2 = countMatching(sqlSize2, "session_fact_events");
        long receiptQueries6 = countMatching(sqlSize6, "session_fact_events");
        long obsSysQueries2 = countMatching(sqlSize2, "obs_system ");
        long obsSysQueries6 = countMatching(sqlSize6, "obs_system ");
        long obsProdQueries2 = countMatching(sqlSize2, "obs_system_producer");
        long obsProdQueries6 = countMatching(sqlSize6, "obs_system_producer");

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", "S8_read_budget_sql_query_count");
        s.put("pageSize2", Map.of(
                "returned", idsOf(pageSize2).size(),
                "totalSqlStatements", sqlSize2.size(),
                "sessionFactEventQueries", receiptQueries2,
                "obsSystemQueries", obsSysQueries2,
                "obsSystemProducerQueries", obsProdQueries2
        ));
        s.put("pageSize6", Map.of(
                "returned", idsOf(pageSize6).size(),
                "totalSqlStatements", sqlSize6.size(),
                "sessionFactEventQueries", receiptQueries6,
                "obsSystemQueries", obsSysQueries6,
                "obsSystemProducerQueries", obsProdQueries6
        ));
        s.put("exactIdNotice", "Note: TraceQueryService.sanitizeTraceIdQuery strips underscores, so synthetic trace IDs use hyphens ([A-Za-z0-9-]) to match real hex/UUID trace IDs.");
        s.put("rawSqlSamplePageSize2", sqlSize2);
        boolean nPlusOne = receiptQueries6 > 1 || obsSysQueries6 > 1 || obsProdQueries6 > 1;
        s.put("nPlusOneDetected", nPlusOne);
        s.put("pass", !nPlusOne);
        SCENARIOS.add(s);

        if (nPlusOne) {
            DEVIATIONS.add(Map.of(
                    "code", "D8_DEV_05_PER_TRACE_N_PLUS_ONE_IN_RESOLVE_TRUSTED_ROOT",
                    "severity", "MEDIUM",
                    "files", List.of("TraceQueryService.java:2556-2591", "TraceQueryService.java:402-425"),
                    "summary", "resolveTrustedBusinessEntryRoot + trustedSessionIdentity execute 5 SQL queries per trusted-root trace on the page (1 obs_system, 3 obs_system_producer, 1 session_fact_events). For page size=2: "
                            + sqlSize2.size() + " SQL statements (" + receiptQueries2 + " receipt, " + obsSysQueries2 + " obs_system, " + obsProdQueries2 + " obs_system_producer). For page size=6: "
                            + sqlSize6.size() + " SQL statements (" + receiptQueries6 + " receipt, " + obsSysQueries6 + " obs_system, " + obsProdQueries6 + " obs_system_producer)."
            ));
        }

        assertThat(receiptQueries6)
                .as("Receipts for a page should be batch-loaded in <=1 query, not N+1 per trace")
                .isLessThanOrEqualTo(1);
    }

    private Map<String, Object> paginateAll(SystemQueryScope scope, boolean projection, int size, int pages, int oobPage) {
        List<Map<String, Object>> pageSummaries = new ArrayList<>();
        Set<String> union = new LinkedHashSet<>();
        int duplicates = 0;
        for (int p = 0; p < pages; p++) {
            Map<String, Object> res = listDefault(scope, projection, p, size);
            List<String> ids = idsOf(res);
            for (String id : ids) {
                if (!union.add(id)) duplicates++;
            }
            pageSummaries.add(Map.of(
                    "page", p,
                    "totalElements", res.get("totalElements"),
                    "totalPages", res.get("totalPages"),
                    "size", ids.size(),
                    "ids", ids
            ));
        }
        Map<String, Object> oob = listDefault(scope, projection, oobPage, size);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pages", pageSummaries);
        out.put("page0Total", pageSummaries.get(0).get("totalElements"));
        out.put("page0Size", pageSummaries.get(0).get("size"));
        out.put("page1Size", pageSummaries.get(1).get("size"));
        out.put("page2Size", pageSummaries.get(2).get("size"));
        out.put("unionIds", new ArrayList<>(union));
        out.put("duplicates", duplicates);
        out.put("oobPage5Size", idsOf(oob).size());
        out.put("oobPage5Total", oob.get("totalElements"));
        return out;
    }

    private Map<String, Object> listDefault(SystemQueryScope scope, boolean projection, int page, int size) {
        ReflectionTestUtils.setField(service, "candidateProjectionEnabled", projection);
        return service.listTracesPaginated(null, null, null, null, null, null, null, 500, page, size, scope);
    }

    private Map<String, Object> listExact(SystemQueryScope scope, String traceId) {
        return service.listTracesPaginated(null, null, null, null, null, traceId, null, 50, 0, 10, scope);
    }

    @SuppressWarnings("unchecked")
    private List<String> idsOf(Map<String, Object> envelope) {
        List<TraceListVO> content = (List<TraceListVO>) envelope.get("content");
        if (content == null) return List.of();
        return content.stream().map(TraceListVO::getTraceId).toList();
    }

    private long countMatching(List<String> sqls, String token) {
        return sqls.stream().filter(s -> s.toLowerCase().contains(token.toLowerCase())).count();
    }

    private void insertRawSpan(String traceId, String spanId, String parentSpanId,
                               String systemKey, String serviceName, String op,
                               String kind, String status, Instant start,
                               String attrs, Boolean candidateFlag) {
        jdbc.update("INSERT INTO spans(trace_id, span_id, parent_span_id, system_key, service_name, "
                        + "operation_name, kind, status_code, start_time, end_time, duration_ms, attributes, business_candidate_v1) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                traceId, spanId, parentSpanId, systemKey, serviceName,
                op, kind, status, Timestamp.from(start), Timestamp.from(start.plusMillis(100)),
                100L, attrs, candidateFlag);
    }

    private void insertReceipt(String eventId, String producer, String systemKey,
                               String sessionId, String turnId, long seq,
                               String traceId, String safeProjectionJson) {
        SessionEventIngestRequest req = new SessionEventIngestRequest(
                "1.1", eventId, "TURN_COMPLETED", T0, producer, sessionId, turnId, seq,
                traceId, null, null, null, "COMPLETED", null, Map.of());
        SessionFactEvent ev = new SessionFactEvent(req, safeProjectionJson, T0);
        ev.assignSystemKey(systemKey);
        sessionFactEventRepository.saveAndFlush(ev);
    }

    private static String validAttrs(String execId, String sessionId, String turnId, String reqId) {
        return "{\"ai.span.kind\":\"HTTP\",\"session.id\":\"" + sessionId + "\","
                + "\"input.turn.id\":\"" + turnId + "\",\"input.request.id\":\"" + reqId + "\","
                + "\"bank.input.execution.id\":\"" + execId + "\","
                + "\"bank.input.execution.version\":\"1\","
                + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                + "\"system.key\":\"" + SYS_BANK + "\"}";
    }
}
