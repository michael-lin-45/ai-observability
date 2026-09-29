package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.SecurityAuditEvent;
import com.observability.repository.SecurityAuditEventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SecurityAuditServiceTest {

    @Mock
    private SecurityAuditEventRepository repository;

    private SecurityAuditService service;

    @BeforeEach
    void setUp() {
        service = new SecurityAuditService(repository, new ObjectMapper(),
                ClientIdentityResolver.loopbackOnly());
    }

    @Test
    void recordKeepsAllowlistedDetailsAndDropsCredentialMaterial() throws Exception {
        when(repository.save(any(SecurityAuditEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        CurrentUserPrincipal actor = CurrentUserPrincipal.from(com.observability.model.AuthUser.builder()
                .id(91L).username("audit-service-user").displayName("Audit Service User")
                .passwordHash("not-returned").enabled(true).mustChangePassword(false)
                .roles(new java.util.LinkedHashSet<>()).build());

        service.record(actor, "TEST_ADMIN_WRITE", "AUTH_USER", "91", "SUCCESS",
                Map.of("username", "audit-service-user", "password", "runtime-secret",
                        "csrf", "runtime-csrf", "roleCodes", List.of("VIEWER"),
                        "sessionId", "runtime-session"), null);

        ArgumentCaptor<SecurityAuditEvent> captor = ArgumentCaptor.forClass(SecurityAuditEvent.class);
        verify(repository).save(captor.capture());
        String json = captor.getValue().getDetailsJson();
        assertThat(json).contains("VIEWER");
        assertThat(json).doesNotContain("runtime-secret", "runtime-csrf", "runtime-session", "password", "csrf");
        assertThat(new ObjectMapper().readTree(json).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("roleCodes");
    }

    /**
     * A denial that says only "ACCESS_DENIED" cannot be triaged: the audited system key and the
     * machine-readable reason have to survive the allowlist (design §N.2.3, invariant I-10).
     */
    @Test
    void systemScopeDenialsKeepTheAuditedSystemKeyAndReason() throws Exception {
        when(repository.save(any(SecurityAuditEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.record(null, "ACCESS_DENIED", "REQUEST", "/api/v1/logs", "DENIED",
                Map.of("deniedSystemKey", "openjiuwen", "reason", "SYSTEM_SCOPE_NOT_GRANTED"), null);

        ArgumentCaptor<SecurityAuditEvent> captor = ArgumentCaptor.forClass(SecurityAuditEvent.class);
        verify(repository).save(captor.capture());
        assertThat(new ObjectMapper().readTree(captor.getValue().getDetailsJson()).path("deniedSystemKey").asText())
                .isEqualTo("openjiuwen");
        assertThat(new ObjectMapper().readTree(captor.getValue().getDetailsJson()).path("reason").asText())
                .isEqualTo("SYSTEM_SCOPE_NOT_GRANTED");
    }

    @Test
    void valuesOutsideTheSystemKeyAndReasonShapesAreStillRefused() throws Exception {
        when(repository.save(any(SecurityAuditEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.record(null, "ACCESS_DENIED", "REQUEST", "/api/v1/logs", "DENIED",
                Map.of("deniedSystemKey", "openjiuwen; token=" + UUID.randomUUID(),
                        "reason", "customer said: let me in"), null);

        ArgumentCaptor<SecurityAuditEvent> captor = ArgumentCaptor.forClass(SecurityAuditEvent.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getDetailsJson()).doesNotContain("openjiuwen", "customer said", "token=");
    }

    @Test
    void allowlistedKeysRejectRuntimeSecretSentinelsAndBoundCollections() throws Exception {
        when(repository.save(any(SecurityAuditEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        String sentinel = "sentinel-" + UUID.randomUUID();
        service.record(null, "TEST_ADMIN_WRITE", "AUTH_USER", "91", "SUCCESS",
                Map.ofEntries(Map.entry("source", sentinel),
                        Map.entry("username", sentinel),
                        Map.entry("roleCode", sentinel),
                        Map.entry("roleCodes", List.of("VIEWER", sentinel)),
                        Map.entry("permissionCodes", List.of("OBS_METRICS_READ", sentinel)),
                        Map.entry("reason", sentinel),
                        Map.entry("field", sentinel),
                        Map.entry("displayName", sentinel),
                        Map.entry("csrf", sentinel),
                        Map.entry("cookie", sentinel),
                        Map.entry("sessionId", sentinel),
                        Map.entry("authorization", "Bearer " + sentinel),
                        Map.entry("ingestToken", sentinel)), null);

        ArgumentCaptor<SecurityAuditEvent> captor = ArgumentCaptor.forClass(SecurityAuditEvent.class);
        verify(repository).save(captor.capture());
        String json = captor.getValue().getDetailsJson();
        assertThat(json).doesNotContain(sentinel, "Bearer", "displayName", "reason", "field",
                "csrf", "cookie", "session", "authorization", "ingestToken");
        assertThat(new ObjectMapper().readTree(json).size()).isZero();
    }

    @Test
    void clientRequestIdHeadersAreNeverTrustedEvenWhenTheyLookLikeIdsOrPasswords() {
        when(repository.save(any(SecurityAuditEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        String random = UUID.randomUUID().toString().replace("-", "");
        String password = "P" + random + "A9";
        String base64Url = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("token-" + random).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String jwtLike = "eyJhbGciOiJIUzI1NiJ9." + base64Url + "." + random;
        List<String> rejected = List.of(
                random,
                base64Url,
                jwtLike,
                password,
                "req-" + random + "-01");

        for (String candidate : rejected) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader("X-Request-Id", candidate);
            SecurityAuditEvent event = service.record(null, "TEST_ADMIN_WRITE", "AUTH_USER", "91", "SUCCESS",
                    Map.of(), request);
            assertThat(event.getRequestId()).as(candidate).isNotEqualTo(candidate);
            assertThatCode(() -> UUID.fromString(event.getRequestId())).doesNotThrowAnyException();
        }
    }

    @Test
    void serverRequestIdAttributeIsUuidOnlyAndReusedForTheSameRequest() {
        when(repository.save(any(SecurityAuditEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        MockHttpServletRequest generatedRequest = new MockHttpServletRequest();
        generatedRequest.addHeader("X-Request-Id", "req-client-value-must-not-win");
        SecurityAuditEvent generated = service.record(null, "TEST_ADMIN_WRITE", "AUTH_USER", "91", "SUCCESS",
                Map.of(), generatedRequest);
        SecurityAuditEvent reused = service.record(null, "TEST_ADMIN_WRITE", "AUTH_USER", "92", "SUCCESS",
                Map.of(), generatedRequest);
        assertThat(generated.getRequestId()).isNotEqualTo("req-client-value-must-not-win");
        assertThat(generated.getRequestId()).isEqualTo(reused.getRequestId());
        assertThat(generatedRequest.getAttribute("OBS_SECURITY_REQUEST_ID"))
                .isInstanceOf(UUID.class);
        assertThat(generated.getRequestId()).isEqualTo(
                generatedRequest.getAttribute("OBS_SECURITY_REQUEST_ID").toString());

        MockHttpServletRequest trustedRequest = new MockHttpServletRequest();
        UUID trustedId = UUID.randomUUID();
        trustedRequest.setAttribute("OBS_SECURITY_REQUEST_ID", trustedId);
        SecurityAuditEvent trusted = service.record(null, "TEST_ADMIN_WRITE", "AUTH_USER", "93", "SUCCESS",
                Map.of(), trustedRequest);
        assertThat(trusted.getRequestId()).isEqualTo(trustedId.toString());

        MockHttpServletRequest invalidAttribute = new MockHttpServletRequest();
        invalidAttribute.setAttribute("OBS_SECURITY_REQUEST_ID", "req-client-string");
        SecurityAuditEvent regenerated = service.record(null, "TEST_ADMIN_WRITE", "AUTH_USER", "94", "SUCCESS",
                Map.of(), invalidAttribute);
        assertThat(regenerated.getRequestId()).isNotEqualTo("req-client-string");
        assertThat(regenerated.getRequestId()).isEqualTo(
                invalidAttribute.getAttribute("OBS_SECURITY_REQUEST_ID").toString());
        assertThat(invalidAttribute.getAttribute("OBS_SECURITY_REQUEST_ID"))
                .isInstanceOf(UUID.class);
    }

    @Test
    void allowlistedCollectionsEnforceTwentyFourItemsAndSixtyFourCharacterItems() throws Exception {
        when(repository.save(any(SecurityAuditEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        List<String> twentyFour = new ArrayList<>();
        for (int index = 0; index < 24; index++) {
            twentyFour.add("ROLE_BOUNDARY_" + String.format(Locale.ROOT, "%02d", index));
        }
        String item64 = "A" + "B".repeat(63);
        String item65 = "A" + "B".repeat(64);

        SecurityAuditEvent accepted = service.record(null, "TEST_ADMIN_WRITE", "AUTH_ROLE", "91", "SUCCESS",
                Map.of("roleCodes", twentyFour), null);
        JsonNode json = new ObjectMapper().readTree(accepted.getDetailsJson());
        assertThat(json.path("roleCodes")).hasSize(24);

        SecurityAuditEvent maxItem = service.record(null, "TEST_ADMIN_WRITE", "AUTH_ROLE", "91", "SUCCESS",
                Map.of("roleCodes", List.of(item64)), null);
        assertThat(new ObjectMapper().readTree(maxItem.getDetailsJson()).path("roleCodes")).hasSize(1);

        // 上限不再写死 24：它跟着权限目录长度派生（+8 余量）。写死的那版会在加第 25 个权限码时
        // 把整个 permissionCodes 键静默丢掉，看起来像"这次没改权限"（AUTH-D-069）。
        int cap = PermissionCodes.ALL.size() + 8;
        List<String> atCap = new ArrayList<>(twentyFour);
        for (int index = atCap.size(); index < cap; index++) {
            atCap.add("ROLE_BOUNDARY_" + String.format(Locale.ROOT, "%03d", index));
        }
        SecurityAuditEvent boundary = service.record(null, "TEST_ADMIN_WRITE", "AUTH_ROLE", "91", "SUCCESS",
                Map.of("roleCodes", atCap), null);
        assertThat(new ObjectMapper().readTree(boundary.getDetailsJson()).path("roleCodes")).hasSize(cap);

        List<String> overCap = new ArrayList<>(atCap);
        overCap.add("ROLE_BOUNDARY_OVER");
        SecurityAuditEvent tooMany = service.record(null, "TEST_ADMIN_WRITE", "AUTH_ROLE", "91", "SUCCESS",
                Map.of("roleCodes", overCap), null);
        assertThat(new ObjectMapper().readTree(tooMany.getDetailsJson()).size()).isZero();

        SecurityAuditEvent tooLong = service.record(null, "TEST_ADMIN_WRITE", "AUTH_ROLE", "91", "SUCCESS",
                Map.of("roleCodes", List.of(item65)), null);
        assertThat(new ObjectMapper().readTree(tooLong.getDetailsJson()).size()).isZero();
    }

    @Test
    void callerValidatedUppercaseRoleSentinelsRemainRepresentable() throws Exception {
        when(repository.save(any(SecurityAuditEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        String roleSentinel = "SENTINEL_" + UUID.randomUUID().toString()
                .replace("-", "").toUpperCase(Locale.ROOT);

        SecurityAuditEvent event = service.record(null, "TEST_ADMIN_WRITE", "AUTH_ROLE", "91", "SUCCESS",
                Map.of("roleCode", roleSentinel, "roleCodes", List.of(roleSentinel)), null);

        JsonNode json = new ObjectMapper().readTree(event.getDetailsJson());
        assertThat(json.path("roleCode").asText()).isEqualTo(roleSentinel);
        assertThat(json.path("roleCodes").get(0).asText()).isEqualTo(roleSentinel);
    }
}
