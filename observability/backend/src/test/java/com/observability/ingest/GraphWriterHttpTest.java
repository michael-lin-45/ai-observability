package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Production Spring stack, loopback HTTP, fresh persistent H2 and no human session. */
class GraphWriterHttpTest {
    private static final String SYS = "df-local", OLD = "mbank-demo";
    private static final String RUN = "/graph-runs", LOOKUP = RUN + "/lookup", TOPO = "/graph-topologies";
    private final String shared = secret(), writer = secret(), other = secret();
    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();
    private String base;
    private String db;

    private static String secret() { return UUID.randomUUID().toString(); }

    private ServletWebServerApplicationContext start(boolean active) {
        var app = new SpringApplication(ObservabilityBackendApplication.class);
        var props = new HashMap<String, Object>();
        props.put("spring.datasource.url", db);
        props.put("spring.datasource.username", "sa");
        props.put("spring.datasource.password", "");
        props.put("spring.sql.init.mode", "never");
        props.put("spring.jpa.hibernate.ddl-auto", "none");
        props.put("server.address", "127.0.0.1");
        props.put("server.port", "0");
        props.put("management.server.port", "-1");
        props.put("spring.data.redis.host", "127.0.0.1");
        props.put("spring.data.redis.port", "1");
        props.put("observability.demo.seed-systems", "true");
        props.put("observability.demo.seed-business-events", "false");
        props.put("observability.alerts.scheduler-enabled", "false");
        props.put("observability.metrics.cache.enabled", "false");
        props.put("observability.metrics.query-source", "sql");
        props.put("spring.task.scheduling.enabled", "false");
        props.put("observability.insight.warmup-enabled", "false");
        props.put("observability.studio.reader.enabled", "false");
        props.put("OBS_BOOTSTRAP_ADMIN_USERNAME", "df-api-bootstrap");
        props.put("OBS_BOOTSTRAP_ADMIN_PASSWORD", "Y-" + secret() + "!9");
        props.put("OBS_INGEST_SYSTEMS", SYS + "," + OLD);
        props.put("OBS_INGEST_TOKEN", shared);
        props.put("OBS_INGEST_WRITERS", CanonicalJson.sha256Hex(writer) + ":" + SYS + ":df-agent,"
                + CanonicalJson.sha256Hex(other) + ":" + OLD + ":legacy-agent");
        props.put("OBS_GRAPH_WRITER_BINDINGS", active ? SYS + ":df-agent" : "");
        app.addInitializers(c -> c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("isolated", props)));
        var ctx = (ServletWebServerApplicationContext) app.run();
        base = "http://127.0.0.1:" + ctx.getWebServer().getPort() + "/api/v1";
        return ctx;
    }

    private HttpRequest request(String path, Object body, String token) throws Exception {
        return HttpRequest.newBuilder(URI.create(base + path)).timeout(java.time.Duration.ofSeconds(30))
                .header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }

    private JsonNode post(String path, Object body, String token, int status) throws Exception {
        var response = http.send(request(path, body, token), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path).isEqualTo(status);
        return json.readTree(response.body());
    }

    private Map<String, Object> topology(String system) {
        return Map.of("systemKey", system, "graphId", "flow", "source", "workflow_snapshot",
                "definition", Map.of("nodes", List.of(Map.of("id", "a"), Map.of("id", "b")), "edges", List.of()));
    }

    private Map<String, Object> run(String system, String hash, String id) {
        return new LinkedHashMap<>(Map.of("systemKey", system, "graphId", "flow", "runId", id,
                "contentHash", hash, "totalSteps", 3, "difyWorkflowVersion", "v1",
                "finishedAt", "2026-10-01T08:00:00.123456999+08:00", "executions", List.of()));
    }

    private List<Map<String, Object>> rows(int from, int to) {
        return IntStream.range(from, to).mapToObj(i -> Map.<String,Object>of(
                "executionId", "step-" + i, "index", i, "nodeId", "b", "predecessorNodeId", "a")).toList();
    }

    @Test
    void oldSchemaUpgradeLostAckConflictAndRevocation(@TempDir Path dir) throws Exception {
        db = "jdbc:h2:file:" + dir.resolve("graph").toAbsolutePath().toString().replace('\\','/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=FALSE";
        var key = Map.of("systemKey", SYS, "runId", "run-one");
        String hash;
        try (var ctx = start(false)) {
            var sql = ctx.getBean(JdbcTemplate.class);
            sql.update("insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,"
                    + "deployment_environment,created_at,updated_at) values(?,?,'ACTIVE','legacy-default-v1','[]','demo',current_timestamp,current_timestamp)", SYS,SYS);
            hash = post(TOPO, topology(SYS), shared, 200).path("contentHash").asText();
            var old = run(SYS, hash, "run-one");
            old.put("executions", rows(0, 2));
            post(RUN, old, shared, 200);
            post(LOOKUP, key, shared, 403);
            post(LOOKUP, key, writer, 403);
            old.put("sourceStatus", "succeeded");
            post(RUN, old, shared, 403);
        }
        // Recreate the previous release's populated table shape without the new optional column.
        try (var dbConn = DriverManager.getConnection(db, "sa", ""); var st = dbConn.createStatement()) {
            st.execute("alter table graph_run_binding drop column source_status");
            st.execute("alter table graph_topology drop column dify_node_types_json");
        }
        Path file = dir.resolve("graph.mv.db");
        Path backup = java.nio.file.Files.copy(file, dir.resolve("before-upgrade.mv.db"));
        try (var ctx = start(true)) {
            post(TOPO, topology(SYS), shared, 403);
            post(TOPO, topology(SYS), other, 403);
            assertThat(post(TOPO, topology(SYS), writer, 200).path("contentHash").asText()).isEqualTo(hash);
            var oldHash = post(TOPO, topology(OLD), shared, 200).path("contentHash").asText();
            post(RUN, run(OLD, oldHash, "run-one"), shared, 200);
            post(LOOKUP, Map.of("systemKey", OLD, "runId", "run-one"), writer, 403);
            post(LOOKUP, key, other, 403);
            post(LOOKUP, key, shared, 403);
            post(LOOKUP, key, secret(), 401);
            post(LOOKUP, Map.of("systemKey", SYS), writer, 400);
            assertThat(post(LOOKUP, Map.of("systemKey", SYS, "runId", "absent"), writer, 200))
                    .isEqualTo(json.readTree("{\"found\":false}"));
            var prior = post(LOOKUP, key, writer, 200);
            assertThat(prior.path("found").asBoolean()).isTrue();
            assertThat(prior.at("/run/sourceStatus").isNull()).isTrue();
            assertThat(prior.at("/run/executions").size()).isEqualTo(2);
            var body = run(SYS, hash, "run-one");
            body.put("finishedAt", "2026-10-01T00:00:00.123456Z");
            body.put("sourceStatus", "running");
            post(RUN, body, writer, 400);
            body.put("sourceStatus", "partial-succeeded");
            body.put("executions", rows(2, 6));
            post(RUN, body, shared, 403);
            post(RUN, body, other, 403);
            // Discard the acknowledgement; only authoritative lookup determines what committed.
            http.send(request(RUN, body, writer), HttpResponse.BodyHandlers.discarding());
            var snapshot = post(LOOKUP, key, writer, 200).path("run");
            assertThat(snapshot.size()).isEqualTo(9);
            assertThat(snapshot.path("sourceStatus").asText()).isEqualTo("partial-succeeded");
            assertThat(snapshot.path("totalSteps").asInt()).isEqualTo(3);
            assertThat(snapshot.path("executions")).isEqualTo(json.valueToTree(rows(0, 6)));
            assertThat(Instant.parse(snapshot.path("finishedAt").asText())).isEqualTo(Instant.parse("2026-10-01T00:00:00.123456Z"));
            for (var change : Map.<String,Object>of("graphId","other","contentHash","different","totalSteps",4,
                    "sourceStatus","succeeded","finishedAt","2026-10-01T00:00:00.123457Z","difyWorkflowVersion","v2").entrySet()) {
                var conflict = new HashMap<>(body);
                conflict.put(change.getKey(), change.getValue());
                post(RUN, conflict, writer, 409);
            }
            for (String field : List.of("index","nodeId","predecessorNodeId")) {
                var conflict = new HashMap<>(body);
                var row = new HashMap<>(rows(1,2).get(0));
                row.put(field, field.equals("index") ? 7 : "different");
                conflict.put("executions", List.of(rows(6,7).get(0), row));
                post(RUN, conflict, writer, 409);
            }
            assertThat(post(LOOKUP, key, writer, 200).path("run")).isEqualTo(snapshot);
            var bound = ctx.getBean(GraphRunBindingRepository.class).findBySystemKeyAndRunId(SYS, "run-one").orElseThrow();
            var vo = BusinessRunAssembler.external(bound, "{}", ctx.getBean(GraphRunExecutionRepository.class)
                    .findBySystemKeyAndRunIdOrderByStepIndexAsc(SYS, "run-one"), json, "workflow_snapshot");
            assertThat(vo.executionListComplete()).isFalse();
            assertThat(vo.sourceStatus()).isEqualTo("partial-succeeded");
            assertThat(vo.totalSteps()).isEqualTo(3);
            assertThat(vo.executions()).hasSize(6);
            for (String status : List.of("failed", "stopped")) {
                var abnormal = run(SYS, hash, status);
                abnormal.put("sourceStatus", status);
                abnormal.put("executions", rows(0, 1));
                post(RUN, abnormal, writer, 200);
                assertThat(post(LOOKUP, Map.of("systemKey", SYS, "runId", status), writer, 200)
                        .at("/run/sourceStatus").asText()).isEqualTo(status);
            }
            verifyReadableLabels(ctx);
            var first = run(SYS, hash, "race");
            var second = new HashMap<>(first);
            first.put("sourceStatus", "succeeded");
            second.put("sourceStatus", "partial-succeeded");
            var one = http.sendAsync(request(RUN, first, writer), HttpResponse.BodyHandlers.discarding());
            var two = http.sendAsync(request(RUN, second, writer), HttpResponse.BodyHandlers.discarding());
            CompletableFuture.allOf(one, two).join();
            assertThat(List.of(one.join().statusCode(),two.join().statusCode())).containsExactlyInAnyOrder(200,409);
            var race = post(LOOKUP, Map.of("systemKey",SYS,"runId","race"), writer,200).path("run");
            assertThat(race.path("sourceStatus").asText()).isEqualTo(one.join().statusCode()==200?"succeeded":"partial-succeeded");
        }
        try (var ctx = start(false)) {
            post(LOOKUP, key, writer, 403);
            post(LOOKUP, key, shared, 403);
            post(RUN, run(SYS,hash,"run-one"), writer, 403);
            assertThat(ctx.getBean(JdbcTemplate.class).queryForObject(
                    "select source_status from graph_run_binding where system_key=? and run_id=?", String.class,SYS,"run-one"))
                    .isEqualTo("partial-succeeded");
        }
        // Restore to a separate offline database. Never drop the populated column on a live store.
        Path restored = java.nio.file.Files.copy(backup, dir.resolve("restored.mv.db"));
        assertThat(java.nio.file.Files.mismatch(backup, restored)).isEqualTo(-1);
        try (var connection = DriverManager.getConnection(db.replace("graph;MODE", "restored;MODE") + ";IFEXISTS=TRUE", "sa", "");
             var st = connection.createStatement()) {
            try (var columns = connection.getMetaData().getColumns(null, null, "graph_run_binding", "source_status")) {
                assertThat(columns.next()).isFalse();
            }
            try (var result = st.executeQuery("select b.content_hash,b.total_steps,count(e.id) from graph_run_binding b "
                    + "join graph_run_execution e on b.system_key=e.system_key and b.run_id=e.run_id "
                    + "group by b.content_hash,b.total_steps")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo(hash);
                assertThat(result.getInt(2)).isEqualTo(3);
                assertThat(result.getInt(3)).isEqualTo(2);
                assertThat(result.next()).isFalse();
            }
        }
    }

    private void verifyReadableLabels(ServletWebServerApplicationContext ctx) throws Exception {
        var nodes = List.of(Map.of("id", "a", "label", "a"), Map.of("id", "b", "label", "b"));
        var definition = Map.of("graphId", "safe-labels", "nodes", nodes,
                "edges", List.of(Map.of("from", "a", "to", "b")));
        var request = new HashMap<String, Object>(Map.of("systemKey", SYS, "graphId", "safe-labels",
                "source", "workflow_snapshot", "difyWorkflowVersion", "v1", "definition", definition));
        var prior = post(TOPO, request, writer, 200);
        request.put("difyNodeTypes", Map.of("a", "http-request", "b", "http-request"));
        post(TOPO, request, shared, 403);
        post(TOPO, request, other, 403);
        var receipt = post(TOPO, request, writer, 200);
        assertThat(receipt.path("contentHash")).isEqualTo(prior.path("contentHash"));
        assertThat(receipt.path("revision")).isEqualTo(prior.path("revision"));
        assertThat(receipt.path("created").asBoolean()).isFalse();
        assertThat(post(TOPO, request, writer, 200)).isEqualTo(receipt);
        request.put("difyWorkflowVersion", "v2");
        assertThat(post(TOPO, request, writer, 200)).isEqualTo(receipt);
        request.put("difyWorkflowVersion", "v1");

        request.put("difyNodeTypes", Map.of("a", "private-custom-name", "b", "http-request"));
        post(TOPO, request, writer, 400);
        request.put("difyNodeTypes", Map.of("a", "code", "b", "http-request"));
        post(TOPO, request, writer, 409);
        request.put("definition", Map.of("nodes", List.of(Map.of("id", "a", "label", "Private title"),
                nodes.get(1)), "edges", definition.get("edges")));
        post(TOPO, request, writer, 400);

        var row = ctx.getBean(GraphTopologyRepository.class).findBySystemKeyAndGraphIdAndContentHash(
                SYS, "safe-labels", receipt.path("contentHash").asText()).orElseThrow();
        assertThat(json.readTree(row.getDefinitionJson())).isEqualTo(json.valueToTree(definition));
        assertThat(DifyGraphNodeLabels.project(json.readTree(row.getDefinitionJson()).path("nodes"),
                json.readTree(row.getDifyNodeTypesJson()))).containsExactly(
                        Map.entry("a", "HTTP Request 1"), Map.entry("b", "HTTP Request 2"));
    }
}
