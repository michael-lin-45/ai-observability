package com.observability.insight;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.InsightFindingAudit;
import com.observability.repository.InsightFindingAuditRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import com.observability.security.SystemScopeView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B1-R03 审计范围合同（用例 211）：留痕先授权后读写，他域对象与「不存在」同形。
 *
 * <p>钉住的不变量（设计 §N.6 审计补充）：</p>
 * <ul>
 *   <li>零 scope ⇒ {@code AccessDeniedException}，**零写**（不落半条留痕）；</li>
 *   <li>猜他域幂等 eventId ⇒ 同形 404 零写（不得返回既有行，也不得另写一条）；</li>
 *   <li>越权快照证据（快照范围超出当前授权）⇒ 同形 404 零写；</li>
 *   <li>timeline/recent 先过滤后返回：他域行与「不存在」同形（空时间线/条数减少）；</li>
 *   <li>UNKNOWN 旧行（scope_kind NULL）仅 SUPER_ADMIN 受控留档；</li>
 *   <li>可信快照证据（仍在缓存且⊆授权）决定留痕范围，客户端 body 不参与。</li>
 * </ul>
 */
class InsightAuditScopeTest {

    private static final String AUTH_VERSION = "authv-8";

    private InsightFindingAuditRepository repository;
    private SystemScopeService systemScopeService;
    private InsightSnapshotCache snapshotCache;
    private InsightAuditService service;
    private CurrentUserPrincipal opsUser;

