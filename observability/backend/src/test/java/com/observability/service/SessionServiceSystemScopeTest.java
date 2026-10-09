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
// 独占一个测试上下文：与同签名切片的类共用缓存上下文时，本类的行在整批跑里会读不到（隔离缺陷待查）
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF",
        "spring.application.name=session-system-slice"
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
                org.mockito.Mockito.mock(com.observability.repository.SpanRepository.class));
        sessionRepository.deleteAll();
        sessionRepository.saveAndFlush(session("mbank-demo", "producer-a", "sess-shared", "手机银行"));
        sessionRepository.saveAndFlush(session("openjiuwen", "producer-b", "sess-other", "七仓"));
        // 前置不成立就别往下猜：让失败直接指向夹具，而不是一句"授权范围内没数据"
        assertThat(sessionRepository.count()).isEqualTo(2L);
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
        SessionService.SessionDetailResolution denied = sessionService.resolveSessionForRead(
                "sess-other", null, null, new SystemQueryScope(null, Set.of("mbank-demo")));
        SessionService.SessionDetailResolution missing = sessionService.resolveSessionForRead(
                "no-such-session", null, null, new SystemQueryScope(null, Set.of("mbank-demo")));

        assertThat(denied.status()).isEqualTo(SessionService.SessionResolutionStatus.NOT_FOUND);
        assertThat(missing.status()).isEqualTo(SessionService.SessionResolutionStatus.NOT_FOUND);
        // 只有真的存在但不可读时才有可归因的被拒系统；不存在没有归属可记。
        assertThat(denied.deniedSystemKey()).isEqualTo("openjiuwen");
        assertThat(missing.deniedSystemKey()).isNull();
    }

    @Test
    void aSessionInsideTheGrantIsStillReadable() {
        SessionService.SessionDetailResolution found = sessionService.resolveSessionForRead(
                "sess-shared", null, null, new SystemQueryScope(null, Set.of("mbank-demo")));

        assertThat(found.status()).isEqualTo(SessionService.SessionResolutionStatus.FOUND);
        assertThat(found.detail()).isNotNull();
        assertThat(found.detail().get("sessionId")).isEqualTo("sess-shared");
        assertThat(found.candidates()).isEmpty();
    }

    /**
     * 判据「两个系统撞同一个 session_id 时，详情只读得到自己那一套」（OJ-IDENT-01，P0）。
     * 复合身份是 (system_key, producer, session_id)：详情若按裸 sessionId 再查一次，
     * 要么被 NonUniqueResult 打断，要么把别的项目轮次并进同一份回放。
     */
    @Test
    void aCollidingSessionIdNeverReadsAnotherSystemsTurns() {
        sessionRepository.saveAndFlush(session("openjiuwen", "producer-c", "sess-shared", "撞号系统"));
        sessionTurnRepository.saveAndFlush(turn("mbank-demo", "producer-a", "sess-shared", 1));
        sessionTurnRepository.saveAndFlush(turn("openjiuwen", "producer-c", "sess-shared", 2));

        // 授权只有 mbank-demo：撞号行在授权内唯一命中，仍走 FOUND 详情
        SessionService.SessionDetailResolution found = sessionService.resolveSessionForRead(
                "sess-shared", null, null, new SystemQueryScope(null, Set.of("mbank-demo")));

        assertThat(found.status()).isEqualTo(SessionService.SessionResolutionStatus.FOUND);
        assertThat(found.detail().get("systemKey")).isEqualTo("mbank-demo");
        // 轮次按复合身份取：撞号时不得把 openjiuwen 的第 2 轮并进 mbank 的回放里。
        assertThat(turnNumbers(found.detail())).containsExactly(1);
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

    @SuppressWarnings("unchecked")
    private List<Integer> turnNumbers(Map<String, Object> detail) {
        return ((List<Map<String, Object>>) detail.get("turns")).stream()
                .map(turn -> (Integer) turn.get("turnNumber"))
                .toList();
    }

    private com.observability.model.SessionTurn turn(String systemKey, String producer,
                                                     String sessionId, int turnNumber) {
        com.observability.model.SessionTurn row = new com.observability.model.SessionTurn();
        row.setSystemKey(systemKey);
        row.setProducer(producer);
        row.setSessionId(sessionId);
        row.setTurnId("turn-" + systemKey + "-" + turnNumber);
        row.setTurnNumber(turnNumber);
        row.setTimestamp(java.time.Instant.now());
        row.setUserMessage("第 " + turnNumber + " 轮输入");
        row.setAiResponse("第 " + turnNumber + " 轮输出");
        row.setIntent("transfer");
        return row;
    }

    private Session session(String systemKey, String producer, String sessionId, String intentFlow) {        Session row = new Session();
        row.setSystemKey(systemKey);
        row.setProducer(producer);
        row.setSessionId(sessionId);
        row.setIntentFlow(intentFlow);
        // This fixture tests ACL, not a nanosecond upper-bound race against
        // timestamp(6) rounding. Keep it safely inside the unchanged window.
        row.setStartTime(java.time.Instant.now().minusSeconds(60));
        row.setStatus("active");
        row.setTurnCount(1);
        return row;
    }
}
