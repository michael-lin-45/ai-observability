package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthUser;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.service.RedisMetricsService;
import com.google.protobuf.ByteString;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.InstrumentationScope;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.resource.v1.Resource;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import io.opentelemetry.proto.trace.v1.Span;
import io.opentelemetry.proto.trace.v1.Status;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes=ObservabilityBackendApplication.class, webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"observability.demo.seed-systems=true", "server.address=127.0.0.1", "management.server.port=-1",
                "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
                "spring.task.scheduling.enabled=false"})
class DifyNativeRunHttpTest {
    private static final String SYSTEM = "m7-dify-native-test";
    private static final boolean HOT = Boolean.getBoolean("dify.sample.hot");
    private static Path manifest;
    private static final String TENANT = System.getProperty("dify.sample.tenant", "10000000-0000-0000-0000-000000000001");
    private static final String APP = "10000000-0000-0000-0000-000000000002";
    private static final String RELEASE = "10000000-0000-0000-0000-000000000003";
    private static final String NEXT_RELEASE = "10000000-0000-0000-0000-000000000004";
    private static final String TRACE = "10000000000000000000000000000001";
    private static final String FORGED = "10000000000000000000000000000002";
    private static final String WRONG_PARENT = "10000000000000000000000000000003";
    private static final String WRONG_SCOPE = "10000000000000000000000000000004";
    private static final String LEGACY = "10000000000000000000000000000005";
    private static final String RUNS = "/api/v1/graph-runs";
    private static final String NATIVE = newSecret(), GRAPH = newSecret(), SHARED = newSecret();
    private static final String VIEWER = newSecret(), BOOT = newSecret();
    private static final String DATABASE = "jdbc:h2:mem:dflink2-" + UUID.randomUUID()
            + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

