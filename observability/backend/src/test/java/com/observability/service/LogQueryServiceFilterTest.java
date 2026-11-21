package com.observability.service;

import com.observability.dto.LogEntryVO;
import com.observability.ingest.ObsSystemProducer;
import com.observability.ingest.ObsSystemProducerRepository;
import com.observability.model.LogEntity;
import com.observability.repository.LogRepository;
import com.observability.security.SystemQueryScope;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@Import(LogQueryService.class)
class LogQueryServiceFilterTest {

    private static final ThreadLocal<List<String>> PAGE_QUERIES = new ThreadLocal<>();

    @DynamicPropertySource
    static void inspectSql(DynamicPropertyRegistry registry) {
        registry.add("spring.jpa.properties.hibernate.session_factory.statement_inspector", PageQueryInspector.class::getName);
    }

    public static final class PageQueryInspector implements StatementInspector {
        @Override
        public String inspect(String sql) {
            List<String> queries = PAGE_QUERIES.get();
            if (queries != null && sql.contains("from logs ") && sql.contains("order by ")) {
                queries.add(sql);
            }
            return sql;
        }
    }

    @Autowired
    private LogRepository logRepository;

    @Autowired
    private LogQueryService logQueryService;

    @Autowired
    private ObsSystemProducerRepository producers;

    @BeforeEach
    void clearLogs() {
        logRepository.deleteAll();
    }

    @Test
    void userAndSessionFiltersMatchExactJsonAttributesAndReportAppliedFilters() {
        logRepository.save(log("alice", "session-1", "target"));
        logRepository.save(log("malice", "session-1", "user must not substring-match"));
        logRepository.save(log("alice", "session-2", "session must also match"));

        Map<String, Object> result = logQueryService.queryLogs(
                null, null, null, null, "alice", "session-1", null, 0, 50, new com.observability.security.SystemQueryScope(null,
                        java.util.Set.of("mbank-demo", "openjiuwen")));

        assertThat(result.get("content"))
                .asList()
                .extracting(row -> ((com.observability.dto.LogEntryVO) row).getMessage())
                .containsExactly("target");
        assertThat(result.get("totalElements")).isEqualTo(1L);
        assertThat(result.get("applied_filters"))
                .isEqualTo(Map.of("userId", "alice", "sessionId", "session-1"));
    }

    @Test
    void traceAndTurnFiltersSelectOneTurnAndExposeItsIdentity() {
        LogEntity firstTurn = logWithAttributes(
                "{\"session.id\":\"session-1\",\"turn.id\":\"turn-1\"}", "first turn");
        firstTurn.setTraceId("trace-shared");
        logRepository.save(firstTurn);

        LogEntity secondTurn = logWithAttributes(
                "{\"session.id\":\"session-1\",\"turn.id\":\"turn-2\"}", "second turn");
        secondTurn.setTraceId("trace-shared");
        logRepository.save(secondTurn);

        LogEntity sameTurnDifferentTrace = logWithAttributes(
                "{\"session.id\":\"session-1\",\"turn.id\":\"turn-2\"}", "different trace");
        sameTurnDifferentTrace.setTraceId("trace-other");
        logRepository.save(sameTurnDifferentTrace);

        var result = logQueryService.queryLogs(null, null, null, "trace-shared", null, null,
                "turn-2", null, 0, 50,
                new SystemQueryScope("openjiuwen", Set.of("openjiuwen")));

        assertThat(result.get("totalElements")).isEqualTo(1L);
        assertThat(result.get("content")).asList().singleElement().satisfies(item -> {
            LogEntryVO row = (LogEntryVO) item;
            assertThat(row.getMessage()).isEqualTo("second turn");
            assertThat(row.getTraceId()).isEqualTo("trace-shared");
            assertThat(row.getTurnId()).isEqualTo("turn-2");
        });
        assertThat(result.get("applied_filters"))
                .isEqualTo(Map.of("traceId", "trace-shared", "turnId", "turn-2"));
    }

    @Test
    void registeredAliasesAreOrAlternativesWithinUserAndSessionDimensions() {
        logRepository.save(logWithAttributes("{\"user.id\":\"alice\",\"session.id\":\"session-1\"}", "dot aliases"));
        logRepository.save(logWithAttributes("{\"user_id\":\"alice\",\"session_id\":\"session-1\"}", "snake aliases"));
        logRepository.save(logWithAttributes("{\"userId\":\"alice\",\"openjiuwen.session_id\":\"session-1\"}", "camel and OpenJiuwen aliases"));
        logRepository.save(logWithAttributes("{\"user.id\":\"alice\",\"sessionId\":\"session-1\"}", "camel session alias"));
        logRepository.save(logWithAttributes("{\"user_id\":\"alice\",\"conversation_id\":\"session-1\"}", "conversation alias"));
        logRepository.save(logWithAttributes("{\"userId\":\"alice\",\"conversation_id\":\"other-session\"}", "session dimension must still match"));
        logRepository.save(logWithAttributes("{\"user.id\":\"malice\",\"session.id\":\"session-1\"}", "user dimension must still match"));

        Map<String, Object> result = logQueryService.queryLogs(
                null, null, null, null, "alice", "session-1", null, 0, 50, new com.observability.security.SystemQueryScope(null,
                        java.util.Set.of("mbank-demo", "openjiuwen")));

        assertThat(result.get("content"))
                .asList()
                .extracting(row -> ((com.observability.dto.LogEntryVO) row).getMessage())
                .containsExactlyInAnyOrder(
                        "dot aliases",
                        "snake aliases",
                        "camel and OpenJiuwen aliases",
                        "camel session alias",
                        "conversation alias");
        assertThat(result.get("totalElements")).isEqualTo(5L);
    }

