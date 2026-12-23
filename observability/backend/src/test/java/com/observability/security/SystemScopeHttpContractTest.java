package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.net.*;
import java.net.http.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Real servlet session/CSRF requests; verifies 403 and audit rather than an envelope code. */
@SpringBootTest(classes=ObservabilityBackendApplication.class,
        webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={"observability.demo.seed-systems=true",
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql", "spring.task.scheduling.enabled=false"})
class SystemScopeHttpContractTest {
    private static HttpRequest.BodyPublisher loginForm(String username, String password) {
        var utf8 = java.nio.charset.StandardCharsets.UTF_8;
        String form = "username=%s&password=%s".formatted(
                URLEncoder.encode(username, utf8), URLEncoder.encode(password, utf8));
        return HttpRequest.BodyPublishers.ofString(form, utf8);
    }

    @DynamicPropertySource static void props(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", () -> "jdbc:h2:mem:scope-http-"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        p.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "scope-admin");
        p.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "A-"+UUID.randomUUID()+"!9");
        p.add("server.address", () -> "127.0.0.1");
    }
    @LocalServerPort int port;
    @Autowired AuthUserRepository users;
    @Autowired com.observability.repository.AnswerFeedbackRepository answerFeedback;
    @Autowired AuthRoleRepository roles;
    @Autowired UserSystemScopeRepository scopes;
    @Autowired SecurityAuditEventRepository audits;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper mapper;
    @Autowired SessionRepository sessions;
    @Autowired com.observability.metrics.SqlMetricQueryAdapter metricPort;
    @Autowired SpanRepository spans;
    @Autowired SessionTurnRepository turns;
    @Autowired AlertEventRepository alertEvents;
    @Autowired com.observability.ingest.ObsSystemRepository systems;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final List<Map<String,Object>> httpEvidence=new ArrayList<>();
    @org.junit.jupiter.api.AfterEach
    void saveSanitizedHttpEvidence(org.junit.jupiter.api.TestInfo info) throws Exception {
        // This auxiliary fixture intentionally includes a producer-q orphan to prove that
        // enrichment must not read it. It must not poison later merged-query integrity tests.
        jdbc.update("DELETE FROM answer_feedback WHERE answer_id = 'visible-scope-answer'");
        jdbc.update("DELETE FROM session_turns WHERE session_id = 'scope-session'");
        jdbc.update("DELETE FROM sessions WHERE session_id = 'scope-session'");
        var output=java.nio.file.Path.of("../../tmp/test/jiuwen-b1-remediation-20261003/http-evidence/"+
                System.getProperty("task1.evidenceRun","run-"+System.currentTimeMillis())+"/http-"+
                info.getTestMethod().orElseThrow().getName()+".json").toAbsolutePath().normalize();
        java.nio.file.Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),httpEvidence);
    }

    @Test
    void auxiliaryReadsRefuseZeroScopeAndSessionAggregatesNeverIncludeAnotherSystem() throws Exception {
        String password="A-"+UUID.randomUUID()+"!9";
        AuthUser user=users.saveAndFlush(AuthUser.builder().username("aux-viewer").displayName("aux-viewer")
                .enabled(true).mustChangePassword(false).passwordHash(encoder.encode(password))
                .createdAt(Instant.now()).updatedAt(Instant.now())
                .roles(Set.of(roles.findByCode("OPERATOR").orElseThrow())).build());
        HttpClient client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        String csrf=mapper.readTree(send(client,"GET","/api/v1/auth/csrf",null,null).body()).path("data").path("token").asText();
        assertThat(client.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .header("Content-Type","application/x-www-form-urlencoded").header("X-XSRF-TOKEN",csrf)
                .POST(loginForm("aux-viewer", password))
                .build(),HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
        org.assertj.core.api.SoftAssertions checks=new org.assertj.core.api.SoftAssertions();
        for(String path:List.of("/api/v1/logs","/api/v1/traces","/api/v1/metrics/clock-skew-rejections",
                "/api/v1/ai/satisfaction","/api/v1/ai/conversion-funnel","/api/v1/ai/agent-performance",
                "/api/v1/ai/tool-stats","/api/v1/ai/token-cost","/api/v1/invocations","/api/v1/metrics/history",
                "/api/v1/metrics/trend", "/api/v1/alerts/events", "/api/v1/business-events/count?event=mbank_page_view")) {
            checks.assertThat(send(client,"GET",path,null,null).statusCode()).as(path).isEqualTo(403);
        }
        scopes.saveAndFlush(ObsUserSystemScope.builder().userId(user.getId()).systemKey("mbank-demo")
                .grantedBy("test").createdAt(Instant.now()).build());
        sessions.saveAndFlush(com.observability.model.Session.builder().systemKey("mbank-demo").producer("p")
                .sessionId("scope-session").userId("visible").startTime(Instant.now()).satisfactionRating("unsatisfied").build());
        sessions.saveAndFlush(com.observability.model.Session.builder().systemKey("other-system").producer("p")
                .sessionId("scope-session").userId("hidden").startTime(Instant.now()).satisfactionRating("unsatisfied")
                .satisfactionReason("hidden-reason").build());
        turns.saveAndFlush(com.observability.model.SessionTurn.builder().systemKey("other-system").producer("p")
                .sessionId("scope-session").turnId("hidden-turn").turnNumber(1).userMessage("hidden-input").timestamp(Instant.now()).build());
        turns.saveAndFlush(com.observability.model.SessionTurn.builder().systemKey("mbank-demo").producer("q")
                .sessionId("scope-session").turnId("hidden-q-turn").turnNumber(0).userMessage("hidden-q-input").timestamp(Instant.now()).build());
        turns.saveAndFlush(com.observability.model.SessionTurn.builder().systemKey("mbank-demo").producer("p")
                .sessionId("scope-session").turnId("visible-turn").turnNumber(2).userMessage("visible-input").timestamp(Instant.now()).build());
        Instant rated = Instant.now().minusSeconds(10);
        answerFeedback.saveAndFlush(com.observability.model.AnswerFeedback.builder()
                .sessionId("scope-session").answerId("visible-scope-answer").userIdHash("a".repeat(64))
                .rating("unsatisfied").createdAt(rated).updatedAt(rated).build());
        JsonNode satisfaction=mapper.readTree(send(client,"GET","/api/v1/ai/satisfaction",null,null).body());
        checks.assertThat(satisfaction.path("data").path("sessionSamples").path("total").asLong()).isEqualTo(1);
        JsonNode lowScore = satisfaction.path("data").path("lowScoreSessions").path(0);
        checks.assertThat(lowScore.path("systemKey").asText()).isEqualTo("mbank-demo");
        checks.assertThat(lowScore.path("userId").asText()).isNotBlank().isNotEqualTo("visible");
        checks.assertThat(lowScore.has("firstQuery")).isFalse();
        checks.assertThat(satisfaction.toString())
                .doesNotContain("hidden-reason", "hidden-input", "hidden-q-input", "visible-input");
        checks.assertThat(satisfaction.path("meta").path("applied_systems").toString()).isEqualTo("[\"mbank-demo\"]");
        JsonNode funnel=mapper.readTree(send(client,"GET","/api/v1/ai/conversion-funnel",null,null).body()).path("data");
        checks.assertThat(funnel.path("stages").get(0).path("count").asLong()).isEqualTo(1);
        Instant now=Instant.now();
        metric("mbank-demo","RUN-011",10,now);
        metric("other-system","RUN-011",900,now);
        JsonNode usageCosts = mapper.readTree(send(client,"GET","/api/v1/ai/token-cost",null,null).body());
        checks.assertThat(usageCosts.toString()).doesNotContain("\"code\":500");
        checks.assertThat(usageCosts.path("code").asInt()).isZero();
        checks.assertThat(usageCosts.path("data").path("totalInput").asLong()).isEqualTo(10);
        checks.assertThat(usageCosts.path("data").hasNonNull("totalOutput")).isFalse();
        checks.assertThat(usageCosts.path("data").hasNonNull("totalCost")).isFalse();
        JsonNode agent=mapper.readTree(send(client,"GET","/api/v1/ai/agent-performance?dimension=llm",null,null).body());
        checks.assertThat(agent.path("data").path("kpis").path("inputTokens").asLong()).isEqualTo(10);
        checks.assertThat(agent.path("data").path("kpis").path("totalTokens").asLong()).isEqualTo(10);
        checks.assertThat(agent.path("data").path("kpis").hasNonNull("outputTokens")).isFalse();
        JsonNode partialTrend=mapper.readTree(send(client,"GET","/api/v1/metrics/trend",null,null).body());
        partialTrend.path("data").path("tokens").forEach(value -> checks.assertThat(value.isNull()).isTrue());
        metric("mbank-demo","RUN-012",5,now);
        // Include a full evaluation bucket after the inserted facts, even if H2 rounds their timestamps.
        String completeWindow = "&from=" + now.minusSeconds(3600) + "&to=" + now.plusSeconds(600);
        JsonNode completeAgent=mapper.readTree(send(client,"GET",
                "/api/v1/ai/agent-performance?dimension=llm" + completeWindow,null,null).body());
        checks.assertThat(completeAgent.path("code").asInt()).isZero();
        checks.assertThat(completeAgent.path("data").path("kpis").path("totalTokens").asLong()).isEqualTo(15);
        tool("mbank-demo","visible-tool",now); tool("other-system","hidden-tool",now);
        JsonNode tool=mapper.readTree(send(client,"GET","/api/v1/ai/tool-stats",null,null).body());
        checks.assertThat(tool.path("code").asInt()).isZero();
        checks.assertThat(tool.path("data").path("kpis").path("totalCalls").asLong()).isEqualTo(1);
        checks.assertThat(tool.toString()).doesNotContain("hidden-tool");
        alertEvents.saveAndFlush(com.observability.model.AlertEvent.builder()
                .ruleId(1L).ruleName("visible-alert").systemKey("mbank-demo")
                .fingerprint("fp-visible-"+UUID.randomUUID()).metricId("RUN-003")
                .severity("WARNING").status("FIRING").triggeredAt(now)
                .observedValue(6000.0).threshold(5000.0).sourceStatus("FRESH").evidenceSource("sql").build());
        alertEvents.saveAndFlush(com.observability.model.AlertEvent.builder()
                .ruleId(1L).ruleName("hidden-alert").systemKey("other-system")
                .fingerprint("fp-hidden-"+UUID.randomUUID()).metricId("RUN-003")
                .severity("WARNING").status("FIRING").triggeredAt(now)
                .observedValue(9000.0).threshold(5000.0).sourceStatus("FRESH").evidenceSource("sql").build());
        JsonNode scopedEvents=mapper.readTree(send(client,"GET","/api/v1/alerts/events",null,null).body());
        checks.assertThat(scopedEvents.path("code").asInt()).isZero();
        checks.assertThat(scopedEvents.path("meta").path("applied_systems").toString()).isEqualTo("[\"mbank-demo\"]");
        checks.assertThat(scopedEvents.toString()).contains("visible-alert").doesNotContain("hidden-alert");
        for(String path:List.of("/api/v1/business-events/count?event=mbank_page_view","/api/v1/invocations")) {
            JsonNode unavailable=mapper.readTree(send(client,"GET",path,null,null).body());
            checks.assertThat(unavailable.path("meta").path("sourceStatus").asText()).isEqualTo("UNAVAILABLE");
            checks.assertThat(unavailable.hasNonNull("data")).isFalse();
        }
        JsonNode history=mapper.readTree(send(client,"GET","/api/v1/metrics/history",null,null).body());
        checks.assertThat(history.path("code").asInt()).isZero();
        checks.assertThat(history.toString()).doesNotContain("900.0","other-system");
        checks.assertAll();
    }
    @Test
    void controlledGrantAndRevokeAuditTheAccountSystemActionAndOutcome() throws Exception {
        String password="A-"+UUID.randomUUID()+"!9";
        AuthUser actor=users.saveAndFlush(AuthUser.builder().username("scope-operator").displayName("scope-operator")
                .enabled(true).mustChangePassword(false).passwordHash(encoder.encode(password))
                .createdAt(Instant.now()).updatedAt(Instant.now()).roles(Set.of(roles.findByCode("SUPER_ADMIN").orElseThrow())).build());
        HttpClient client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        String csrf=mapper.readTree(send(client,"GET","/api/v1/auth/csrf",null,null).body()).path("data").path("token").asText();
        assertThat(client.send(HttpRequest.newBuilder(uri("/api/v1/auth/login")).header("Content-Type","application/x-www-form-urlencoded")
                .header("X-XSRF-TOKEN",csrf).POST(HttpRequest.BodyPublishers.ofString("username=scope-operator&password="+
                        URLEncoder.encode(password,java.nio.charset.StandardCharsets.UTF_8))).build(),HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
        csrf=mapper.readTree(send(client,"GET","/api/v1/auth/csrf",null,null).body()).path("data").path("token").asText();
        assertThat(send(client,"POST","/api/v1/admin/system-scope","{\"userId\":"+actor.getId()+",\"systemKey\":\"mbank-demo\"}",csrf).statusCode()).isEqualTo(200);
        assertThat(send(client,"DELETE","/api/v1/admin/system-scope?userId="+actor.getId()+"&systemKey=mbank-demo",null,csrf).statusCode()).isEqualTo(200);
        assertThat(send(client,"POST","/api/v1/admin/system-scope","{\"userId\":"+actor.getId()+",\"systemKey\":\"unknown-system\"}",csrf).statusCode()).isEqualTo(400);
        for(String action:List.of("SYSTEM_SCOPE_GRANT","SYSTEM_SCOPE_REVOKE")) {
            assertThat(audits.findAll()).anySatisfy(event -> {
                assertThat(event.getActorUserId()).isEqualTo(actor.getId()); assertThat(event.getAction()).isEqualTo(action);
                assertThat(event.getTargetId()).isEqualTo(actor.getId().toString()); assertThat(event.getOutcome()).isEqualTo("SUCCESS");
                assertThat(event.getDetailsJson()).contains("mbank-demo");
            });
        }
        assertThat(audits.findAll()).anySatisfy(event -> {
            assertThat(event.getAction()).isEqualTo("SYSTEM_SCOPE_GRANT");assertThat(event.getTargetId()).isEqualTo(actor.getId().toString());
            assertThat(event.getOutcome()).isEqualTo("DENIED");assertThat(event.getDetailsJson()).contains("unknown-system");
        });
    }

    @Test
    void meProjectsOnlyReadableSystemsAndZeroOrExplicitUnauthorizedRequestsAre403() throws Exception {
        String password="A-"+UUID.randomUUID()+"!9";
        AuthUser user=users.saveAndFlush(AuthUser.builder().username("scope-viewer")
                .displayName("scope-viewer").enabled(true).mustChangePassword(false)
                .passwordHash(encoder.encode(password)).createdAt(Instant.now()).updatedAt(Instant.now())
                .roles(Set.of(roles.findByCode("VIEWER").orElseThrow())).build());
        HttpClient client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        String csrf=mapper.readTree(send(client,"GET","/api/v1/auth/csrf",null,null).body()).path("data").path("token").asText();
        HttpResponse<String> login=client.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .header("Content-Type","application/x-www-form-urlencoded").header("X-XSRF-TOKEN",csrf)
                .POST(loginForm("scope-viewer", password))
                .build(),HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(send(client,"GET","/api/v1/metrics/query?metricId=RUN-005",null,null).statusCode()).isEqualTo(403);
        csrf=mapper.readTree(send(client,"GET","/api/v1/auth/csrf",null,null).body()).path("data").path("token").asText();
        assertThat(send(client,"POST","/api/v1/metrics/query/batch","{\"metricIds\":[\"RUN-005\"]}",csrf).statusCode()).isEqualTo(403);
        scopes.saveAndFlush(ObsUserSystemScope.builder().userId(user.getId()).systemKey("mbank-demo")
                .grantedBy("test").createdAt(Instant.now()).build());
        var second=new com.observability.ingest.ObsSystem();second.setSystemKey("scope-second");
        second.setDisplayName("isolated fixture system");second.setStatus("ACTIVE");second.setMappingProfile("legacy-default-v1");
        second.setResourceServiceNames("[]");second.setCreatedAt(Instant.now());second.setUpdatedAt(Instant.now());systems.saveAndFlush(second);
        scopes.saveAndFlush(ObsUserSystemScope.builder().userId(user.getId()).systemKey("scope-second")
                .grantedBy("test").createdAt(Instant.now()).build());
        JsonNode me=mapper.readTree(send(client,"GET","/api/v1/auth/me",null,null).body()).path("data");
        assertThat(me.path("readableSystemKeys").toString()).isEqualTo("[\"mbank-demo\",\"scope-second\"]");
        assertThat(me.path("systemScopeRevision").asText()).isEqualTo(java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(me.path("readableSystemKeys").toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        Instant metricAt=Instant.now().minusSeconds(1800);metric("mbank-demo","RUN-011",7,metricAt);metric("scope-second","RUN-011",700,metricAt);
        JsonNode batch=mapper.readTree(send(client,"POST","/api/v1/metrics/query/batch",
                "{\"metricIds\":[\"RUN-011\"],\"systemKey\":\"mbank-demo\",\"from\":\""+metricAt.minusSeconds(300)+"\",\"to\":\""+metricAt.plusSeconds(300)+"\"}",csrf).body());
        assertThat(batch.path("meta").path("applied_systems").toString()).isEqualTo("[\"mbank-demo\"]");
        JsonNode points=batch.path("data").path("RUN-011").path("points");assertThat(points.size()).isPositive();
        points.forEach(point -> {
            assertThat(point.path("systemKey").asText()).isEqualTo("mbank-demo");
            assertThat(point.path("value").asDouble()).isEqualTo(7.0);
        });
        JsonNode waitingBatch=mapper.readTree(send(client,"POST","/api/v1/metrics/query/batch",
                "{\"metricIds\":[\"GOV-016\"]}",csrf).body());
        assertThat(waitingBatch.path("meta").path("applied_systems").toString()).isEqualTo("[\"mbank-demo\",\"scope-second\"]");
        JsonNode waitingStates=waitingBatch.path("data").path("GOV-016").path("source_states");
        assertThat(waitingStates.size()).isEqualTo(2);
        assertThat(waitingStates.path("mbank-demo").asText()).isEqualTo("WAITING_EXTERNAL");
        assertThat(waitingStates.path("scope-second").asText()).isEqualTo("WAITING_EXTERNAL");
        Instant percentAt=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(900);
        String percentMetric = "REL-003";
        percent("mbank-demo", percentMetric, 1.4, percentAt, Instant.now());
        percent("mbank-demo", percentMetric, 0.9, percentAt.plusSeconds(300), Instant.now());
        String percentRange="&from="+percentAt.minusSeconds(600)+"&to="+percentAt+"&step=5m";
        // AGT-002 uses settled-turn facts; a raw gauge cannot supply a missing settled turn.
        percent("mbank-demo", "AGT-002", 0.4, percentAt, Instant.now());
        JsonNode nativeCohort = mapper.readTree(send(client, "GET",
                "/api/v1/metrics/query?metricId=AGT-002&systemKey=mbank-demo"+percentRange, null, null).body());
        assertThat(nativeCohort.path("meta").path("applied_systems").toString()).isEqualTo("[\"mbank-demo\"]");
        assertThat(nativeCohort.path("data").path("status").asText()).isEqualTo("NO_DATA");
        assertThat(nativeCohort.path("data").path("source").asText()).isEqualTo("settled-turn-push-v1");
        assertThat(nativeCohort.path("data").path("points").size()).isZero();
        // WP-6 resolves settled-turn facts for every authorized system, even a non-bank fixture.
        percent("scope-second", "AGT-002", 0.95, percentAt, Instant.now());
        JsonNode otherCohort = mapper.readTree(send(client, "GET",
                "/api/v1/metrics/query?metricId=AGT-002&systemKey=scope-second"+percentRange, null, null).body());
        assertThat(otherCohort.path("meta").path("applied_systems").toString()).isEqualTo("[\"scope-second\"]");
        assertThat(otherCohort.path("data").path("status").asText()).isEqualTo("NO_DATA");
        assertThat(otherCohort.path("data").path("source").asText()).isEqualTo("settled-turn-push-v1");
        assertThat(otherCohort.path("data").path("points").size()).isZero();
        JsonNode invalid=mapper.readTree(send(client,"GET","/api/v1/metrics/query?metricId="+percentMetric+percentRange,null,null).body()).path("data");
        assertThat(invalid.path("points").size()).isZero();
        assertThat(invalid.path("status").asText()).isEqualTo("NO_DATA");
        assertThat(invalid.path("source_states").size()).isEqualTo(2);
        assertThat(invalid.path("source_states").path("mbank-demo").asText()).isEqualTo("NO_DATA");
        assertThat(invalid.path("source_states").path("scope-second").asText()).isEqualTo("NO_DATA");
        percent("scope-second", percentMetric, 0.6,percentAt,Instant.now().minusSeconds(2000));
        String percentBody="{\"metricIds\":[\""+percentMetric+"\"],\"from\":\""+percentAt.minusSeconds(600)+"\",\"to\":\""+percentAt+"\",\"step\":\"5m\"}";
        JsonNode partial=mapper.readTree(send(client,"POST","/api/v1/metrics/query/batch",percentBody,csrf).body()).path("data").path(percentMetric);
        assertThat(partial.path("source_states").size()).isEqualTo(2);
        assertThat(partial.path("source_states").path("mbank-demo").asText()).isEqualTo("NO_DATA");
        assertThat(partial.path("source_states").path("scope-second").asText()).isEqualTo("STALE");
        assertThat(partial.path("status").asText()).isEqualTo("STALE");
        assertThat(partial.path("points").size()).isPositive();
        partial.path("points").forEach(p -> {
            assertThat(p.path("systemKey").asText()).isEqualTo("scope-second");
            assertThat(p.path("value").asDouble()).isEqualTo(0.6);
        });
        percent("mbank-demo", percentMetric, 0.4,percentAt.minusSeconds(300),Instant.now());
        JsonNode older=mapper.readTree(send(client,"POST","/api/v1/metrics/query/batch",percentBody,csrf).body()).path("data").path(percentMetric);
        assertThat(older.path("source_states").size()).isEqualTo(2);
        assertThat(older.path("source_states").path("mbank-demo").asText()).isEqualTo("STALE");
        assertThat(older.path("source_states").path("scope-second").asText()).isEqualTo("STALE");
        Map<String, Double> valuesBySystem = new HashMap<>();
        older.path("points").forEach(point -> valuesBySystem.put(
                point.path("systemKey").asText(), point.path("value").asDouble()));
        assertThat(older.path("points").size()).isEqualTo(2);
        assertThat(valuesBySystem).containsExactlyInAnyOrderEntriesOf(Map.of("mbank-demo", 0.4, "scope-second", 0.6));
        tool("other-system","hidden-trace",Instant.now());
        tool("mbank-demo","only-bank",Instant.now());
        String bankTrace = "/api/v1/traces/tool-only-bank?includeProcess=true&systemKey=";
        assertThat(send(client,"GET",bankTrace+"mbank-demo",null,null).statusCode()).isEqualTo(200);
        var wrongSystem = send(client,"GET",bankTrace+"scope-second",null,null);
        assertThat(wrongSystem.statusCode()).isEqualTo(404);
        var denied=send(client,"GET","/api/v1/traces/tool-hidden-trace",null,null);
        var missing=send(client,"GET","/api/v1/traces/missing-trace",null,null);
        assertThat(denied.statusCode()).isEqualTo(404);
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(denied.body()).isEqualTo(missing.body());
        assertThat(wrongSystem.body()).isEqualTo(missing.body());
        assertThat(send(client,"POST","/api/v1/metrics/query/batch",
                "{\"metricIds\":[\"RUN-005\"],\"systemKey\":\"other-system\"}",csrf).statusCode()).isEqualTo(403);
        // TC-QRY-06: existing readable values must not leak via unknown-key fallback.
        for (String path : List.of("/api/v1/metrics/query?metricId=RUN-011&systemKey=not-exist",
                "/api/v1/traces?systemKey=not-exist", "/api/v1/sessions?systemKey=not-exist",
                "/api/v1/logs?systemKey=not-exist")) {
            var unknown = send(client, "GET", path, null, null);
            assertThat(unknown.statusCode()).as(path).isEqualTo(403);
            JsonNode refusal = mapper.readTree(unknown.body());
            assertThat(refusal.path("message").asText()).isNotBlank();
            assertThat(refusal.hasNonNull("data")).as("no authorized-data fallback").isFalse();
        }
        var unknownBatch = send(client, "POST", "/api/v1/metrics/query/batch",
                "{\"metricIds\":[\"RUN-011\"],\"systemKey\":\"not-exist\"}", csrf);
        assertThat(unknownBatch.statusCode()).isEqualTo(403);
        assertThat(mapper.readTree(unknownBatch.body()).hasNonNull("data")).isFalse();
        assertThat(audits.findAll()).anySatisfy(event -> {
            assertThat(event.getActorUserId()).isEqualTo(user.getId());
            assertThat(event.getAction()).isEqualTo("ACCESS_DENIED");
        });
        Instant cycle = metricAt.minusSeconds(3600);
        metric("mbank-demo","RUN-011",7,cycle);
        metric("scope-second","RUN-011",11,cycle);
        String range = "from="+cycle.minusSeconds(300)+"&to="+cycle.plusSeconds(300);
        for (int phase = 0; phase < 3; phase++) {
            if (phase == 1) {
                scopes.deleteAll(scopes.findByUserIdOrderBySystemKeyAsc(user.getId()).stream()
                        .filter(s -> "scope-second".equals(s.getSystemKey())).toList());
                scopes.flush();
                assertThat(send(client,"GET","/api/v1/metrics/query?metricId=RUN-011&systemKey=scope-second&"+range,null,null)
                        .statusCode()).isEqualTo(403);
            } else if (phase == 2) {
                scopes.saveAndFlush(ObsUserSystemScope.builder().userId(user.getId()).systemKey("scope-second")
                        .grantedBy("test").createdAt(Instant.now()).build());
            }
            var one = mapper.readTree(send(client,"GET","/api/v1/metrics/query?metricId=RUN-011&"+range,null,null).body());
            var many = mapper.readTree(send(client,"POST","/api/v1/metrics/query/batch",
                    "{\"metricIds\":[\"RUN-011\"],\"from\":\""+cycle.minusSeconds(300)+"\",\"to\":\""+cycle.plusSeconds(300)+"\"}",csrf).body());
            var single = one.at("/data/points");
            assertThat(single).isEqualTo(many.at("/data/RUN-011/points"));
            double observed = 0;
            for (var point : single) observed += point.path("value").asDouble();
            assertThat(observed).as("scope phase %s",phase).isEqualTo(phase == 1 ? 7d : 18d);
        }
        scopes.deleteAll(scopes.findByUserIdOrderBySystemKeyAsc(user.getId())); scopes.flush();
        JsonNode revoked=mapper.readTree(send(client,"GET","/api/v1/auth/me",null,null).body()).path("data");
        assertThat(revoked.path("readableSystemKeys").toString()).isEqualTo("[]");
        assertThat(revoked.path("systemScopeRevision").asText()).isNotEqualTo(me.path("systemScopeRevision").asText());
    }
    private void metric(String system,String id,double value,Instant at) {
        var catalog=new com.observability.metrics.BackendMetricCatalog();
        var q=catalog.governQuery(id,null,at.minusSeconds(60),at,"5m",Map.of());
        metricPort.ingest(com.observability.metrics.MetricObservation.createRaw(id,q.canonicalName(),
                at.minusSeconds(60),at,"1m",value,null,null,null,null,null,List.of(),List.of(),
                Map.of("model","scope-model","gen_ai.token.type","RUN-011".equals(id)?"input":"output"),com.observability.metrics.MetricInstrument.COUNTER,
                com.observability.metrics.MetricAggregationTemporality.DELTA,"fixture",com.observability.metrics.MetricDataStatus.FRESH,at).withSystemKey(system));
    }
    private void percent(String system, String metricId, double value, Instant at, Instant observed) {
        var catalog=new com.observability.metrics.BackendMetricCatalog();
        var q=catalog.governQuery(metricId,null,at.minusSeconds(300),at,"5m",Map.of());
        metricPort.ingest(com.observability.metrics.MetricObservation.createRaw(metricId,q.canonicalName(),
                at.minusSeconds(300),at,"5m",value,null,null,null,null,null,List.of(),List.of(),q.tags(),
                com.observability.metrics.MetricInstrument.GAUGE,com.observability.metrics.MetricAggregationTemporality.DELTA,
                "percent-fixture",com.observability.metrics.MetricDataStatus.FRESH,observed).withSystemKey(system));
    }
    private void tool(String system,String name,Instant at) {
        com.observability.model.SpanEntity s=new com.observability.model.SpanEntity();
        s.setSystemKey(system);s.setTraceId("tool-"+name);s.setSpanId("tool-"+name);s.setOperationName("tool."+name);
        s.setKind("TOOL");s.setStartTime(at);s.setEndTime(at.plusMillis(12));s.setDurationMs(12L);s.setStatusCode("OK");
        s.setAttributes("{\"tool.name\":\""+name+"\"}");spans.saveAndFlush(s);
    }
    private URI uri(String path) { return URI.create("http://127.0.0.1:"+port+path); }
    private HttpResponse<String> send(HttpClient c,String method,String path,String body,String csrf) throws Exception {
        HttpRequest.Builder r=HttpRequest.newBuilder(uri(path));
        if(csrf!=null) r.header("X-XSRF-TOKEN",csrf);
        if(body!=null) r.header("Content-Type","application/json");
        r.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body));
        var response=c.send(r.build(),HttpResponse.BodyHandlers.ofString());
        if(!path.equals("/api/v1/auth/csrf")) httpEvidence.add(Map.of("method",method,"path",path,
                "status",response.statusCode(),"body",mapper.readTree(response.body())));
        return response;
    }
}
