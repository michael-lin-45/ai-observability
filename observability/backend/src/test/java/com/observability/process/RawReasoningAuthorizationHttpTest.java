package com.observability.process;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = ObservabilityBackendApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"observability.demo.seed-systems=true","spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false", "spring.task.scheduling.enabled=false",
                "management.server.port=0", "server.address=127.0.0.1", "spring.data.redis.port=1",
                "spring.data.redis.connect-timeout=50ms", "spring.data.redis.timeout=50ms"})
@Import(RawReasoningAuthorizationHttpTest.FixtureConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RawReasoningAuthorizationHttpTest {
    private static final String RUN = UUID.randomUUID().toString();
    private static final String PASSWORD = "P-" + RUN + "!9a";
    private static final String SYSTEM = "mbank-demo";
    private static final String PATH = "/api/v1/traces/raw-boundary-fixture";
    private static final String MARKER = "TEST_ONLY-raw-window-合成";
    private static final byte[] PAYLOAD = MARKER.getBytes(StandardCharsets.UTF_8);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:raw-boundary-" + RUN
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "fixture-raw-bootstrap");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> PASSWORD);
    }

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired AuthPermissionRepository permissions;
    @Autowired PasswordEncoder encoder;
    @Autowired FixtureEndpoints fixture;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void prepare() {
        fixture.current = null;
        fixture.clock.now = Instant.now();
        permissions.saveAndFlush(AuthPermission.builder().code(RawReasoningSessionAccess.RAW_READ)
                .name("TEST_ONLY RAW").permissionGroup("fixture").displayOrder(999).build());
    }

    @Test
    void authenticatesOwnerSessionAndRequiresBothPersistedGrants() throws Exception {
        assertThat(request(PATH, null).statusCode()).isEqualTo(401);
        assertThat(request(PATH + "?prepare=true", login(user(false, true).name())).statusCode()).isEqualTo(403);
        assertThat(request(PATH + "?prepare=true", login(user(true, false).name())).statusCode()).isEqualTo(403);
        var actor = user(true, true);
        String owner = login(actor.name());
        assertThat(request(PATH + "?prepare=true", owner).statusCode()).isEqualTo(204);
        assertThat(request(PATH, login(actor.name())).statusCode()).isEqualTo(404);
        assertThat(request(PATH + "?prepare=true", owner).statusCode()).isEqualTo(409);
        var positive = request(PATH, owner);
        assertThat(positive.statusCode()).isEqualTo(200);
        assertThat(positive.headers().firstValue("cache-control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        assertThat(positive.body()).isEqualTo(Integer.toString(PAYLOAD.length)).doesNotContain(MARKER);
        assertThat(fixture.current.transport.bytes.get()).isEqualTo(PAYLOAD.length);
    }

    enum Fault { RAW_GRANT, SYSTEM_GRANT, DEADLINE, LOGOUT, RAW_AT_WRITE, SYSTEM_AT_WRITE }

    @ParameterizedTest
    @EnumSource(Fault.class)
    void revokeWhileReadyWaitIsBlockedPreventsTransportAcceptance(Fault fault) throws Exception {
        var actor = user(true, true);
        String owner = login(actor.name());
        assertThat(request(PATH + "?prepare=true&block=true", owner).statusCode()).isEqualTo(204);
        var current = fixture.current;
        var pending = client.sendAsync(get(PATH, owner), HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(current.transport.entered.await(6, TimeUnit.SECONDS)).isTrue();
            switch (fault) {
                case RAW_GRANT, RAW_AT_WRITE -> jdbc.update("DELETE FROM auth_role_permission WHERE role_id=? AND permission_code=?",
                        actor.roleId(), RawReasoningSessionAccess.RAW_READ);
                case SYSTEM_GRANT, SYSTEM_AT_WRITE -> jdbc.update("DELETE FROM obs_user_system_scope WHERE user_id=?", actor.id());
                case DEADLINE -> fixture.clock.now = fixture.clock.now.plus(Duration.ofMinutes(15));
                case LOGOUT -> logout(owner);
            }
            if (fault == Fault.RAW_AT_WRITE || fault == Fault.SYSTEM_AT_WRITE) {
                // Let the request's own send check see the DB change. A separate watcher
                // must not invalidate the window first and hide a stale grant in this request.
                current.transport.release.countDown();
            } else {
                assertThat(current.window.revalidate()).isFalse();
            }
            var denied = pending.get(8, TimeUnit.SECONDS);
            assertThat(denied.statusCode()).isEqualTo(403);
            assertThat(denied.body()).doesNotContain(MARKER);
            assertThat(current.transport.bytes.get()).isZero();
            assertThat(current.transport.aborted.getCount()).isZero();
            assertThat(current.window.closeReason()).isEqualTo(fault == Fault.DEADLINE
                    ? RawReasoningWindow.CloseReason.EXPIRED : RawReasoningWindow.CloseReason.REVOKED);
        } finally {
            current.transport.release.countDown();
        }
    }

    private record Actor(String name, long id, long roleId) { }

    private Actor user(boolean raw, boolean system) {
        String name = "raw-" + UUID.randomUUID();
        Set<AuthPermission> grants = new LinkedHashSet<>();
        grants.add(permissions.findById(PermissionCodes.OBS_TRACE_READ).orElseThrow());
        if (raw) {
            grants.add(permissions.findById(RawReasoningSessionAccess.RAW_READ).orElseThrow());
        }
        var role = roles.saveAndFlush(AuthRole.builder().code(name).name(name).permissions(grants).build());
        var user = users.saveAndFlush(AuthUser.builder().username(name).displayName(name)
                .enabled(true).passwordHash(encoder.encode(PASSWORD)).roles(Set.of(role)).build());
        if (system) {
            jdbc.update("INSERT INTO obs_user_system_scope(user_id,system_key,granted_by,created_at) "
                    + "VALUES(?,?,'test-fixture',CURRENT_TIMESTAMP)", user.getId(), SYSTEM);
        }
        return new Actor(name, user.getId(), role.getId());
    }

    private String login(String user) throws Exception {
        var csrf = request("/api/v1/auth/csrf", null);
        String token = mapper.readTree(csrf.body()).at("/data/token").asText();
        var login = client.send(HttpRequest.newBuilder(uri("/api/v1/auth/login")).timeout(Duration.ofSeconds(10))
                .header("Cookie", cookie(csrf, "XSRF-TOKEN")).header("X-XSRF-TOKEN", token)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=" + user + "&password="
                        + URLEncoder.encode(PASSWORD, StandardCharsets.UTF_8))).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        return cookie(login, "OBSSESSION");
    }

    private void logout(String session) throws Exception {
        var csrf = request("/api/v1/auth/csrf", session);
        String token = mapper.readTree(csrf.body()).at("/data/token").asText();
        var logout = client.send(HttpRequest.newBuilder(uri("/api/v1/auth/logout")).timeout(Duration.ofSeconds(10))
                .header("Cookie", session + "; " + cookie(csrf, "XSRF-TOKEN"))
                .header("X-XSRF-TOKEN", token).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(logout.statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> request(String path, String session) throws Exception {
        return client.send(get(path, session), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest get(String path, String session) {
        var request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(12)).GET();
        if (session != null) request.header("Cookie", session);
        return request.build();
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static String cookie(HttpResponse<?> response, String name) {
        return response.headers().allValues("set-cookie").stream().filter(value -> value.startsWith(name + "="))
                .map(value -> value.split(";", 2)[0]).findFirst().orElseThrow();
    }

    @TestConfiguration
    static class FixtureConfiguration {
        @Bean FixtureEndpoints rawFixture(AuthUserRepository users, SystemScopeService scopes, SessionRegistry sessions) {
            return new FixtureEndpoints(new RawReasoningSessionAccess(users, scopes, sessions, Clock.systemUTC()));
        }
    }

    private record Prepared(RawReasoningWindow.Binding binding, RawReasoningWindow window,
                            ControlledTransport transport) { }

    @TestComponent
    @RestController
    static class FixtureEndpoints {
        private final RawReasoningSessionAccess access;
        private final MutableClock clock = new MutableClock();
        private volatile Prepared current;

        FixtureEndpoints(RawReasoningSessionAccess access) { this.access = access; }

        @GetMapping(PATH)
        ResponseEntity<String> probe(@AuthenticationPrincipal CurrentUserPrincipal user, HttpServletRequest request,
                                     @RequestParam(defaultValue = "false") boolean prepare,
                                     @RequestParam(defaultValue = "false") boolean block) throws IOException {
            var session = request.getSession(false);
            if (user == null || session == null) return result(401, "");
            var binding = new RawReasoningWindow.Binding(user.getUserId().toString(), session.getId(), SYSTEM,
                    "test-profile", "test-trace", "test-invocation");
            if (prepare) {
                if (current != null) return result(409, "");
                var window = new RawReasoningWindow(true, binding, clock.instant().plusSeconds(3_600),
                        clock, access.bind(user, session));
                if (!window.claim(binding, true) || !window.append(binding, PAYLOAD, true)) return result(403, "");
                current = new Prepared(binding, window, new ControlledTransport(block));
                return result(204, "");
            }
            Prepared prepared = current;
            if (prepared == null || !prepared.binding.equals(binding)) return result(404, "");
            var reader = prepared.window.connect(binding, prepared.transport);
            if (reader == null) return result(403, "");
            try {
                var delivery = prepared.window.send(binding, reader);
                return delivery == null ? result(403, "") : result(200, Integer.toString(delivery.newBytes()));
            } finally {
                prepared.window.disconnect(binding, reader);
            }
        }

        private static ResponseEntity<String> result(int status, String body) {
            return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
        }
    }

    private static final class ControlledTransport implements RawReasoningWindow.Transport {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release;
        final CountDownLatch aborted = new CountDownLatch(1);
        final AtomicInteger bytes = new AtomicInteger();

        ControlledTransport(boolean block) { release = new CountDownLatch(block ? 1 : 0); }
        @Override public boolean awaitReady() throws IOException {
            entered.countDown();
            try {
                return release.await(8, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("fixture interrupted");
            }
        }
        @Override public int writeReady(byte[] source, int offset, int count) { bytes.addAndGet(count); return count; }
        @Override public void abort() { aborted.countDown(); release.countDown(); }
    }

    private static final class MutableClock extends Clock {
        volatile Instant now = Instant.now();
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