    @Test
    void filterValuesTreatLikeMetacharactersAsLiteralCharacters() {
        logRepository.save(log("user_100%", "session!1", "literal match"));
        logRepository.save(log("userX100X", "session!1", "underscore and percent must not wildcard-match"));
        logRepository.save(log("user_100%", "sessionA1", "exclamation mark must not wildcard-match"));

        Map<String, Object> result = logQueryService.queryLogs(
                null, null, null, null, "user_100%", "session!1", null, 0, 50, new com.observability.security.SystemQueryScope(null,
                        java.util.Set.of("mbank-demo", "openjiuwen")));

        assertThat(result.get("content"))
                .asList()
                .extracting(row -> ((com.observability.dto.LogEntryVO) row).getMessage())
                .containsExactly("literal match");
        assertThat(result.get("totalElements")).isEqualTo(1L);
    }

    @Test
    void identityFiltersResolveTopLevelAliasesBeforeCountingAndPaging() {
        logRepository.save(log("alice", "session-1", "plain"));
        logRepository.save(logWithAttributes("{ \"userId\" : \"alice\", \"session_id\" : \"session-1\" }", "spaced JSON"));
        logRepository.save(logWithAttributes("{\"user.id\":\"alice\",\"session.id\":\"session-1\","
                + "\"session_id\":\" session-1 \"}", "agreeing aliases"));
        logRepository.save(logWithAttributes("{\"user.id\":\"alice\",\"session.id\":\"session-1\","
                + "\"session_id\":\"other\"}", "conflicting session"));
        logRepository.save(logWithAttributes("{\"user.id\":\"alice\",\"userId\":\"bob\","
                + "\"session.id\":\"session-1\"}", "conflicting user"));
        logRepository.save(logWithAttributes("{\"user.id\":\"alice\",\"nested\":{\"session.id\":\"session-1\"}}", "nested only"));
        logRepository.save(logWithAttributes("{\"user.id\":\"alice\",\"session.id\":\"session-1\","
                + "\"session_id\":[]}", "non-scalar alias"));
        logRepository.save(logWithAttributes("{\"user.id\":\"alice\",\"session.id\":\"session-1\","
                + "\"session.id\":\"other\"}", "duplicate key"));
        logRepository.save(logWithAttributes("{\"user.id\":\"alice\",\"session.id\":\"session-1\"", "malformed JSON"));

        var scope = new SystemQueryScope("openjiuwen", Set.of("openjiuwen"));
        List<String> messages = new ArrayList<>();
        for (int page = 0; page < 2; page++) {
            Map<String, Object> result = logQueryService.queryLogs(
                    null, null, null, null, "alice", "session-1", null, page, 2, scope);
            assertThat(result.get("totalElements")).isEqualTo(3L);
            assertThat(result.get("totalPages")).isEqualTo(2);
            assertThat(result.get("content")).asList().allSatisfy(item -> {
                LogEntryVO row = (LogEntryVO) item;
                assertThat(row.getSessionId()).isEqualTo("session-1");
                messages.add(row.getMessage());
            });
        }
        assertThat(messages).containsExactly("agreeing aliases", "spaced JSON", "plain");
    }

