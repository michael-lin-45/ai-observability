package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthUser;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** Static API -> real isolated H2 -> human HTTP. Redis is external, never topology truth. */
@SpringBootTest(classes=ObservabilityBackendApplication.class,
        webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
class StaticTopologyBindingHttpAcceptanceTest {
    private static final String DB="jdbc:h2:mem:static-topology-"+UUID.randomUUID()
            +";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String TOKEN=UUID.randomUUID().toString();
    private static final String SYSTEM="topology-"+UUID.randomUUID().toString().substring(0,8);
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->DB);
        r.add("OBS_INGEST_TOKEN",()->TOKEN);
        r.add("OBS_INGEST_SYSTEMS",()->SYSTEM);
        r.add("OBS_BOOTSTRAP_ADMIN_USERNAME",()->"topology-bootstrap");
        r.add("OBS_BOOTSTRAP_ADMIN_PASSWORD",()->"A-"+UUID.randomUUID()+"!9");
        r.add("server.address",()->"127.0.0.1");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired GraphTopologyRepository topologyRepository;
    @Autowired GraphRunBindingRepository bindingRepository;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired PasswordEncoder encoder;
    @MockBean RedisMetricsService redis;
    private final HttpClient machine=HttpClient.newHttpClient();
    private HttpClient human;
    private String system,graph,run,trace,hash;
    private JsonNode definition;
    private final List<Map<String,Object>> evidence=new ArrayList<>();

    @BeforeEach void prepare() throws Exception {
        try(var c=jdbc.getDataSource().getConnection()) {
            assertThat(c.getMetaData().getURL()).startsWith("jdbc:h2:mem:static-topology-");
        }
        String suffix=UUID.randomUUID().toString().substring(0,8);
        system=SYSTEM; graph="graph-"+suffix; run="run-"+suffix; trace=id(32);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM obs_system WHERE system_key=?",Long.class,system)==0) {
          jdbc.update("INSERT INTO obs_system(system_key,display_name,resource_service_names,deployment_environment,"
                        +"mapping_profile,status,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",system,system,
                mapper.writeValueAsString(List.of(system+"-agent")),"test","openjiuwen-v1","ACTIVE",Instant.now(),Instant.now());
        jdbc.update("INSERT INTO obs_system_producer(system_key,producer,created_at) VALUES (?,?,?)",
                system,system+"-agent",Instant.now());
        }
        String password="A-"+UUID.randomUUID()+"!9", name="topology-viewer-"+suffix;
        AuthUser user=users.saveAndFlush(AuthUser.builder().username(name).displayName(name).enabled(true)
                .mustChangePassword(false).passwordHash(encoder.encode(password))
                .createdAt(Instant.now()).updatedAt(Instant.now())
                .roles(Set.of(roles.findByCode("VIEWER").orElseThrow())).build());
        jdbc.update("INSERT INTO obs_user_system_scope(user_id,system_key,granted_by,created_at) VALUES (?,?,?,?)",
                user.getId(),system,"topology-contract",Instant.now());
        human=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        String csrf=send(human,"GET","/api/v1/auth/csrf",null,false,200).at("/data/token").asText();
        var login=human.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .header("Content-Type","application/x-www-form-urlencoded").header("X-XSRF-TOKEN",csrf)
                .POST(HttpRequest.BodyPublishers.ofString("username="+name+"&password="
                        +URLEncoder.encode(password,StandardCharsets.UTF_8))).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        definition=mapper.valueToTree(Map.of("graphId",graph,"system",system,"version","v1",
                "nodes",List.of(Map.of("id","a","label","Static A v1"),Map.of("id","b","label","Static B"),
                        Map.of("id","c","label","Static candidate C")),
                "edges",List.of(Map.of("from","a","to","b"),Map.of("from","b","to","c"))));
        hash=publish(definition).path("contentHash").asText();
        assertThat(publish(((com.fasterxml.jackson.databind.node.ObjectNode)definition.deepCopy()).put("version","v2"))
                .path("revision").asInt()).isEqualTo(2);
    }

    @Test void exactBoundStaticVersionIsVisibleWithoutAnySpanDefinitionAndReadDoesNotRewriteSql() throws Exception {
        bind(run,hash);
        ingest(graph,List.of(run));
        var before=stored();
        JsonNode detail=get(trace,200).path("data");
        assertThat(mapper.readTree(detail.path("graphDefinition").asText())).isEqualTo(definition);
        assertThat(detail.at("/businessRuns/0/definitionRef/revision").asInt()).isEqualTo(1);
        assertThat(detail.at("/businessRuns/0/edges/0")).isEqualTo(mapper.valueToTree(Map.of(
                "from","a","to","b","state","OBSERVED","evidenceIds",List.of("exec-b"))));
        assertThat(detail.at("/businessRuns/0/nodes/2/state").asText()).isEqualTo("UNKNOWN");
        assertThat(detail.path("collectedSpans").size()).isEqualTo(1);
        assertThat(detail.at("/collectedSpans/0/attributes").has("graph.definition")).isFalse();
        assertThat(stored()).isEqualTo(before);
    }

    @Test void maskedIdentifierCannotCollideWithSafeLiteralTopologyAndSensitiveWritesDoNotEcho() throws Exception {
        String collisionGraphId = "138****8000";
        String collisionRunId = "safe-run-" + UUID.randomUUID().toString().substring(0, 8);
        JsonNode collisionDefinition = mapper.valueToTree(Map.of(
                "graphId", collisionGraphId,
                "nodes", List.of(Map.of("id", "safe-node", "label", "Safe node")),
                "edges", List.of()));
        String collisionCanonical = CanonicalJson.canonicalize(collisionDefinition);
        String collisionHash = CanonicalJson.sha256Hex(collisionCanonical);
        GraphTopology legacyTopology = new GraphTopology();
        legacyTopology.setSystemKey(system);
        legacyTopology.setGraphId(collisionGraphId);
        legacyTopology.setTopologySource("static_api");
        legacyTopology.setDefinitionJson(collisionCanonical);
        legacyTopology.setRevision(1);
        legacyTopology.setCapturedAt(Instant.now());
        legacyTopology.setContentHash(collisionHash);
        topologyRepository.saveAndFlush(legacyTopology);
        GraphRunBinding legacyBinding = new GraphRunBinding();
        legacyBinding.setSystemKey(system);
        legacyBinding.setGraphId(collisionGraphId);
        legacyBinding.setRunId(collisionRunId);
        legacyBinding.setContentHash(collisionHash);
        legacyBinding.setRevision(1);
        bindingRepository.saveAndFlush(legacyBinding);

        JsonNode sensitiveTopology = post("/api/v1/graph-topologies", Map.of(
                "systemKey", system, "graphId", graph, "source", "static_api",
                "definition", Map.of("nodes", List.of(Map.of("id", "13800138000")), "edges", List.of())), 422);
        assertThat(sensitiveTopology.toString()).contains("GRAPH_IDENTIFIER_SENSITIVE")
                .doesNotContain("13800138000");
        JsonNode sensitiveRun = post("/api/v1/graph-runs", Map.of("systemKey", system,
                "graphId", graph, "runId", "13800138000", "contentHash", hash, "executions", List.of()), 422);
        assertThat(sensitiveRun.toString()).contains("GRAPH_IDENTIFIER_SENSITIVE")
                .doesNotContain("13800138000");
        JsonNode ambiguousMaskedTopology = post("/api/v1/graph-topologies", Map.of(
                "systemKey", system, "graphId", collisionGraphId, "source", "static_api",
                "definition", collisionDefinition), 422);
        assertThat(ambiguousMaskedTopology.toString()).contains("GRAPH_IDENTIFIER_SENSITIVE")
                .doesNotContain("138****8000");

        ingest("13800138000", List.of(collisionRunId));
        JsonNode detail = get(trace, 200).path("data");
        assertThat(detail.path("graphDefinition").isNull()).isTrue();
        assertThat(detail.path("businessRuns")).isEmpty();
        assertThat(detail.path("graphDefinitionUnavailableReason").asText())
                .isEqualTo("SENSITIVE_ID_REDACTED");
        assertThat(detail.toString()).doesNotContain("13800138000");
        assertThat(stored()).hasSize(1);
        String attributes = String.valueOf(stored().get(0).get("attributes"));
        assertThat(attributes).contains("138****8000", "SENSITIVE_ID_REDACTED")
                .doesNotContain("13800138000");

        // Simulate a legacy row that retained the original value before masking.
        jdbc.update("UPDATE spans SET attributes=? WHERE trace_id=?",
                "{\"graph.id\":\"13800138000\",\"graph.run.id\":\"" + collisionRunId + "\"}", trace);
        JsonNode rawLegacyDetail = get(trace, 200).path("data");
        assertThat(rawLegacyDetail.path("graphDefinition").isNull()).isTrue();
        assertThat(rawLegacyDetail.path("businessRuns")).isEmpty();
        assertThat(rawLegacyDetail.path("graphDefinitionUnavailableReason").asText())
                .isEqualTo("SENSITIVE_ID_REDACTED");
        assertThat(rawLegacyDetail.toString()).doesNotContain("13800138000");

        // Simulate a legacy row from before the internal redaction marker existed, already masked on write.
        jdbc.update("UPDATE spans SET attributes=? WHERE trace_id=?",
                "{\"graph.id\":\"138****8000\",\"graph.run.id\":\"" + collisionRunId + "\"}", trace);
        JsonNode legacyDetail = get(trace, 200).path("data");
        assertThat(legacyDetail.path("graphDefinition").isNull()).isTrue();
        assertThat(legacyDetail.path("businessRuns")).isEmpty();
        assertThat(legacyDetail.path("graphDefinitionUnavailableReason").asText())
                .isEqualTo("SENSITIVE_ID_REDACTED");
    }

    @Test void sensitiveInlineNodeIdentityIsMaskedAndNeverProjected() throws Exception {
        bind(run, hash);
        String graphDefinition = "{\"graphId\":\"" + graph
                + "\",\"nodes\":[{\"id\":\"13800138000\"}],\"edges\":[]}";
        String now = String.valueOf(System.currentTimeMillis() * 1_000_000L);
        JsonNode response = post("/api/v1/traces", Map.of("resourceSpans", List.of(Map.of(
                "resource", Map.of("attributes", List.of(attr("service.name", system + "-agent"))),
                "scopeSpans", List.of(Map.of("scope", Map.of("name", "sensitive-inline-contract"),
                        "spans", List.of(Map.of("traceId", trace, "spanId", id(16),
                                "name", "agent.graph.run sensitive-inline", "kind", 1,
                                "startTimeUnixNano", now, "endTimeUnixNano", now,
                                "attributes", List.of(attr("ai.span.kind", "GRAPH_RUN"),
                                        attr("graph.id", graph), attr("graph.run.id", run),
                                        attr("graph.definition", graphDefinition))))))))), 200);
        assertThat(response.at("/data/parsed").asInt()).isEqualTo(1);

        JsonNode detail = get(trace, 200).path("data");
        assertThat(detail.path("graphDefinition").isNull()).isTrue();
        assertThat(detail.path("businessRuns")).isEmpty();
        assertThat(detail.path("graphDefinitionUnavailableReason").asText())
                .isEqualTo("SENSITIVE_ID_REDACTED");
        assertThat(detail.toString()).doesNotContain("13800138000");
        assertThat(stored()).hasSize(1);
        String attributes = String.valueOf(stored().get(0).get("attributes"));
        assertThat(attributes).contains("SENSITIVE_ID_REDACTED", "138****8000")
                .doesNotContain("13800138000");
    }

    @Test void sensitiveOversizedInlineDefinitionIsMaskedBeforeArchiveAndNeverPersisted() throws Exception {
        bind(run, hash);
        String padding = "x".repeat(9000);
        String graphDefinition = "{\"graphId\":\"" + graph
                + "\",\"nodes\":[{\"id\":\"13800138000\",\"label\":\"" + padding
                + "\"}],\"edges\":[]}";
        assertThat(graphDefinition.length()).isGreaterThan(8192);
        Long topologyRowsBefore = jdbc.queryForObject(
                "SELECT COUNT(*) FROM graph_topology WHERE system_key=? AND graph_id=?", Long.class, system, graph);
        String now = String.valueOf(System.currentTimeMillis() * 1_000_000L);
        JsonNode response = post("/api/v1/traces", Map.of("resourceSpans", List.of(Map.of(
                "resource", Map.of("attributes", List.of(attr("service.name", system + "-agent"))),
                "scopeSpans", List.of(Map.of("scope", Map.of("name", "sensitive-oversized-inline-contract"),
                        "spans", List.of(Map.of("traceId", trace, "spanId", id(16),
                                "name", "agent.graph.run sensitive-oversized-inline", "kind", 1,
                                "startTimeUnixNano", now, "endTimeUnixNano", now,
                                "attributes", List.of(attr("ai.span.kind", "GRAPH_RUN"),
                                        attr("graph.id", graph), attr("graph.run.id", run),
                                        attr("graph.definition", graphDefinition))))))))), 200);
        assertThat(response.at("/data/parsed").asInt()).isEqualTo(1);

        JsonNode detail = get(trace, 200).path("data");
        assertThat(detail.path("graphDefinition").isNull()).isTrue();
        assertThat(detail.path("businessRuns")).isEmpty();
        assertThat(detail.path("graphDefinitionUnavailableReason").asText())
                .isEqualTo("SENSITIVE_ID_REDACTED");
        assertThat(detail.toString()).doesNotContain("13800138000");
        assertThat(stored()).hasSize(1);
        String attributes = String.valueOf(stored().get(0).get("attributes"));
        assertThat(attributes).contains("SENSITIVE_ID_REDACTED", "ref:graph-definition:")
                .doesNotContain("13800138000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM graph_topology WHERE system_key=? AND graph_id=?",
                Long.class, system, graph)).isEqualTo(topologyRowsBefore);
    }

    @ParameterizedTest
    @ValueSource(strings={"unbound","wrong-graph","wrong-revision","corrupt-hash","multiple-runs","foreign-system"})
    void missingAmbiguousOrCorruptBindingNeverBorrowsLatestOrAnotherIdentity(String scenario) throws Exception {
        if(!scenario.equals("unbound")) bind(run,hash);
        List<String> runs=new ArrayList<>(List.of(run));
        if(scenario.equals("multiple-runs")) { bind(run+"-2",hash); runs.add(run+"-2"); }
        if(scenario.equals("wrong-revision")) jdbc.update(
                "UPDATE graph_run_binding SET revision=99 WHERE system_key=? AND run_id=?",system,run);
        if(scenario.equals("corrupt-hash")) jdbc.update(
                "UPDATE graph_topology SET definition_json=? WHERE system_key=? AND content_hash=?",
                definition.toString().replace("Static A v1","Tampered label"),system,hash);
        if(scenario.equals("foreign-system")) {
            // Correct canonical hash/revision but foreign declared system: independent identity guard.
            JsonNode foreign=publish(((com.fasterxml.jackson.databind.node.ObjectNode)definition.deepCopy()).put("system","foreign-system"));
            jdbc.update("UPDATE graph_run_binding SET content_hash=?,revision=? WHERE system_key=? AND run_id=?",
                    foreign.path("contentHash").asText(),foreign.path("revision").asLong(),system,run);
        }
        ingest(scenario.equals("wrong-graph")?graph+"-wrong":graph,runs);
        var before=stored();
        assertThat(get(trace,200).at("/data/graphDefinition").isNull()).isTrue();
        assertThat(stored()).isEqualTo(before);
    }

    @Test void foreignStaticTraceAndAbsentTraceHaveSameHttp404() throws Exception {
        bind(run,hash); ingest(graph,List.of(run));
        // Revoke this test user's only grant; do not change the trace or graph to manufacture denial.
        jdbc.update("DELETE FROM obs_user_system_scope WHERE system_key=?",system);
        assertThat(get(trace,404)).isEqualTo(get(id(32),404));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spans WHERE trace_id=?",Long.class,trace)).isEqualTo(1);
    }

    @Test void repeatedAndEqualIndexBranchExecutionsSurviveReplayAndHumanProjection() throws Exception {
        var inputs = List.of(Map.of("executionId","round-1","nodeId","a","index",0),
                Map.of("executionId","round-2","nodeId","a","predecessorNodeId","a","index",1),
                Map.of("executionId","left","nodeId","b","predecessorNodeId","a","index",2),
                Map.of("executionId","right","nodeId","c","predecessorNodeId","a","index",2));
        var body = Map.of("systemKey",system,"graphId",graph,"runId",run,"contentHash",hash,"executions",inputs);
        post("/api/v1/graph-runs",body,200); post("/api/v1/graph-runs",body,200);
        ingest(graph,List.of(run));
        var before = stored();
        var business = get(trace,200).at("/data/businessRuns/0");
        assertThat(business.path("executionListComplete").asBoolean()).isFalse();
        assertThat(business.path("executions").size()).isEqualTo(4);
        Set<String> executionIds = new HashSet<>();
        business.path("executions").forEach(e -> executionIds.add(e.path("executionId").asText()));
        assertThat(executionIds).containsExactlyInAnyOrder("round-1","round-2","left","right");
        Set<String> relations = new HashSet<>();
        business.path("edges").forEach(e -> relations.add(e.path("from").asText()+":"+e.path("to").asText()));
        assertThat(relations).containsExactlyInAnyOrder("a:a","a:b","a:c");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM graph_run_execution WHERE system_key=? AND run_id=?",
                Long.class,system,run)).isEqualTo(4);
        assertThat(stored()).isEqualTo(before);
    }

    private JsonNode publish(JsonNode body) throws Exception {
        return post("/api/v1/graph-topologies",Map.of("systemKey",system,"graphId",graph,"source","static_api","definition",body),200);
    }
    private void bind(String runId,String contentHash) throws Exception {
        post("/api/v1/graph-runs",Map.of("systemKey",system,"graphId",graph,"runId",runId,"contentHash",contentHash,
                "executions",List.of(Map.of("executionId","exec-a","nodeId","a","index",0),
                        Map.of("executionId","exec-b","nodeId","b","predecessorNodeId","a","index",1))),200);
    }
    private void ingest(String graphId,List<String> runs) throws Exception {
        String now=String.valueOf(System.currentTimeMillis()*1_000_000L);
        List<Object> spans=new ArrayList<>();
        for(String runId:runs) spans.add(Map.of("traceId",trace,"spanId",id(16),"name","agent.graph.run static-contract",
                "kind",1,"startTimeUnixNano",now,"endTimeUnixNano",now,"status",Map.of("code",1),
                "attributes",List.of(attr("ai.span.kind","GRAPH_RUN"),attr("graph.id",graphId),attr("graph.run.id",runId))));
        JsonNode response=post("/api/v1/traces",Map.of("resourceSpans",List.of(Map.of(
                "resource",Map.of("attributes",List.of(attr("service.name",system+"-agent"))),
                "scopeSpans",List.of(Map.of("scope",Map.of("name","static-topology-contract"),"spans",spans))))),200);
        assertThat(response.at("/data/parsed").asInt()).isEqualTo(runs.size());
        assertThat(response.at("/data/failed").asInt()).isZero();
    }
    private List<Map<String,Object>> stored() {
        return jdbc.query("SELECT span_id,system_key,attributes FROM spans WHERE trace_id=? ORDER BY span_id",
                (rs,n)->Map.<String,Object>of("span_id",rs.getString(1),"system_key",rs.getString(2),"attributes",rs.getString(3)),trace);
    }
    private JsonNode get(String traceId,int status) throws Exception { return send(human,"GET","/api/v1/traces/"+traceId,null,false,status); }
    private JsonNode post(String path,Object body,int status) throws Exception { return send(machine,"POST",path,body,true,status); }
    private URI uri(String path) {return URI.create("http://127.0.0.1:"+port+path);}
    private JsonNode send(HttpClient client,String method,String path,Object body,boolean token,int expected) throws Exception {
        var builder=HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(30));
        if(token) builder.header("Authorization","Bearer "+TOKEN);
        if(body==null) builder.GET(); else builder.header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(method+" "+path+" "+response.body()).isEqualTo(expected);
        JsonNode json=mapper.readTree(response.body());
        if(!path.contains("/auth/")) evidence.add(Map.of("path",path,"status",response.statusCode(),"response",json));
        return json;
    }
    private static Map<String,Object> attr(String key,String value) {return Map.of("key",key,"value",Map.of("stringValue",value));}
    private static String id(int chars) {return UUID.randomUUID().toString().replace("-","").substring(0,chars);}
    @AfterEach void save(TestInfo info) throws Exception {
        Path output=Path.of("../../tmp/test/jiuwen-topology-20261013",System.getProperty("task1.evidenceRun","run-"+System.currentTimeMillis()),
                info.getTestMethod().orElseThrow().getName()+"-"+trace+".json").toAbsolutePath().normalize();
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),Map.of("test",info.getDisplayName(),
                "boundary","synthetic static API / real HTTP / isolated H2 / VIEWER, not native graph definition",
                "requests",evidence,"sql",stored()));
    }
}
