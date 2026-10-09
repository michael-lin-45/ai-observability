package com.observability.service;

import java.util.Set;

import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L-3 深链与复合身份（§N.7.1，OJ-IDENT-05/06，B1-R08）：
 * 裸 sessionId 旧兼容解析在授权集合内 0/1/多命中 → NOT_FOUND / FOUND+canonicalUrl /
 * AMBIGUOUS+授权内候选（不静默择新、不泄漏他域）；systemKey+producer 同给为精确三元组；
 * 只给其一 400；canonical URL 同源 /obs/session 三元组且全量编码。
 */
// 独占一个测试上下文：与同签名切片的类共用缓存上下文时，本类的行在整批跑里会读不到（隔离缺陷待查）
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF",
        "spring.application.name=session-deeplink-slice"
})
class SessionDeepLinkResolutionTest {

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SessionTurnRepository sessionTurnRepository;

    private SessionService sessionService;

    @BeforeEach
    void seed() {
        sessionService = new SessionService(sessionRepository, sessionTurnRepository,
                org.mockito.Mockito.mock(com.observability.repository.SpanRepository.class));
        sessionRepository.deleteAll();
        sessionTurnRepository.deleteAll();
        // 同一裸 sessionId：system-a 可读；system-b 存在但不在下方授权集合内；system-a 下还有第二个 producer
        sessionRepository.saveAndFlush(session("system-a", "p-a", "sess-shared", "u-a"));
        sessionRepository.saveAndFlush(session("system-b", "p-b", "sess-shared", "u-b"));
        sessionRepository.saveAndFlush(session("system-a", "p-q", "sess-shared", "u-a2"));
        sessionRepository.saveAndFlush(session("system-a", "p-a", "sess-unique", "u-a"));
        // 只有他域行的裸 id：对外与"不存在"同形
        sessionRepository.saveAndFlush(session("system-b", "p-b", "sess-b-only", "u-b"));
        assertThat(sessionRepository.count()).isEqualTo(5L);
    }

    @Test
    void aUniqueAuthorizedHitResolvesFoundWithCanonicalUrlAndProducer() {
        SessionService.SessionDetailResolution resolution = resolve("sess-unique", null, null,
                Set.of("system-a"));

        assertThat(resolution.status()).isEqualTo(SessionService.SessionResolutionStatus.FOUND);
        assertThat(resolution.detail().get("sessionId")).isEqualTo("sess-unique");
        assertThat(resolution.detail().get("systemKey")).isEqualTo("system-a");
        assertThat(resolution.detail().get("producer")).isEqualTo("p-a");
        assertThat(String.valueOf(resolution.detail().get("canonicalUrl")))
                .isEqualTo("/obs/session?sessionId=sess-unique&systemKey=system-a&producer=p-a");
    }

    @Test
    void aMissingSessionAndAnOnlyOtherDomainSessionBothResolveNotFound() {
        SessionService.SessionDetailResolution missing = resolve("no-such", null, null, Set.of("system-a"));

        assertThat(missing.status()).isEqualTo(SessionService.SessionResolutionStatus.NOT_FOUND);
        assertThat(missing.deniedSystemKey()).isNull();
    }

    @Test
    void anOtherDomainOnlyBareIdResolvesNotFoundWithAuditAttributionButNoBodyLeak() {
        // 只有他域行：对外同形 NOT_FOUND，deniedSystemKey 只供审计
        SessionService.SessionDetailResolution denied = resolve("sess-b-only", null, null,
                Set.of("system-a"));

        assertThat(denied.status()).isEqualTo(SessionService.SessionResolutionStatus.NOT_FOUND);
        assertThat(denied.deniedSystemKey()).isEqualTo("system-b");
        assertThat(denied.detail()).isNull();
        assertThat(denied.candidates()).isEmpty();
    }

