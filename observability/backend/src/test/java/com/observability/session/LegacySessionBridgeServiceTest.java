package com.observability.session;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * B1-L9-01/02/04（§N.10.2）：旧 POST /api/v1/sessions 受控兼容入口。
 * 旧 flat map 缺身份/幂等材料 → 400 LEGACY_BRIDGE_IDENTITY_REQUIRED 且四表零变更；
 * producer 未登记 400；body 声称的 system 与登记归属不符 409（body 不能自授）；
 * 已登记但当前账号无该系统授权 → 403（AccessDeniedException，审计在控制器层）且零写；
 * 合法 canonical 事件走唯一可靠 ingest→materializer 投影，重复投递 200 DUPLICATE 守恒。
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF",
        "spring.application.name=legacy-bridge-slice"
})
@Import({
        JacksonAutoConfiguration.class,
        LegacySessionBridgeService.class,
        SessionEventIngestService.class,
        SessionMaterializer.class,
        LegacySessionBridgeServiceTest.BridgeTestConfig.class
})
class LegacySessionBridgeServiceTest {

    static class BridgeTestConfig {

        @Bean
        SystemResolver systemResolver() {
            SystemResolver resolver = Mockito.mock(SystemResolver.class);
            Mockito.when(resolver.resolveProducer("p-a")).thenReturn(SystemResolution.matched("system-a"));
            Mockito.when(resolver.resolveProducer("p-b")).thenReturn(SystemResolution.matched("system-b"));
            Mockito.when(resolver.resolveProducer("p-ghost")).thenReturn(SystemResolution.unregistered());
            return resolver;
        }

        @Bean
        SystemScopeService systemScopeService() {
            SystemScopeService scope = Mockito.mock(SystemScopeService.class);
            // 账号只被授予 system-a；system-b 存在且登记，但对当前主体不可写
            Mockito.when(scope.visibleSystemKeys(Mockito.any(CurrentUserPrincipal.class),
                    Mockito.eq(PermissionCodes.OBS_ADMIN_DIAGNOSTICS))).thenReturn(Set.of("system-a"));
            return scope;
        }
    }

    @Autowired
    private LegacySessionBridgeService bridgeService;

    @Autowired
    private SessionInboxEventRepository inboxRepository;

    @Autowired
    private SessionFactEventRepository factRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SessionTurnRepository turnRepository;

    private final CurrentUserPrincipal principal = CurrentUserPrincipal.from(AuthUser.builder()
            .id(7L)
            .username("ops-real")
            .roles(Set.of(AuthRole.builder().code("OBS_ADMIN").name("OBS_ADMIN").build()))
            .build());

    @BeforeEach
    void assertCleanSlate() {
        assertThat(inboxRepository.count()).isZero();
        assertThat(factRepository.count()).isZero();
        assertThat(sessionRepository.count()).isZero();
        assertThat(turnRepository.count()).isZero();
    }

    @Test
    void aFlatBodyWithoutEventIsRejectedWithIdentityRequiredAndZeroWrite() {
        assertThatThrownBy(() -> bridgeService.ingest(new LegacySessionBridgeRequest("system-a", null), principal))
                .isInstanceOf(LegacySessionBridgeException.class)
                .hasMessageContaining("LEGACY_BRIDGE_IDENTITY_REQUIRED");
        assertNothingWritten();
    }

    @Test
    void aBlankSystemKeyIsRejectedWithIdentityRequired() {
        assertThatThrownBy(() -> bridgeService.ingest(new LegacySessionBridgeRequest("  ", event("e-1", "p-a")), principal))
                .isInstanceOf(LegacySessionBridgeException.class)
                .hasMessageContaining("LEGACY_BRIDGE_IDENTITY_REQUIRED");
        assertNothingWritten();
    }

    @Test
    void anUnregisteredProducerIsRejectedAsInvalidWithZeroWrite() {
        assertThatThrownBy(() -> bridgeService.ingest(
                new LegacySessionBridgeRequest("system-a", event("e-2", "p-ghost")), principal))
                .isInstanceOf(LegacySessionBridgeException.class)
                .hasMessageContaining("PRODUCER_UNREGISTERED");
        assertNothingWritten();
    }

    @Test
    void aBodyClaimingAnotherSystemThanTheProducerAttributionIsRejected409() {
        // p-b 登记归属 system-b，body 却声称 system-a：409，不能让 body 自授
        assertThatThrownBy(() -> bridgeService.ingest(
                new LegacySessionBridgeRequest("system-a", event("e-3", "p-b")), principal))
                .isInstanceOf(LegacySessionBridgeException.class)
                .hasMessageContaining("SYSTEM_ATTRIBUTION_CONFLICT");
        assertNothingWritten();
    }

    @Test
    void aRegisteredButUnauthorizedSystemIsDeniedWithZeroWrite() {
        // system-b 登记且归属一致，但当前账号只有 system-a：403 + 零写
        assertThatThrownBy(() -> bridgeService.ingest(
                new LegacySessionBridgeRequest("system-b", event("e-4", "p-b")), principal))
                .isInstanceOf(AccessDeniedException.class);
        assertNothingWritten();
    }

    @Test
    void anAuthorizedCanonicalEventGoesThroughTheSingleReliableProjection() {
        SessionEventIngestResult result = bridgeService.ingest(
                new LegacySessionBridgeRequest("system-a", event("e-5", "p-a")), principal);

        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(inboxRepository.count()).isEqualTo(1L);
        assertThat(factRepository.count()).isEqualTo(1L);

        Session session = sessionRepository.findAll().get(0);
        assertThat(session.getSystemKey()).isEqualTo("system-a");
        assertThat(session.getProducer()).isEqualTo("p-a");
        assertThat(session.getSessionId()).isEqualTo("session-bridge");
        assertThat(turnRepository.count()).isEqualTo(1L);
    }

    @Test
    void theSameEventReplayedIsAcknowledgedAsDuplicateWithoutNewTurnsOrTokens() {
        bridgeService.ingest(new LegacySessionBridgeRequest("system-a", event("e-6", "p-a")), principal);
        SessionEventIngestResult replay = bridgeService.ingest(
                new LegacySessionBridgeRequest("system-a", event("e-6", "p-a")), principal);

        assertThat(replay.outcome()).isEqualTo(SessionEventIngestOutcome.DUPLICATE);
        assertThat(inboxRepository.count()).isEqualTo(1L);
        assertThat(factRepository.count()).isEqualTo(1L);
        assertThat(turnRepository.count()).isEqualTo(1L);
        assertThat(sessionRepository.findAll().get(0).getTotalTokens()).isEqualTo(10L);
    }

    private void assertNothingWritten() {
        assertThat(inboxRepository.count()).isZero();
        assertThat(factRepository.count()).isZero();
        assertThat(sessionRepository.count()).isZero();
        assertThat(turnRepository.count()).isZero();
    }

    static SessionEventIngestRequest event(String eventId, String producer) {
        return new SessionEventIngestRequest(
                "1.0",
                eventId,
                "TURN_COMPLETED",
                Instant.parse("2026-10-03T08:00:00Z"),
                producer,
                "session-bridge",
                "turn-1",
                1L,
                null,
                null,
                null,
                null,
                "COMPLETED",
                null,
                Map.of("intent", "transfer", "tokens", 10, "duration_ms", 320));
    }
}