    @Test
    void onlyTextualSessionAndProducerIdentitiesCanDriveNavigation() {
        for (String producerId : List.of("123", "drill-producer")) {
            ObsSystemProducer producer = new ObsSystemProducer();
            producer.setProducer(producerId);
            producer.setSystemKey("openjiuwen");
            producer.setCreatedAt(Instant.now());
            producers.save(producer);
        }
        logRepository.save(logWithAttributes(
                "{\"session.id\":\"123\",\"producer\":\"123\",\"response.code\":200}", "text identifiers"));
        logRepository.save(logWithAttributes(
                "{\"session.id\":123,\"producer\":\"123\"}", "numeric session"));
        logRepository.save(logWithAttributes(
                "{\"session.id\":true,\"producer\":\"123\"}", "boolean session"));
        logRepository.save(logWithAttributes(
                "{\"session.id\":\"123\",\"session_id\":123,\"producer\":\"123\"}", "mixed session aliases"));
        LogEntity invalidProducer = logWithAttributes(
                "{\"session.id\":\"123\",\"producer\":123}", "numeric producer");
        invalidProducer.setServiceName("drill-producer");
        logRepository.save(invalidProducer);
        LogEntity missingProducer = logWithAttributes(
                "{\"session.id\":\" 123 \",\"session_id\":null}", "legacy service");
        missingProducer.setServiceName("drill-producer");
        logRepository.save(missingProducer);

        var scope = new SystemQueryScope("openjiuwen", Set.of("openjiuwen"));
        var page = logQueryService.queryLogs(null, null, null, null, null, null, null, 0, 50, scope);
        assertThat((List<?>) page.get("content")).map(LogEntryVO.class::cast)
                .extracting(LogEntryVO::getMessage, LogEntryVO::getSessionId, LogEntryVO::getProducer,
                        LogEntryVO::getResponseCode, LogEntryVO::getResponseCodeStatus)
                .containsExactlyInAnyOrder(
                        tuple("text identifiers", "123", "123", "200", "UNKNOWN"),
                        tuple("numeric session", null, "123", null, "NOT_PROVIDED"),
                        tuple("boolean session", null, "123", null, "NOT_PROVIDED"),
                        tuple("mixed session aliases", null, "123", null, "NOT_PROVIDED"),
                        tuple("numeric producer", "123", null, null, "NOT_PROVIDED"),
                        tuple("legacy service", "123", "drill-producer", null, "NOT_PROVIDED"));

        var filtered = logQueryService.queryLogs(null, null, null, null, null, "123", null, 0, 50, scope);
        assertThat(filtered.get("totalElements")).isEqualTo(3L);
    }

    @Test
    void identityFiltersDecodeEscapedHistoricalKeysAndValues() {
        logRepository.save(logWithAttributes("{\"user\\u002eid\":\"\\u0061lice\","
                + "\"session.id\":\"\\tsession\\u002d1\"}", "escaped identity"));
        var scope = new SystemQueryScope("openjiuwen", Set.of("openjiuwen"));
        var result = logQueryService.queryLogs(null, null, null, null, "alice", "session-1", null, 0, 2, scope);
        assertThat(result.get("totalElements")).isEqualTo(1L);
        assertThat(result.get("content")).asList().singleElement().satisfies(item -> {
            LogEntryVO row = (LogEntryVO) item;
            assertThat(row.getMessage()).isEqualTo("escaped identity");
            assertThat(row.getSessionId()).isEqualTo("session-1");
        });
    }

    @Test
    void sameTimestampLogsRemainInStableOrderAcrossPages() {
        LogEntity newer = log("alice", "session-1", "newer");
        newer.setTimestamp(newer.getTimestamp().plusSeconds(1));
        logRepository.save(newer);
        for (int i = 1; i <= 12; i++) {
            logRepository.save(log("alice", "session-1", "tie-" + i));
        }
        LogEntity older = log("alice", "session-1", "older");
        older.setTimestamp(older.getTimestamp().minusSeconds(1));
        logRepository.save(older);
        LogEntity outsideScope = log("alice", "session-1", "different system");
        outsideScope.setSystemKey("mbank-demo");
        logRepository.save(outsideScope);

        var scope = new SystemQueryScope("openjiuwen", Set.of("mbank-demo", "openjiuwen"));
        List<String> messages = new ArrayList<>();
        List<String> statements = new ArrayList<>();
        PAGE_QUERIES.set(statements);
        try {
            for (int page = 0; page < 4; page++) {
                Map<String, Object> result = logQueryService.queryLogs(
                        null, null, null, null, null, "session-1", null, page, 4, scope);
                assertThat(result.get("totalElements")).isEqualTo(14L);
                assertThat(result.get("totalPages")).isEqualTo(4);
                for (Object row : (List<?>) result.get("content")) {
                    messages.add(((LogEntryVO) row).getMessage());
                }
            }
        } finally {
            PAGE_QUERIES.remove();
        }
        assertThat(statements).hasSize(4).allSatisfy(sql ->
                assertThat(sql).containsPattern("order by \\w+\\.\"timestamp\" desc,\\s*\\w+\\.id desc"));
        assertThat(messages).containsExactly("newer", "tie-12", "tie-11", "tie-10", "tie-9", "tie-8",
                "tie-7", "tie-6", "tie-5", "tie-4", "tie-3", "tie-2", "tie-1", "older");
    }

    private LogEntity log(String userId, String sessionId, String message) {
        return logWithAttributes("{\"user.id\":\"" + userId + "\",\"session.id\":\"" + sessionId + "\"}", message);
    }

    private LogEntity logWithAttributes(String attributes, String message) {
        LogEntity entity = new LogEntity();
        entity.setSystemKey("openjiuwen");
        entity.setLevel("INFO");
        entity.setServiceName("openjiuwen-agent");
        entity.setMessage(message);
        entity.setTimestamp(Instant.parse("2026-09-28T00:00:00Z"));
        entity.setAttributes(attributes);
        return entity;
    }
}