    @Test
    void multipleAuthorizedHitsResolveAmbiguousWithAuthorizedCandidatesOnly() {
        // 授权集合包含 system-a 与 system-b：sess-shared 应给 3 个授权内候选，且不含 systemKey=null 之类
        SessionService.SessionDetailResolution resolution = resolve("sess-shared", null, null,
                Set.of("system-a", "system-b"));

        assertThat(resolution.status()).isEqualTo(SessionService.SessionResolutionStatus.AMBIGUOUS);
        assertThat(resolution.candidates())
                .extracting(SessionService.SessionCandidate::systemKey)
                .containsExactlyInAnyOrder("system-a", "system-a", "system-b");
        assertThat(resolution.candidates())
                .extracting(SessionService.SessionCandidate::producer)
                .containsExactlyInAnyOrder("p-a", "p-q", "p-b");
        // 候选带 canonicalUrl 与 displayName，且都在授权内
        assertThat(resolution.candidates())
                .allSatisfy(candidate -> {
                    assertThat(candidate.canonicalUrl()).startsWith("/obs/session?sessionId=sess-shared");
                    assertThat(candidate.canonicalUrl())
                            .contains("systemKey=" + candidate.systemKey())
                            .contains("producer=" + candidate.producer());
                    assertThat(candidate.displayName()).isNotBlank();
                });
    }

    @Test
    void aLargeAuthorizedCandidateSetPagesWithoutLeakingOtherDomainsOrNewestRow() {
        for (int i = 0; i < 25; i++) {
            Session row = session("system-a", String.format("p-%02d", i), "sess-wide", "u-" + i);
            // 越新的行时间越晚。分页不得按更新时间把它们排到前面。
            row.setStartTime(java.time.Instant.EPOCH.plusSeconds(i));
            sessionRepository.saveAndFlush(row);
        }
        sessionRepository.saveAndFlush(session("system-z", "p-foreign", "sess-wide", "hidden-user"));

        SessionService.SessionDetailResolution first = sessionService.resolveSessionForRead(
                "sess-wide", null, null, new SystemQueryScope(null, Set.of("system-a")), 0, 10);
        SessionService.SessionDetailResolution second = sessionService.resolveSessionForRead(
                "sess-wide", null, null, new SystemQueryScope(null, Set.of("system-a")), 1, 10);
        SessionService.SessionDetailResolution last = sessionService.resolveSessionForRead(
                "sess-wide", null, null, new SystemQueryScope(null, Set.of("system-a")), 2, 10);
        SessionService.SessionDetailResolution beyond = sessionService.resolveSessionForRead(
                "sess-wide", null, null, new SystemQueryScope(null, Set.of("system-a")), 9, 1000);

        assertThat(first.status()).isEqualTo(SessionService.SessionResolutionStatus.AMBIGUOUS);
        assertThat(first.candidateTotal()).isEqualTo(25);
        assertThat(first.candidates()).hasSize(10);
        assertThat(first.candidates()).extracting(SessionService.SessionCandidate::producer)
                .containsExactly("p-00", "p-01", "p-02", "p-03", "p-04", "p-05", "p-06", "p-07", "p-08", "p-09");
        assertThat(first.candidates()).extracting(SessionService.SessionCandidate::displayName)
                .doesNotContain("hidden-user");
        assertThat(second.candidates()).extracting(SessionService.SessionCandidate::producer)
                .containsExactly("p-10", "p-11", "p-12", "p-13", "p-14", "p-15", "p-16", "p-17", "p-18", "p-19");
        assertThat(last.candidates()).extracting(SessionService.SessionCandidate::producer)
                .containsExactly("p-20", "p-21", "p-22", "p-23", "p-24");
        assertThat(last.candidateTotal()).isEqualTo(25);
        assertThat(beyond.candidateSize()).isEqualTo(SessionService.CANDIDATE_PAGE_MAX);
        assertThat(beyond.candidates()).isEmpty();
        assertThat(beyond.status()).isEqualTo(SessionService.SessionResolutionStatus.AMBIGUOUS);
        assertThat(beyond.candidateTotal()).isEqualTo(25);
    }

