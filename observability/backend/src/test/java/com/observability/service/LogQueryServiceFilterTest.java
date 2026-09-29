package com.observability.service;

import com.observability.model.LogEntity;
import com.observability.repository.LogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@Import(LogQueryService.class)
class LogQueryServiceFilterTest {

    @Autowired
    private LogRepository logRepository;

    @Autowired
    private LogQueryService logQueryService;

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
