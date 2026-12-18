package com.observability.service;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1-R05 读路径复合身份（§N.6 R05）：列表 token 汇总、执行智能体、详情 token 兜底全部按
 * canonical 完整身份取数，不用裸 sessionId 缓存/查询 —— A 的 token 是 10 就只显示 10，
 * 不把同裸 id 他系统/他 producer 的 999 并进来。
 */
// 独占一个测试上下文：与同签名切片的类共用缓存上下文时，本类的行在整批跑里会读不到（隔离缺陷待查）
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF",
        "spring.application.name=session-identity-read-slice"
})
class SessionIdentityIsolationReadTest {

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SessionTurnRepository sessionTurnRepository;

    private SessionService sessionService;

    @BeforeEach
    void seedCollidingIdentities() {
        sessionService = new SessionService(sessionRepository, sessionTurnRepository,
                org.mockito.Mockito.mock(com.observability.repository.SpanRepository.class));
        sessionRepository.deleteAll();
        sessionTurnRepository.deleteAll();
        // 跨系统撞裸 id：A(system-a/p-a) tokens=10，B(system-b/p-b) tokens=999
        sessionRepository.saveAndFlush(session("system-a", "p-a", "sess-1", "u-a"));
        sessionRepository.saveAndFlush(session("system-b", "p-b", "sess-1", "u-b"));
        // 同系统双 producer 撞裸 id：p-a tokens=10，p-q tokens=7
        sessionRepository.saveAndFlush(session("system-a", "p-q", "sess-2", "u-a2"));
        sessionRepository.saveAndFlush(session("system-a", "p-a", "sess-2", "u-a3"));
        // 会话行自身 totalTokens 置 0，逼列表/详情走 turn 汇总路径
        turn("system-a", "p-a", "sess-1", 1, 10, "transfer");
        turn("system-b", "p-b", "sess-1", 1, 999, "wealth");
        turn("system-a", "p-q", "sess-2", 1, 7, "bill");
        turn("system-a", "p-a", "sess-2", 1, 10, "chat");
        assertThat(sessionTurnRepository.count()).isEqualTo(4L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theListTokenColumnCountsOnlyTheRowsOwnIdentityTokens() {
        Map<String, Object> page = list(Set.of("system-a"));

        List<Map<String, Object>> content = (List<Map<String, Object>>) page.get("content");
        // system-a 授权下只有 3 行：sess-1/p-a、sess-2/p-a、sess-2/p-q；system-b 的行不出现
        assertThat(content).extracting(row -> row.get("systemKey")).containsOnly("system-a");
        assertThat(content).hasSize(3);

        Map<String, Object> paSess1 = content.stream()
                .filter(row -> "p-a".equals(row.get("producer")) && "sess-1".equals(row.get("sessionId")))
                .findFirst().orElseThrow();
        // A 的 token 是 10 就只显示 10；不得把同裸 id 的 system-b 999 并进来
        assertThat(((Number) paSess1.get("tokens")).longValue()).isEqualTo(10L);

        // 列表行回显 producer 与 systemKey（N.7.1）
        assertThat(content).allSatisfy(row -> assertThat(row.get("producer")).isNotNull());
    }

    @Test
    @SuppressWarnings("unchecked")
    void sameSystemDifferentProducersDoNotBleedTokensIntoEachOther() {
        Map<String, Object> page = list(Set.of("system-a"));

        List<Map<String, Object>> content = (List<Map<String, Object>>) page.get("content");
        Map<String, Object> pqRow = content.stream()
                .filter(row -> "p-q".equals(row.get("producer")) && "sess-2".equals(row.get("sessionId")))
                .findFirst().orElseThrow();
        Map<String, Object> paRow = content.stream()
                .filter(row -> "p-a".equals(row.get("producer")) && "sess-2".equals(row.get("sessionId")))
                .findFirst().orElseThrow();
        assertThat(((Number) pqRow.get("tokens")).longValue()).isEqualTo(7L);
        assertThat(((Number) paRow.get("tokens")).longValue()).isEqualTo(10L);
    }

    @Test
    void theExecutingAgentsColumnIsBuiltFromTheRowsOwnTurnsOnly() {
        Map<String, Object> page = list(Set.of("system-b"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> content = (List<Map<String, Object>>) page.get("content");
        assertThat(content).hasSize(1);
        // system-b 的 turn intent=wealth（业务域），不得混入 system-a 的 transfer
        assertThat(content.get(0).get("agents")).isEqualTo(List.of("WEALTH"));
    }

    @Test
    void detailTokenFallbackCountsOnlyTheAuthorizedIdentityTurns() {
        // sess-1 唯一授权命中（scope 只有 system-b → 命中 system-b 行）
        SessionService.SessionDetailResolution resolution = sessionService.resolveSessionForRead(
                "sess-1", null, null, new SystemQueryScope(null, Set.of("system-b")));

        assertThat(resolution.status()).isEqualTo(SessionService.SessionResolutionStatus.FOUND);
        assertThat(((Number) resolution.detail().get("tokens")).longValue()).isEqualTo(999L);
        assertThat(String.valueOf(resolution.detail().get("canonicalUrl")))
                .isEqualTo("/obs/session?sessionId=sess-1&systemKey=system-b&producer=p-b");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aTurnWithoutTokenOrDurationIsMissingRatherThanZero() {
        Session row = session("system-a", "p-a", "sess-gap", "u-gap");
        row.setTotalTokens(null);
        row.setDurationMs(null);
        row.setDurationSeconds(null);
        sessionRepository.saveAndFlush(row);
        SessionTurn gap = new SessionTurn();
        gap.setSystemKey("system-a");
        gap.setProducer("p-a");
        gap.setSessionId("sess-gap");
        gap.setTurnId("turn-gap");
        gap.setTurnNumber(1);
        gap.setTimestamp(java.time.Instant.now());
        gap.setUserMessage("input");
        gap.setAiResponse("output");
        gap.setIntent("transfer");
        sessionTurnRepository.saveAndFlush(gap);

        Map<String, Object> page = list(Set.of("system-a"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> content = (List<Map<String, Object>>) page.get("content");
        Map<String, Object> listed = content.stream()
                .filter(item -> "sess-gap".equals(item.get("sessionId")))
                .findFirst().orElseThrow();
        assertThat(listed.get("totalTokenInput")).isNull();
        assertThat(listed.get("totalDurationMs")).isNull();
    }

    private Map<String, Object> list(Set<String> scope) {
        return sessionService.listSessions(null, null, null, null, null, null, null, null, 0, 20,
                new SystemQueryScope(null, scope));
    }

    private Session session(String systemKey, String producer, String sessionId, String userId) {
        Session row = new Session();
        row.setSystemKey(systemKey);
        row.setProducer(producer);
        row.setSessionId(sessionId);
        row.setUserId(userId);
        row.setIntentFlow("transfer");
        // timestamp(6) can round a just-created nanosecond value past "now".
        // Identity/token isolation belongs inside the existing query window.
        row.setStartTime(java.time.Instant.now().minusSeconds(60));
        row.setStatus("active");
        row.setTurnCount(1);
        row.setTotalTokens(0L);
        return row;
    }

    private void turn(String systemKey, String producer, String sessionId, int turnNumber,
                      int tokens, String intent) {
        SessionTurn row = new SessionTurn();
        row.setSystemKey(systemKey);
        row.setProducer(producer);
        row.setSessionId(sessionId);
        row.setTurnId("turn-" + producer + "-" + turnNumber);
        row.setTurnNumber(turnNumber);
        row.setTimestamp(java.time.Instant.now());
        row.setUserMessage("input");
        row.setAiResponse("output");
        row.setIntent(intent);
        row.setTokens(tokens);
        sessionTurnRepository.saveAndFlush(row);
    }
}