    @Test
    void aSingleAuthorizedHitStaysFoundEvenWhenTheRequestedPageIsPastTheEnd() {
        SessionService.SessionDetailResolution resolution = sessionService.resolveSessionForRead(
                "sess-unique", null, null, new SystemQueryScope(null, Set.of("system-a")), 5, 10);

        assertThat(resolution.status()).isEqualTo(SessionService.SessionResolutionStatus.FOUND);
        assertThat(resolution.detail().get("producer")).isEqualTo("p-a");
    }

    @Test
    void candidatesNeverContainSystemsOutsideTheGrant() {
        // 授权只有 system-a：system-b 的行不得出现在候选里，数量也不得把他域算进去
        SessionService.SessionDetailResolution resolution = resolve("sess-shared", null, null,
                Set.of("system-a"));

        assertThat(resolution.status()).isEqualTo(SessionService.SessionResolutionStatus.AMBIGUOUS);
        assertThat(resolution.candidates())
                .extracting(SessionService.SessionCandidate::systemKey)
                .containsOnly("system-a")
                .hasSize(2);
    }

    @Test
    void aPreciseTripleReadsExactlyThatIdentity() {
        SessionService.SessionDetailResolution resolution = resolve(
                "sess-shared", "system-a", "p-q", Set.of("system-a", "system-b"));

        assertThat(resolution.status()).isEqualTo(SessionService.SessionResolutionStatus.FOUND);
        assertThat(resolution.detail().get("producer")).isEqualTo("p-q");
        assertThat(resolution.detail().get("systemKey")).isEqualTo("system-a");
    }

    @Test
    void aPreciseTripleOfAnUnauthorizedSystemIsNotFoundWithAttribution() {
        SessionService.SessionDetailResolution resolution = resolve(
                "sess-shared", "system-b", "p-b", Set.of("system-a"));

        assertThat(resolution.status()).isEqualTo(SessionService.SessionResolutionStatus.NOT_FOUND);
        // 授权不足与不存在同形；真实被拒系统只进审计通道
        assertThat(resolution.deniedSystemKey()).isEqualTo("system-b");
        assertThat(resolution.detail()).isNull();
    }

    @Test
    void aPreciseTripleThatDoesNotExistIsNotFound() {
        SessionService.SessionDetailResolution resolution = resolve(
                "sess-shared", "system-a", "p-ghost", Set.of("system-a"));

        assertThat(resolution.status()).isEqualTo(SessionService.SessionResolutionStatus.NOT_FOUND);
        assertThat(resolution.deniedSystemKey()).isNull();
    }

    @Test
    void providingOnlyOneHalfOfTheIdentityIsRejected() {
        assertThatThrownBy(() -> resolve("sess-shared", "system-a", null, Set.of("system-a")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolve("sess-shared", null, "p-a", Set.of("system-a")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void canonicalUrlsAreFullyEncoded() {
        String url = SessionService.canonicalSessionUrl("sys tem", "p&a", "sess/1");

        assertThat(url).isEqualTo(
                "/obs/session?sessionId=sess%2F1&systemKey=sys+tem&producer=p%26a");
    }

    private SessionService.SessionDetailResolution resolve(String sessionId, String systemKey,
                                                            String producer, Set<String> scope) {
        return sessionService.resolveSessionForRead(sessionId, systemKey, producer,
                new SystemQueryScope(null, scope));
    }

    private Session session(String systemKey, String producer, String sessionId, String userId) {
        Session row = new Session();
        row.setSystemKey(systemKey);
        row.setProducer(producer);
        row.setSessionId(sessionId);
        row.setUserId(userId);
        row.setIntentFlow("transfer");
        row.setStartTime(java.time.Instant.now());
        row.setStatus("active");
        row.setTurnCount(1);
        return row;
    }
}