    @DynamicPropertySource static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DATABASE);
        registry.add("OBS_INGEST_SYSTEMS", () -> SYSTEM);
        registry.add("OBS_INGEST_TOKEN", () -> SHARED);
        registry.add("OBS_INGEST_WRITERS", () -> fingerprint(NATIVE) + ":" + SYSTEM + ":df-native,"
                + fingerprint(GRAPH) + ":" + SYSTEM + ":df-agent");
        registry.add("obs.graph.writer-bindings", () -> SYSTEM + ":df-agent");
        String app = System.getProperty("dify.sample.app");
        String release = System.getProperty("dify.sample.release");
        if (HOT) {
            try {
                manifest = java.nio.file.Files.createTempDirectory("dify-lease-").toRealPath().resolve("lease.json");
                DifyNativeManifestTest.secureDirectory(manifest.getParent());
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            registry.add("obs.dify.native-manifest", () -> manifest.toString());
        }
        registry.add("obs.dify.native-source", () -> HOT
                ? String.join(",", SYSTEM, TENANT, "-", "-", "fixture-a", "dify-native-export", "-", "-")
                : String.join(",", SYSTEM, TENANT,
                app == null ? APP : APP + "+" + APP + "+" + app,
                RELEASE + "+" + NEXT_RELEASE + (release == null ? "" : "+" + release),
                "fixture-a", "dify-native-export", "-", "-"));
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "dflink2-admin");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOT);
    }

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.observability.repository.SpanRepository spanRepository;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired PasswordEncoder encoder;
    @MockBean RedisMetricsService redis;
    private final HttpClient human = HttpClient.newBuilder()
            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
    private final HttpClient machine = HttpClient.newHttpClient();

    @Test void resolvesOnlyWriterScopedExactTraceAndUniqueAuthoritativeRun() throws Exception {
        assertThat(jdbc.getDataSource()).isNotNull();
        register();
        var user = users.saveAndFlush(AuthUser.builder().username("dflink2-viewer").displayName("Dify viewer")
                .enabled(true).mustChangePassword(false).passwordHash(encoder.encode(VIEWER))
                .createdAt(Instant.now()).updatedAt(Instant.now())
                .roles(Set.of(roles.findByCode("VIEWER").orElseThrow())).build());
        jdbc.update("insert into obs_user_system_scope(user_id,system_key,granted_by,created_at) values(?,?,?,?)",
                user.getId(), SYSTEM, "dflink2", Instant.now());
        var csrf = get("/api/v1/auth/csrf", 200);
        var incoming = HttpRequest.newBuilder(uri("/api/v1/auth/login")).header("X-XSRF-TOKEN", csrf.path("token").asText())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=dflink2-viewer&password="
                        + URLEncoder.encode(VIEWER, StandardCharsets.UTF_8))).build();
        assertThat(human.send(incoming, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);

        if (HOT) {
            try {
                verifyHotReload();
            } finally {
                java.nio.file.Files.deleteIfExists(manifest);
                java.nio.file.Files.delete(manifest.getParent());
            }
            return;
        }
        var rows = mapper.createArrayNode();
        rows.addObject().put("executionId", "execution-1").put("nodeId", "start").put("index", 1)
                .putNull("predecessorNodeId");
        var body = publish("fixture-graph", "definition-a", "fixture-run", "succeeded", 1, rows);
        var lookup = Map.of("systemKey", SYSTEM, "runId", "fixture-run");
        assertThat(post(RUNS + "/lookup", lookup, SHARED, 403).path("found").isMissingNode()).isTrue();
        assertThat(post(RUNS + "/lookup", lookup, GRAPH, 200).path("run").path("difySource"))
                .isEqualTo(body.path("difySource"));
        var conflict = body.deepCopy();
        ((ObjectNode) conflict.path("difySource")).put("tenant", APP);
        post(RUNS, conflict, GRAPH, 409);
        conflict.put("runId", "wrong-domain-new-run");
        post(RUNS, conflict, GRAPH, 403);

        post("/v1/traces", controlled(FORGED, "df-agent", TENANT, "0000000000000003"), GRAPH, 200);
        assertThat(detail(FORGED, 200).path("businessRuns").size()).isZero();
        var legacy = body.deepCopy();
        legacy.put("runId", "legacy-run").remove("difySource");
        post(RUNS, legacy, GRAPH, 200);
        var legacySpan = new java.util.HashMap<>(span(LEGACY, "0000000000000001", "", 1,
                List.of(attr("graph.run.id", "legacy-run"))));
        legacySpan.put("name", "L0:existing-business");
        post("/v1/traces", envelope("df-agent", List.of(legacySpan)), GRAPH, 200);
        assertThat(detail(LEGACY, 200).at("/businessRuns/0/runId").asText()).isEqualTo("legacy-run");
        post("/v1/traces", controlled(WRONG_PARENT, "df-native", TENANT, "0000000000000002"), NATIVE, 200);
        assertThat(detail(WRONG_PARENT, 200).path("businessRuns").size()).isZero();
        post("/v1/traces", controlled(WRONG_SCOPE, "df-native", APP, "0000000000000003"), NATIVE, 200);
        assertThat(detail(WRONG_SCOPE, 200).path("businessRuns").size()).isZero();
        var nativePacket = controlled(TRACE, "df-native", TENANT, "0000000000000003");
        assertThat(postWire(nativePacket).getPartialSuccess().getRejectedSpans()).isZero();
        assertThat(postWire(nativePacket).getPartialSuccess().getRejectedSpans()).isZero();
        assertThat(postWire(controlled(TRACE, "df-native", TENANT, "0000000000000002"))
                .getPartialSuccess().getRejectedSpans()).isPositive();
        var detail = detail(TRACE, 200);
        assertThat(detail.path("businessRuns").size()).isEqualTo(1);
        assertThat(detail.at("/businessRuns/0/runId").asText()).isEqualTo("fixture-run");
        assertThat(detail.at("/businessRuns/0/definitionRef/spanId").asText()).isEqualTo("0000000000000003");
        assertListed(TRACE, true);
        assertListed(FORGED, false);
        assertListed(WRONG_PARENT, false);
        assertListed(WRONG_SCOPE, false);
        var firstPage = get("/api/v1/traces?systemKey=" + SYSTEM + "&size=1&page=0", 200);
        var secondPage = get("/api/v1/traces?systemKey=" + SYSTEM + "&size=1&page=1", 200);
        var overflow = get("/api/v1/traces?systemKey=" + SYSTEM + "&size=1&page=2", 200);
        assertThat(firstPage.path("totalElements").asInt()).isEqualTo(2);
        assertThat(secondPage.path("totalElements").asInt()).isEqualTo(2);
        assertThat(overflow.path("totalElements").asInt()).isEqualTo(2);
        assertThat(overflow.path("content").isEmpty()).isTrue();
        assertThat(List.of(firstPage.at("/content/0/traceId").asText(), secondPage.at("/content/0/traceId").asText()))
                .containsExactly(TRACE, LEGACY);
        var legacyProjection = spanRepository.findLegacyTracePageWithNative(Instant.EPOCH, 1, 1,
                List.of(SYSTEM), SYSTEM, "fixture-a", Set.of(TRACE), Set.of(""));
        assertThat(legacyProjection).hasSize(1);
        assertThat(legacyProjection.get(0)[0]).isEqualTo(LEGACY);
        assertThat(((Number) legacyProjection.get(0)[1]).longValue()).isEqualTo(2);
        assertThat(spanRepository.findLegacyTraceIdsWithNative(Instant.EPOCH, 2,
                List.of(SYSTEM), SYSTEM, "fixture-a", Set.of(TRACE))).containsExactly(TRACE, LEGACY);
        var exact = get("/api/v1/traces?systemKey=" + SYSTEM + "&traceId=" + TRACE, 200);
        var status = exact.at("/content/0/statusCode").asText();
        var filtered = get("/api/v1/traces?systemKey=" + SYSTEM + "&statusCode=" + status, 200);
        assertThat(filtered.path("content").findValuesAsText("traceId")).contains(TRACE);
        jdbc.update("update spans set system_key=? where trace_id=? and span_id=?", "mbank-demo", TRACE, "0000000000000004");
        assertListed(TRACE, false);
        assertThat(get("/api/v1/traces?systemKey=" + SYSTEM, 200).path("totalElements").asInt()).isEqualTo(1);
        jdbc.update("update spans set system_key=? where trace_id=? and span_id=?", SYSTEM, TRACE, "0000000000000004");
        assertThat(mapper.readTree(detail.path("graphDefinition").asText()).path("graphId").asText())
                .isEqualTo("fixture-graph");
        String definition = jdbc.queryForObject("select definition_json from graph_topology where system_key=? and graph_id=?",
                String.class, SYSTEM, "fixture-graph");
        jdbc.update("update graph_topology set definition_json=? where system_key=? and graph_id=?",
                definition.replace("fixture-graph", "changed-graph"), SYSTEM, "fixture-graph");
        var invalidDefinition = detail(TRACE, 200);
        assertThat(invalidDefinition.path("graphDefinition").isTextual()).isFalse();
        assertThat(invalidDefinition.at("/businessRuns/0/definitionRef/spanId").isTextual()).isFalse();
        jdbc.update("update graph_topology set definition_json=? where system_key=? and graph_id=?",
                definition, SYSTEM, "fixture-graph");
        jdbc.update("update graph_topology set dify_workflow_version=? where system_key=? and graph_id=?",
                "wrong-version", SYSTEM, "fixture-graph");
        var invalidVersion = detail(TRACE, 200);
        assertThat(invalidVersion.path("graphDefinition").isTextual()).isFalse();
        assertThat(invalidVersion.at("/businessRuns/0/definitionRef/spanId").isTextual()).isFalse();
        jdbc.update("update graph_topology set dify_workflow_version=? where system_key=? and graph_id=?",
                "definition-a", SYSTEM, "fixture-graph");
        String wrongOwner = definition.replace("fixture-graph", "other-graph");
        String wrongOwnerHash = CanonicalJson.sha256Hex(CanonicalJson.canonicalize(mapper.readTree(wrongOwner)));
        jdbc.update("update graph_topology set definition_json=?,content_hash=? where system_key=? and graph_id=?",
                wrongOwner, wrongOwnerHash, SYSTEM, "fixture-graph");
        jdbc.update("update graph_run_binding set content_hash=? where system_key=? and run_id=?",
                wrongOwnerHash, SYSTEM, "fixture-run");
        var inconsistentOwner = detail(TRACE, 200);
        assertThat(inconsistentOwner.path("graphDefinition").isTextual()).isFalse();
        assertThat(inconsistentOwner.at("/businessRuns/0/definitionRef/spanId").isTextual()).isFalse();
        jdbc.update("update graph_topology set definition_json=?,content_hash=? where system_key=? and graph_id=?",
                definition, body.path("contentHash").asText(), SYSTEM, "fixture-graph");
        jdbc.update("update graph_run_binding set content_hash=? where system_key=? and run_id=?",
                body.path("contentHash").asText(), SYSTEM, "fixture-run");
        assertThat(detail.toString()).doesNotContain("graph.run.id", "fixture-a");
        jdbc.update("delete from obs_system_producer where producer=?", "df-native");
        assertThat(detail(TRACE, 200).path("businessRuns").size()).isZero();
        assertListed(TRACE, false);
        assertThat(get("/api/v1/traces?systemKey=" + SYSTEM, 200).path("totalElements").asInt()).isEqualTo(1);
        assertThat(detail(TRACE, 200).path("graphDefinition").isTextual()).isFalse();
        producer("df-native");

        verifySharedSample();
        verifyOrdinarySamples();
        verifyCapturedRun();
        publish("competing-graph", "definition-b", "competing-run", "succeeded", 1, rows);
        var ambiguous = detail(TRACE, 200);
        assertThat(ambiguous.path("businessRuns").size()).isZero();
        assertThat(ambiguous.path("graphDefinition").isTextual()).isFalse();
        jdbc.update("delete from obs_user_system_scope where user_id=? and system_key=?", user.getId(), SYSTEM);
        detail(TRACE, 404);
        get("/api/v1/traces?systemKey=" + SYSTEM + "&traceId=" + TRACE, 403);
        get("/api/v1/traces?traceId=" + TRACE, 403);
        get("/api/v1/traces", 403);
    }

    private void assertListed(String trace, boolean visible) throws Exception {
        var page = get("/api/v1/traces?systemKey=" + SYSTEM + "&traceId=" + trace, 200);
        assertThat(page.path("totalElements").asInt()).as("exact Trace list").isEqualTo(visible ? 1 : 0);
        assertThat(page.path("content").size()).isEqualTo(visible ? 1 : 0);
        if (visible) assertThat(page.at("/content/0/traceId").asText()).isEqualTo(trace);
    }

    @Test
    @org.junit.jupiter.api.condition.DisabledIfSystemProperty(named="dify.sample.hot", matches="true")
    void identicalTopologyReusesRevisionButCannotProveAnotherRelease() throws Exception {
        register();
        var rows = mapper.createArrayNode();
        rows.addObject().put("executionId", "same-skeleton-step").put("nodeId", "start").put("index", 1);
        var original = publish("stable-flow", "version-first", "run-first", "succeeded", 1, rows, RELEASE);
        var definition = mapper.createObjectNode().put("graphId", "stable-flow");
        definition.putArray("nodes").addObject().put("id", "start").put("label", "start");
        definition.putArray("edges");
        var second = post("/api/v1/graph-topologies",
                Map.of("systemKey", SYSTEM, "graphId", "stable-flow", "difyWorkflowVersion", "version-next",
                        "source", "workflow_snapshot", "definition", definition), GRAPH, 200);
        assertThat(second.path("created").asBoolean()).isFalse();
        assertThat(second.path("revision").asLong()).isEqualTo(1);
        assertThat(second.path("contentHash").asText()).isEqualTo(original.path("contentHash").asText());
        var replay = original.deepCopy().put("difyWorkflowVersion", "wrong-version");
        post(RUNS, replay, GRAPH, 409);
        var next = original.deepCopy().put("difyWorkflowVersion", "version-next").put("runId", "run-next");
        ((ObjectNode) next.path("difySource")).put("release", NEXT_RELEASE);
        var receipt = post(RUNS, next, GRAPH, 409);
        assertThat(receipt.path("code").asText()).isEqualTo("DIFY_SOURCE_TOPOLOGY_CONFLICT");
        assertThat(post(RUNS + "/lookup", Map.of("systemKey", SYSTEM, "runId", "run-next"), GRAPH, 200)
                .path("found").asBoolean()).isFalse();
        var old = post(RUNS + "/lookup", Map.of("systemKey", SYSTEM, "runId", "run-first"), GRAPH, 200).path("run");
        assertThat(old.path("difyWorkflowVersion").asText()).isEqualTo("version-first");
        assertThat(old.path("difySource")).isEqualTo(original.path("difySource"));
    }

    /** Optional restricted collector projection plus the matching authorised DB snapshot. */
    private void verifyHotReload() throws Exception {
        JsonNode sample = mapper.readTree(Path.of(System.getProperty("dify.sample.file")).toFile());
        ObjectNode top = (ObjectNode) sample.path("top");
        top.put("systemKey", SYSTEM);
        String trace = sample.path("trace").asText();
        JsonNode scope = sample.path("scope");
        ObjectNode row = mapper.createObjectNode().put("app", scope.path("app").asText())
                .put("release", scope.path("release").asText()).put("version", scope.path("definition_version").asText())
                .put("graphId", top.path("graphId").asText()).put("writable", true);
        post("/api/v1/graph-topologies", top, GRAPH, 403);
        lease(List.of(row));
        verifyCapturedRun();
        ObjectNode next = row.deepCopy().put("release", NEXT_RELEASE).put("graphId", "new-publication")
                .put("version", "2027-01-01 00:00:00");
        lease(List.of(row.put("writable", false), next));
        post("/api/v1/graph-topologies", top, GRAPH, 403);
        var nextTop = top.deepCopy().put("graphId", next.path("graphId").asText())
                .put("difyWorkflowVersion", next.path("version").asText());
        ((ObjectNode) nextTop.path("definition")).put("graphId", next.path("graphId").asText());
        var receipt = post("/api/v1/graph-topologies", nextTop, GRAPH, 200);
        var another = mapper.createObjectNode().put("systemKey", SYSTEM).put("graphId", "new-publication")
                .put("runId", UUID.randomUUID().toString()).put("sourceStatus", "succeeded")
                .put("totalSteps", 1).put("finishedAt", "2027-01-02T00:00:00Z")
                .put("difyWorkflowVersion", next.path("version").asText()).put("contentHash", receipt.path("contentHash").asText());
        another.putArray("executions").addObject().put("executionId", UUID.randomUUID().toString())
                .put("nodeId", sample.at("/rows/0/nodeId").asText()).put("index", 1).putNull("predecessorNodeId");
        ObjectNode origin = another.putObject("difySource").put("tenant", TENANT).put("app", scope.path("app").asText());
        origin.put("release", scope.path("release").asText());
        post(RUNS, another, GRAPH, 403);
        origin.put("release", NEXT_RELEASE);
        post(RUNS, another, GRAPH, 200);
        assertThat(detail(trace, 200).at("/businessRuns/0/runId").asText()).isEqualTo(sample.path("run").asText());
        lease(List.of(next));
        var removed = detail(trace, 200);
        assertThat(removed.path("businessRuns").size()).isZero();
        assertThat(removed.path("graphDefinition").isTextual()).isFalse();
        assertThat(get("/api/v1/traces?systemKey=" + SYSTEM + "&traceId=" + trace, 200)
                .at("/content/0/workflowStatus").isTextual()).isFalse();
    }

    private void lease(List<ObjectNode> rows) throws Exception {
        long now = Instant.now().getEpochSecond();
        mapper.writeValue(manifest.toFile(), Map.of("schema", 1, "tenant", TENANT, "system", SYSTEM,
                "registration", "fixture-a", "publications", rows, "generatedAt", now, "expiresAt", now + 180));
        Thread.sleep(1100); // Cross the production refresh interval without restarting Spring.
    }

    private void verifyCapturedRun() throws Exception {
        String file = System.getProperty("dify.sample.file");
        if (file == null) return;
        JsonNode sample = mapper.readTree(Path.of(file).toFile());
        JsonNode scope = sample.path("scope");
        assertThat(scope.path("tenant").asText()).isEqualTo(TENANT);
        ObjectNode top = (ObjectNode) sample.path("top");
        top.put("systemKey", SYSTEM);
        var receipt = post("/api/v1/graph-topologies", top, GRAPH, 200);
        var run = mapper.createObjectNode().put("systemKey", SYSTEM)
                .put("graphId", top.path("graphId").asText()).put("runId", sample.path("run").asText())
                .put("sourceStatus", sample.path("status").asText()).put("totalSteps", sample.path("steps").asInt())
                .put("finishedAt", sample.path("finishedAt").asText())
                .put("difyWorkflowVersion", scope.path("definition_version").asText())
                .put("contentHash", receipt.path("contentHash").asText());
        run.set("executions", sample.path("rows"));
        run.putObject("difySource").put("tenant", TENANT).put("app", scope.path("app").asText())
                .put("release", scope.path("release").asText());
        post(RUNS, run, GRAPH, 200);
        var resource = mapper.createObjectNode();
        resource.putObject("resource").putArray("attributes").add(mapper.<JsonNode>valueToTree(attr("service.name", "dify-native-export")));
        resource.set("scopeSpans", sample.path("spans"));
        var request = Map.of("resourceSpans", List.of(resource));
        post("/v1/traces", request, NATIVE, 200);
        post("/v1/traces", request, NATIVE, 200);
        String trace = sample.path("trace").asText();
        var detail = detail(trace, 200);
        var list = get("/api/v1/traces?systemKey=" + SYSTEM + "&traceId=" + trace, 200);
        assertThat(list.at("/content/0/workflowStatus").asText()).isEqualTo(sample.path("status").asText());
        assertThat(detail.at("/businessRuns/0/runId").asText()).isEqualTo(sample.path("run").asText());
        assertThat(detail.path("collectedSpans").size()).isEqualTo(sample.path("spans").size());
        long earliest = Long.MAX_VALUE, latest = Long.MIN_VALUE;
        for (var group : sample.path("spans")) {
            for (var raw : group.path("spans")) {
                earliest = Math.min(earliest, raw.path("startTimeUnixNano").asLong() / 1_000_000);
                latest = Math.max(latest, raw.path("endTimeUnixNano").asLong() / 1_000_000);
            }
        }
        assertThat(detail.path("durationMs").asLong()).isPositive().isEqualTo(latest - earliest)
                .isEqualTo(list.at("/content/0/durationMs").asLong());
        if (sample.path("spans").findValuesAsText("key").contains("gen_ai.user.id")) {
            assertThat(list.at("/content/0/userId").asText()).matches("[a-f0-9]{32}");
        }
        assertThat(detail.path("durationReason").asText()).isEqualTo("DIFY_TRACE_ENVELOPE");
        for (var span : detail.path("collectedSpans")) {
            assertThat(span.path("operationName").asText()).isNotBlank();
            assertThat(span.path("durationMs").asLong()).isLessThanOrEqualTo(detail.path("durationMs").asLong());
        }
        assertThat(detail.toString()).doesNotContain("input.value", "output.value", "db.statement", "http.url");
        String out = System.getProperty("dify.sample.output");
        if (out != null) {
            var dir = Path.of(out);
            mapper.writeValue(dir.resolve("detail.json").toFile(), detail);
            mapper.writeValue(dir.resolve("list.json").toFile(), list);
            var process = new ProcessBuilder("node", "../frontend/test/dify-captured-run.mjs")
                    .redirectErrorStream(true).redirectOutput(dir.resolve("browser.log").toFile());
            process.environment().put("DIFY_TEST_VIEWER_PASSWORD", VIEWER);
            process.environment().put("DIFY_TEST_URL", "http://127.0.0.1:" + port);
            process.environment().put("DIFY_TEST_TRACE", trace);
            process.environment().put("DIFY_TEST_OUTPUT", out);
            var browser = process.start();
            if (!browser.waitFor(120, java.util.concurrent.TimeUnit.SECONDS)) {
                browser.destroyForcibly();
                throw new AssertionError("browser timeout");
            }
            assertThat(browser.exitValue()).as("browser.log").isZero();
        }
    }

    private void verifySharedSample() throws Exception {
        String file = System.getProperty("dflink2.sample");
        if (file == null) return;
        JsonNode sample = mapper.readTree(Path.of(file).toFile());
        var body = publish("shared-graph", sample.path("version").asText(), "shared-run", "partial-succeeded", 3,
                (ArrayNode) sample.path("rows"));
        var stored = post(RUNS + "/lookup", Map.of("systemKey", SYSTEM, "runId", "shared-run"), GRAPH, 200).path("run");
        assertThat(stored.path("totalSteps").asInt()).isEqualTo(3);
        assertThat(stored.path("executions").size()).isEqualTo(6);
        assertThat(stored.path("sourceStatus").asText()).isEqualTo("partial-succeeded");
        assertThat(postWire(sample.path("otlp")).getPartialSuccess().getRejectedSpans()).isZero();
        var detail = detail(sample.path("traceId").asText(), 200);
        assertThat(detail.at("/businessRuns/0/runId").asText()).isEqualTo("shared-run");
        assertThat(detail.toString()).doesNotContain("graph.run.id");
        assertThat(body.path("difySource")).isEqualTo(stored.path("difySource"));
    }

    private void verifyOrdinarySamples() throws Exception {
        String file = System.getProperty("dflink2.ordinary");
        if (file == null) return;
        JsonNode cases = mapper.readTree(Path.of(file).toFile());
        assertThat(cases.size()).isEqualTo(2);
        for (var sample : cases) {
            String run = sample.path("run").asText();
            String version = sample.path("version").asText();
            publish(run + "-graph", version, run, "succeeded", 5,
                    (ArrayNode) sample.path("rows"), sample.path("release").asText());
            var lookup = post(RUNS + "/lookup", Map.of("systemKey", SYSTEM, "runId", run), GRAPH, 200).path("run");
            assertThat(lookup.path("difyWorkflowVersion").asText()).isEqualTo(version);
            assertThat(lookup.path("executions").size()).isEqualTo(5);
            assertThat(postWire(sample.path("otlp")).getPartialSuccess().getRejectedSpans()).isZero();
            var detail = detail(sample.path("traceId").asText(), 200);
            assertThat(detail.path("businessRuns").size()).isEqualTo(1);
            assertThat(detail.at("/businessRuns/0/runId").asText()).isEqualTo(run);
        }
    }

    private void register() {
        if (jdbc.queryForObject("select count(*) from obs_system where system_key=?", Integer.class, SYSTEM) != 0) return;
        jdbc.update("insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,"
                + "created_at,updated_at) values(?,?,?,?,?,?,?)", SYSTEM, "M7 private", "ACTIVE",
                "dify-v1", "[\"dify-native-export\",\"df-agent\"]", Instant.now(), Instant.now());
        producer("df-native");
        producer("df-agent");
    }

    private void producer(String name) {
        jdbc.update("insert into obs_system_producer(producer,system_key,created_at) values(?,?,?)", name,
                SYSTEM, Instant.now());
    }

    private ObjectNode publish(String graph, String version, String run, String status, int steps, ArrayNode rows)
            throws Exception {
        return publish(graph, version, run, status, steps, rows, RELEASE);
    }

    private ObjectNode publish(String graph, String version, String run, String status, int steps, ArrayNode rows,
                               String release) throws Exception {
        var definition = mapper.createObjectNode().put("graphId", graph);
        var nodes = definition.putArray("nodes");
        var seen = new java.util.HashSet<String>();
        for (var row : rows) {
            String node = row.path("nodeId").asText();
            if (seen.add(node)) nodes.addObject().put("id", node).put("label", node);
        }
        definition.putArray("edges");
        var topology = Map.of("systemKey", SYSTEM, "graphId", graph, "difyWorkflowVersion", version,
                "source", "workflow_snapshot", "definition", definition);
        var receipt = post("/api/v1/graph-topologies", topology, GRAPH, 200);
        var body = mapper.createObjectNode().put("systemKey", SYSTEM).put("graphId", graph).put("runId", run)
                .put("sourceStatus", status).put("totalSteps", steps).put("finishedAt", "2026-01-02T00:00:00Z")
                .put("difyWorkflowVersion", version).put("contentHash", receipt.path("contentHash").asText());
        body.set("executions", rows);
        body.putObject("difySource").put("tenant", TENANT).put("app", APP).put("release", release);
        post(RUNS, body, GRAPH, 200);
        return body;
    }

    private Map<String, Object> controlled(String trace, String writer, String tenant, String nodeParent) {
        var producer = span(trace, "0000000000000001", "", 4, List.of());
        var consumer = span(trace, "0000000000000002", "0000000000000001", 5, List.of(
                attr("dify.tenant_id", tenant), attr("dify.app_id", APP), attr("dify.workflow_id", RELEASE)));
        var workflow = span(trace, "0000000000000003", "0000000000000002", 1, List.of(
                attr("dify.tenant_id", tenant), attr("dify.app_id", APP), attr("dify.workflow_id", RELEASE)));
        var node = span(trace, "0000000000000004", nodeParent, 1, List.of(attr("node.id", "start"),
                attr("node.type", "start"), attr("node.execution_id", "execution-1")));
        if (trace.equals(WRONG_PARENT)) {
            return envelope(writer, List.of(producer, consumer, workflow, node, span(trace, "0000000000000005",
                    "0000000000000003", 1, List.of(attr("node.id", "start"), attr("node.type", "start"),
                            attr("node.execution_id", "execution-1")))));
        }
        if (trace.equals(FORGED)) {
            producer = span(trace, "0000000000000001", "", 4, List.of(attr("graph.run.id", "fixture-run"),
                    attr("dify_native_registration", "fixture-a")));
        }
        return envelope(writer, List.of(producer, consumer, workflow, node));
    }

    private static Map<String, Object> span(String trace, String id, String parent, int kind, List<?> attrs) {
        return Map.of("traceId", trace, "spanId", id, "parentSpanId", parent, "name", "controlled",
                "kind", kind, "attributes", attrs, "startTimeUnixNano", "1767312000000000000",
                "endTimeUnixNano", "1767312001000000000", "status", Map.of("code", 1));
    }

    private static Map<String, Object> envelope(String writer, List<?> spans) {
        return Map.of("resourceSpans", List.of(Map.of(
                "resource", Map.of("attributes", ("df-native".equals(writer) ? List.of(attr("service.name", "dify-native-export"))
                        : List.of(attr("service.name", writer), attr("producer.id", writer)))),
                "scopeSpans", List.of(Map.of("scope", Map.of("name", "native-fixture"), "spans", spans)))));
    }

    private static Map<String, Object> attr(String key, String value) {
        return Map.of("key", key, "value", Map.of("stringValue", value));
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private JsonNode detail(String id, int expected) throws Exception {
        return get("/api/v1/traces/" + id + "?systemKey=" + SYSTEM, expected);
    }

    private JsonNode get(String path, int expected) throws Exception {
        var response = human.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path).isEqualTo(expected);
        return mapper.readTree(response.body()).path("data");
    }

    private JsonNode post(String path, Object body, String credential, int expected) throws Exception {
        var req = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + credential)
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body))).build();
        var response = machine.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path + " " + response.body()).isEqualTo(expected);
        return mapper.readTree(response.body());
    }

    private ExportTraceServiceResponse postWire(Object packet) throws Exception {
        JsonNode resource = mapper.valueToTree(packet);
        resource = resource.at("/resourceSpans/0");
        var resourceBuilder = Resource.newBuilder();
        for (var attr : resource.at("/resource/attributes")) resourceBuilder.addAttributes(wireAttr(attr));
        var scope = resource.at("/scopeSpans/0");
        var scopeBuilder = ScopeSpans.newBuilder().setScope(
                InstrumentationScope.newBuilder().setName(scope.at("/scope/name").asText()));
        for (var row : scope.path("spans")) {
            var span = Span.newBuilder().setTraceId(hex(row.path("traceId"))).setSpanId(hex(row.path("spanId")))
                    .setParentSpanId(hex(row.path("parentSpanId"))).setName(row.path("name").asText())
                    .setKindValue(row.path("kind").asInt()).setStatus(Status.newBuilder()
                            .setCodeValue(row.at("/status/code").asInt()))
                    .setStartTimeUnixNano(row.path("startTimeUnixNano").asLong())
                    .setEndTimeUnixNano(row.path("endTimeUnixNano").asLong());
            for (var attr : row.path("attributes")) span.addAttributes(wireAttr(attr));
            scopeBuilder.addSpans(span);
        }
        var request = ExportTraceServiceRequest.newBuilder().addResourceSpans(
                ResourceSpans.newBuilder().setResource(resourceBuilder).addScopeSpans(scopeBuilder)).build();
        var response = machine.send(HttpRequest.newBuilder(uri("/v1/traces"))
                .header("Authorization", "Bearer " + NATIVE).header("Content-Type", "application/x-protobuf")
                .POST(HttpRequest.BodyPublishers.ofByteArray(request.toByteArray())).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        return ExportTraceServiceResponse.parseFrom(response.body());
    }

    private static ByteString hex(JsonNode value) {
        return ByteString.copyFrom(HexFormat.of().parseHex(value.asText()));
    }

    private static KeyValue wireAttr(JsonNode attr) {
        return KeyValue.newBuilder().setKey(attr.path("key").asText()).setValue(
                AnyValue.newBuilder().setStringValue(attr.at("/value/stringValue").asText())).build();
    }

    private static String newSecret() {
        return "M7!a-" + UUID.randomUUID();
    }

    private static String fingerprint(String secret) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