    @BeforeEach
    void setUp() {
        repository = mock(InsightFindingAuditRepository.class);
        when(repository.save(any(InsightFindingAudit.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.findByEventId(anyString())).thenReturn(Optional.empty());

        systemScopeService = mock(SystemScopeService.class);
        opsUser = principal("OBS_ADMIN", "ops-a");
        grant(List.of("L1-Manager"));

        snapshotCache = mock(InsightSnapshotCache.class);
        when(snapshotCache.find(anyString())).thenReturn(Optional.empty());

        service = new InsightAuditService(
                repository, systemScopeService, snapshotCache, new ObjectMapper());
    }

    private void grant(List<String> authorized) {
        when(systemScopeService.requireReadableSystems(isNull(), eq(PermissionCodes.OBS_INSIGHT_ACTION),
                any(CurrentUserPrincipal.class)))
                .thenReturn(authorized);
        when(systemScopeService.requireReadableSystems(isNull(), eq(PermissionCodes.OBS_INSIGHT_READ),
                any(CurrentUserPrincipal.class)))
                .thenReturn(authorized);
        when(systemScopeService.snapshot(any(CurrentUserPrincipal.class)))
                .thenReturn(new SystemScopeView(authorized, AUTH_VERSION));
    }

    private static CurrentUserPrincipal principal(String roleCode, String username) {
        return CurrentUserPrincipal.from(AuthUser.builder()
                .id(9L).username(username)
                .roles(Set.of(AuthRole.builder().code(roleCode).name(roleCode).build()))
                .build());
    }

    private static InsightAuditRequest request(String eventId, String snapshotId) {
        return new InsightAuditRequest(eventId, "AIINS-RUN-001-P95", "CURRENT", "RUN-001",
                "RULE-RUN-001-P95", snapshotId, null, "CONFIRMED", "attacker", "note");
    }

    private static InsightFindingAudit row(String eventId, String appliedSystemsJson, String scopeKind) {
        return InsightFindingAudit.builder()
                .eventId(eventId).findingId("AIINS-X").findingKind("CURRENT")
                .metricId("RUN-001").action("CONFIRMED")
                .occurredAt(Instant.now().minusSeconds(60)).actor("someone")
                .scopeKind(scopeKind).appliedSystemsJson(appliedSystemsJson)
                .authorizationVersion(AUTH_VERSION)
                .build();
    }

    @Test
    void zeroScopeIsRefusedWithZeroWrites() {
        when(systemScopeService.requireReadableSystems(isNull(), eq(PermissionCodes.OBS_INSIGHT_ACTION),
                any(CurrentUserPrincipal.class)))
                .thenThrow(new AccessDeniedException("NO_SYSTEM_SCOPE"));

        assertThatThrownBy(() -> service.record(request("evt-zero", null), opsUser))
                .isInstanceOf(AccessDeniedException.class);
        verify(repository, never()).save(any(InsightFindingAudit.class));
    }

    @Test
    void guessingAnotherScopesEventIdIsNotFoundAndWritesNothing() {
        // 既有行属于 L2-Dispatcher（他域）；当前授权只有 L1-Manager
        when(repository.findByEventId("evt-theirs"))
                .thenReturn(Optional.of(row("evt-theirs", "[\"L2-Dispatcher\"]",
                        InsightScopeContext.KIND_SYSTEM)));

        assertThatThrownBy(() -> service.record(request("evt-theirs", null), opsUser))
                .as("猜他域 eventId 必须与「不存在」同形 404")
                .isInstanceOf(InsightObjectNotFoundException.class);
        verify(repository, never()).save(any(InsightFindingAudit.class));
    }

    @Test
    void anUnauthorizedSnapshotEvidenceIsRefusedInsteadOfBeingAudited() {
        // 快照证据覆盖 L0+L1，当前授权只有 L1 ⇒ 越权证据不得进留痕
        when(snapshotCache.find("snap-theirs")).thenReturn(Optional.of(new InsightSnapshot(
                "snap-theirs", null, "catalog-v1", "sha-1", "rules-v1",
                Instant.now(), List.of(), Map.of(), List.of(), List.of(), Map.of(), Map.of(),
                List.of("L0-DomainRouter", "L1-Manager"),
                InsightScopeContext.KIND_AUTHORIZED_SET, "fp-theirs", AUTH_VERSION)));

        assertThatThrownBy(() -> service.record(request("evt-snap", "snap-theirs"), opsUser))
                .as("越权快照证据必须同形 404 零写")
                .isInstanceOf(InsightObjectNotFoundException.class);
        verify(repository, never()).save(any(InsightFindingAudit.class));
    }

    @Test
    void aTrustedSnapshotEvidenceCarriesItsOwnScopeIntoTheAuditRow() {
        // 快照仍在缓存且⊆当前授权：留痕范围取**用户当时看的范围**（L0），不是当前全集（L0+L1）
        grant(List.of("L0-DomainRouter", "L1-Manager"));
        when(snapshotCache.find("snap-mine")).thenReturn(Optional.of(new InsightSnapshot(
                "snap-mine", null, "catalog-v1", "sha-1", "rules-v1",
                Instant.now(), List.of(), Map.of(), List.of(), List.of(), Map.of(), Map.of(),
                List.of("L0-DomainRouter"),
                InsightScopeContext.KIND_SYSTEM, "fp-mine", "snap-authv")));

        Map<String, Object> result = service.record(request("evt-snap-mine", "snap-mine"), opsUser);

        assertThat(result.get("recorded")).isEqualTo(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> event = (Map<String, Object>) result.get("event");
        assertThat(event.get("appliedSystems")).isEqualTo("[\"L0-DomainRouter\"]");
        assertThat(event.get("scopeKind")).isEqualTo(InsightScopeContext.KIND_SYSTEM);
        assertThat(event.get("systemKey")).isEqualTo("L0-DomainRouter");
    }

    @Test
    void timelineOnlyReturnsOwnScopeRowsForAMixedFinding() {
        when(repository.findByFindingIdOrderByOccurredAtAsc("AIINS-MIXED")).thenReturn(List.of(
                row("evt-theirs", "[\"L2-Dispatcher\"]", InsightScopeContext.KIND_SYSTEM),
                row("evt-mine", "[\"L1-Manager\"]", InsightScopeContext.KIND_SYSTEM)));

        Map<String, Object> timeline = service.timeline("AIINS-MIXED", opsUser);

        // 他域行被过滤：只回自己的行，不回他域任何字段
        assertThat(timeline.get("hasAny")).isEqualTo(true);
        assertThat(timeline.get("eventCount")).isEqualTo(1);
        List<?> events = (List<?>) timeline.get("events");
        assertThat(String.valueOf(events)).contains("evt-mine").doesNotContain("evt-theirs");
    }

    @Test
    void aFindingWithOnlyOtherScopeRowsIsEmptyJustLikeANonexistentOne() {
        when(repository.findByFindingIdOrderByOccurredAtAsc("AIINS-THEIRS")).thenReturn(List.of(
                row("evt-theirs", "[\"L2-Dispatcher\"]", InsightScopeContext.KIND_SYSTEM)));

        Map<String, Object> timeline = service.timeline("AIINS-THEIRS", opsUser);

        // 全他域 ⇒ 与「不存在」同形：空时间线，hasAny=false
        assertThat(timeline.get("hasAny")).isEqualTo(false);
        assertThat(timeline.get("eventCount")).isEqualTo(0);
        assertThat((List<?>) timeline.get("events")).isEmpty();
    }

    @Test
    void recentViewFiltersOtherScopeRowsAndKeepsOwnOnes() {
        when(repository.findTop50ByOrderByOccurredAtDesc()).thenReturn(List.of(
                row("evt-mine", "[\"L1-Manager\"]", InsightScopeContext.KIND_SYSTEM),
                row("evt-theirs", "[\"L2-Dispatcher\"]", InsightScopeContext.KIND_SYSTEM)));

        Map<String, Object> recent = service.recent(opsUser);

        assertThat(recent.get("eventCount")).isEqualTo(1);
        assertThat(recent.get("hasAny")).isEqualTo(true);
        List<?> events = (List<?>) recent.get("events");
        assertThat(String.valueOf(events)).contains("evt-mine").doesNotContain("evt-theirs");
    }

    @Test
    void unknownLegacyRowsAreVisibleOnlyToSuperAdmin() {
        InsightFindingAudit legacy = row("evt-legacy", null, null); // 旧行：无范围元数据
        when(repository.findTop50ByOrderByOccurredAtDesc()).thenReturn(List.of(legacy));

        // 普通运维：不可见（与空 recent 同形）
        Map<String, Object> asOps = service.recent(opsUser);
        assertThat(asOps.get("eventCount")).isEqualTo(0);

        // SUPER_ADMIN：受控留档可见，且明确标注 UNKNOWN
        Map<String, Object> asAdmin = service.recent(principal("SUPER_ADMIN", "root"));
        assertThat(asAdmin.get("eventCount")).isEqualTo(1);
        List<?> events = (List<?>) asAdmin.get("events");
        assertThat(String.valueOf(events)).contains("UNKNOWN");
    }

    @Test
    void corruptedScopeMetadataFailsClosedForNonAdmins() {
        when(repository.findTop50ByOrderByOccurredAtDesc()).thenReturn(List.of(
                row("evt-broken", "{not-json", InsightScopeContext.KIND_AUTHORIZED_SET)));

        Map<String, Object> recent = service.recent(opsUser);
        assertThat(recent.get("eventCount"))
                .as("元数据损坏必须 fail closed，不得回退成「全部可见」")
                .isEqualTo(0);
    }
}
