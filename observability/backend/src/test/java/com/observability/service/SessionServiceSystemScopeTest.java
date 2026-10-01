package com.observability.service;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The session list and detail read the same server-resolved system range as every other query
 * surface (ruling R-41, invariant I-14, design §N.2.2).
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class SessionServiceSystemScopeTest {

    private SessionService sessionService;

    @Autowired
    private com.observability.repository.SessionTurnRepository sessionTurnRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @BeforeEach
    void seedOneSessionPerSystem() {
        sessionService = new SessionService(sessionRepository, sessionTurnRepository,
                org.mockito.Mockito.mock(com.observability.repository.SpanRepository.class),
                org.mockito.Mockito.mock(com.observability.service.RedisMetricsService.class));
        sessionRepository.deleteAll();
        sessionRepository.saveAndFlush(session("mbank-demo", "producer-a", "sess-shared", "手机银行"));
        sessionRepository.saveAndFlush(session("openjiuwen", "producer-b", "sess-other", "七仓"));
    }

    @Test
    void aPartialGrantNeverListsTheUngantedSystem() {
        Map<String, Object> result = list(new SystemQueryScope(null, Set.of("openjiuwen")));

        assertThat(intentFlows(result)).containsExactly("七仓");
        assertThat(grantedRows(result)).containsExactly("openjiuwen");
        assertThat(result.get("applied_systems")).isEqualTo(List.of("openjiuwen"));
    }

    @Test
    void anEmptyGrantListsNothingInsteadOfEverything() {
        Map<String, Object> result = list(new SystemQueryScope(null, Set.of()));

        assertThat(intentFlows(result)).isEmpty();
        assertThat(result.get("totalElements")).isEqualTo(0L);
        assertThat(result.get("applied_systems")).isEqualTo(List.of());
    }

    @Test
    void anExplicitSystemKeyNarrowsWithinTheGrant() {
        Map<String, Object> result = list(new SystemQueryScope("mbank-demo", Set.of("mbank-demo", "openjiuwen")));

        assertThat(intentFlows(result)).containsExactly("手机银行");
        assertThat(result.get("applied_systems")).isEqualTo(List.of("mbank-demo"));
    }

    @Test
    void anExplicitSystemKeyOutsideTheGrantIsRefused() {
        assertThatThrownBy(() -> list(new SystemQueryScope("ghost-system", Set.of("mbank-demo"))))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aSessionOutsideTheGrantAndAMissingSessionBothReadAsNotFound() {
        SessionService.SessionDetailAccess denied = sessionService.findSessionDetailForRead(
                "sess-other", new SystemQueryScope(null, Set.of("mbank-demo")));
        SessionService.SessionDetailAccess missing = sessionService.findSessionDetailForRead(
                "no-such-session", new SystemQueryScope(null, Set.of("mbank-demo")));

        assertThat(denied.isFound()).isFalse();
        assertThat(missing.isFound()).isFalse();
        // 只有真的存在但不可读时才有可归因的被拒系统；不存在没有归属可记。
        assertThat(denied.deniedSystemKey()).isEqualTo("openjiuwen");
        assertThat(missing.deniedSystemKey()).isNull();
    }

    @Test
    void aSessionInsideTheGrantIsStillReadable() {
        SessionService.SessionDetailAccess found = sessionService.findSessionDetailForRead(
                "sess-shared", new SystemQueryScope(null, Set.of("mbank-demo")));

        assertThat(found.isFound()).isTrue();
        assertThat(found.detail()).isNotNull();
        assertThat(found.detail().get("sessionId")).isEqualTo("sess-shared");
        assertThat(found.ambiguous()).isFalse();
    }

    private Map<String, Object> list(SystemQueryScope scope) {
        return sessionService.listSessions(null, null, null, null, null, null, null, null, 0, 20, scope);
    }

    @SuppressWarnings("unchecked")
    private List<String> grantedRows(Map<String, Object> result) {
        return ((List<Map<String, Object>>) result.get("content")).stream()
                .map(row -> String.valueOf(row.get("systemKey")))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private List<String> intentFlows(Map<String, Object> result) {
        return ((List<Map<String, Object>>) result.get("content")).stream()
                .map(row -> String.valueOf(row.get("agentChain")))
                .toList();
    }

    private Session session(String systemKey, String producer, String sessionId, String intentFlow) {
        Session row = new Session();
        row.setSystemKey(systemKey);
        row.setProducer(producer);
        row.setSessionId(sessionId);
        row.setIntentFlow(intentFlow);
        row.setStartTime(java.time.Instant.now());
        row.setStatus("active");
        row.setTurnCount(1);
        return row;
    }
}
