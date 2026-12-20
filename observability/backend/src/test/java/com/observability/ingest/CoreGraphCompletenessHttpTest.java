package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthUser;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.service.RedisMetricsService;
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
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Real isolated H2, machine ingestion and human HTTP; fixtures are not bank native acceptance. */
@SpringBootTest(classes=ObservabilityBackendApplication.class,
        webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={"observability.demo.seed-systems=true",
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
class CoreGraphCompletenessHttpTest {
    private static final String SYSTEM="mobile-bank-jiuwen-java", PRODUCER="mobile-bank-jiuwen-java-workflow";
    private static final String DB="jdbc:h2:mem:core-final-"+UUID.randomUUID()
            +";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String TOKEN=UUID.randomUUID().toString();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->DB);r.add("OBS_INGEST_TOKEN",()->TOKEN);r.add("OBS_INGEST_SYSTEMS",()->SYSTEM);
        r.add("OBS_BOOTSTRAP_ADMIN_USERNAME",()->"core-final-bootstrap");
        r.add("OBS_BOOTSTRAP_ADMIN_PASSWORD",()->"A-"+UUID.randomUUID()+"!9");r.add("server.address",()->"127.0.0.1");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired PasswordEncoder encoder;
    @MockBean RedisMetricsService redis;
    private URI uri(String path){return URI.create("http://127.0.0.1:"+port+path);}
    private JsonNode post(HttpClient client,String path,Object body,boolean machine) throws Exception {
        var request=HttpRequest.newBuilder(uri(path)).header("Content-Type","application/json");
        if(machine)request.header("Authorization","Bearer "+TOKEN);
        var result=client.send(request.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).as(path+" "+result.body()).isEqualTo(200);return mapper.readTree(result.body());
    }
    @ParameterizedTest @ValueSource(strings={"sealed","partial","unsealed","no-final-count","other-source"})
    void finalMetadataAndActualStoredRowsControlHttpCompleteness(String scenario) throws Exception {
        try(var c=jdbc.getDataSource().getConnection()){
            assertThat(c.getMetaData().getURL()).startsWith("jdbc:h2:mem:core-final-");
        }
        String suffix=UUID.randomUUID().toString().substring(0,8),graph="bank.http-"+suffix,run="run-"+suffix;
        String trace=UUID.randomUUID().toString().replace("-",""),password="A-"+UUID.randomUUID()+"!9",name="core-final-"+suffix;
        var user=users.saveAndFlush(AuthUser.builder().username(name).displayName(name).enabled(true)
                .mustChangePassword(false).passwordHash(encoder.encode(password)).createdAt(Instant.now()).updatedAt(Instant.now())
                .roles(Set.of(roles.findByCode("VIEWER").orElseThrow())).build());
        jdbc.update("INSERT INTO obs_user_system_scope(user_id,system_key,granted_by,created_at) VALUES (?,?,?,?)",user.getId(),SYSTEM,"core-final-contract",Instant.now());
        HttpClient human=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        var csrfResponse=human.send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).GET().build(),HttpResponse.BodyHandlers.ofString());
        String csrf=mapper.readTree(csrfResponse.body()).at("/data/token").asText();
        var login=human.send(HttpRequest.newBuilder(uri("/api/v1/auth/login")).header("X-XSRF-TOKEN",csrf)
                .header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString("username="+name+"&password="+URLEncoder.encode(password,StandardCharsets.UTF_8))).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        HttpClient machine=HttpClient.newHttpClient();
        var definition=Map.of("schema_version","1","graph_id",graph,"version","2.0.0",
                "nodes",List.of(Map.of("id","start"),Map.of("id","left"),Map.of("id","right"),Map.of("id","end")),
                "edges",List.of(Map.of("from","start","to","left"),Map.of("from","left","to","end")));
        String hash=post(machine,"/api/v1/graph-topologies",Map.of("systemKey",SYSTEM,"graphId",graph,"source",scenario.equals("other-source")?"static_api":"workflow_snapshot","definition",definition),true).path("contentHash").asText();
        assertThat(hash).hasSize(64);
        var rows=new ArrayList<Map<String,Object>>();
        rows.add(Map.of("executionId","e0","nodeId","start","index",0));
        rows.add(Map.of("executionId","e1","nodeId","left","predecessorNodeId","start","index",1));
        if(!scenario.equals("partial"))rows.add(Map.of("executionId","e2","nodeId","end","predecessorNodeId","left","index",2));
        Map<String,Object> body=new LinkedHashMap<>(Map.of("systemKey",SYSTEM,"graphId",graph,"runId",run,"contentHash",hash,"executions",rows));
        if(!scenario.equals("unsealed"))body.put("finishedAt",Instant.now().toString());
        if(!scenario.equals("no-final-count"))body.put("totalSteps",3);
        post(machine,"/api/v1/graph-runs",body,true);
        String now=String.valueOf(System.currentTimeMillis()*1_000_000L);
        post(machine,"/api/v1/traces",Map.of("resourceSpans",List.of(Map.of(
                "resource",Map.of("attributes",List.of(attr("service.name",PRODUCER))),
                "scopeSpans",List.of(Map.of("scope",Map.of("name","core-final-http-contract"),"spans",List.of(Map.of(
                        "traceId",trace,"spanId",UUID.randomUUID().toString().replace("-","").substring(0,16),"name","graph.run","kind",1,
                        "startTimeUnixNano",now,"endTimeUnixNano",now,"attributes",List.of(attr("ai.span.kind","GRAPH_RUN"),attr("graph.id",graph),attr("graph.run.id",run))))))))),true);
        var response=human.send(HttpRequest.newBuilder(uri("/api/v1/traces/"+trace+"?systemKey="+SYSTEM)).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        var detail=mapper.readTree(response.body());var projected=detail.at("/data/businessRuns/0");
        assertThat(projected.path("runId").asText()).isEqualTo(run);
        assertThat(projected.path("executionListComplete").asBoolean()).isEqualTo(scenario.equals("sealed"));
        assertThat(projected.path("executions").size()).isEqualTo(rows.size());
        var absent=mapper.valueToTree(projected.path("nodes")).findValues("state");
        assertThat(absent.toString()).contains(scenario.equals("sealed")?"NOT_EXECUTED":"UNKNOWN");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM graph_run_execution WHERE system_key=? AND run_id=?",Long.class,SYSTEM,run)).isEqualTo((long)rows.size());
        String output=System.getProperty("core.final.evidence.dir","");
        if(!output.isBlank()){var dir=Path.of(output);Files.createDirectories(dir);Files.writeString(dir.resolve(scenario+".json"),detail.toPrettyString());}
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void applicationLogCompatibilityTraversesRawNormalizerTypedStorageAndHumanRead(boolean failed)throws Exception{
        var fixture=new BankFailedTurnLogContractTest();var payload=fixture.fixture(failed);var record=fixture.record(payload);
        String trace=UUID.randomUUID().toString().replace("-","");record.put("traceId",trace);
        record.put("timeUnixNano",String.valueOf(System.currentTimeMillis()*1_000_000L));
        HttpClient machine=HttpClient.newHttpClient();post(machine,"/api/v1/logs",payload,true);
        String name="log-contract-"+trace.substring(0,8),password="A-"+UUID.randomUUID()+"!9";
        var user=users.saveAndFlush(AuthUser.builder().username(name).displayName(name).enabled(true)
                .mustChangePassword(false).passwordHash(encoder.encode(password)).createdAt(Instant.now()).updatedAt(Instant.now())
                .roles(Set.of(roles.findByCode("VIEWER").orElseThrow())).build());
        jdbc.update("INSERT INTO obs_user_system_scope(user_id,system_key,granted_by,created_at) VALUES (?,?,?,?)",user.getId(),SYSTEM,"log-contract",Instant.now());
        HttpClient human=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        String csrf=mapper.readTree(human.send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).GET().build(),HttpResponse.BodyHandlers.ofString()).body()).at("/data/token").asText();
        var login=human.send(HttpRequest.newBuilder(uri("/api/v1/auth/login")).header("X-XSRF-TOKEN",csrf)
                .header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString("username="+name+"&password="+URLEncoder.encode(password,StandardCharsets.UTF_8))).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        // A wrong event/severity pair and a foreign producer must not add records beside the accepted one.
        var wrongPair=payload.deepCopy();fixture.record(wrongPair).put("severityText",failed?"INFO":"ERROR").put("severityNumber",failed?9:17);
        post(machine,"/api/v1/logs",wrongPair,true);
        var wrongOwner=payload.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)fixture.record(wrongOwner).at("/attributes/0/value")).put("stringValue","foreign-producer");
        post(machine,"/api/v1/logs",wrongOwner,true);
        var response=human.send(HttpRequest.newBuilder(uri("/api/v1/logs?traceId="+trace+"&systemKey="+SYSTEM)).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);var detail=mapper.readTree(response.body());
        assertThat(detail.at("/data/content").size()).isEqualTo(1);var log=detail.at("/data/content/0");
        assertThat(log.path("message").asText()).isEqualTo(failed?"workflow.turn.failed":"workflow.turn.observed");
        assertThat(log.path("level").asText()).isEqualTo(failed?"ERROR":"INFO");
        assertThat(log.path("traceId").asText()).isEqualTo(trace);
        assertThat(log.path("sessionId").asText()).isEqualTo("failed-log-contract-session");
        assertThat(log.path("turnId").asText()).isEqualTo("22222222-2222-4222-8222-222222222222");
        String output=System.getProperty("core.final.evidence.dir","");
        if(!output.isBlank()){var dir=Path.of(output);Files.createDirectories(dir);Files.writeString(dir.resolve(failed?"failed-log.json":"observed-log.json"),detail.toPrettyString());}
    }
    private Map<String,Object> attr(String key,String value){return Map.of("key",key,"value",Map.of("stringValue",value));}
}
