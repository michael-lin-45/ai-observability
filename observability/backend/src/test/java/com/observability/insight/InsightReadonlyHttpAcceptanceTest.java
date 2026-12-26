package com.observability.insight;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthUser;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.repository.*;
import com.observability.service.RedisMetricsService;
import org.h2.api.Trigger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.*;

/** Actual HTTP/SQL write-attempt witness. No native Agent, model-provider or Redis signoff. */
@SpringBootTest(classes=ObservabilityBackendApplication.class,
        webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
@Import(InsightReadonlyHttpAcceptanceTest.ExplanationConfiguration.class)
class InsightReadonlyHttpAcceptanceTest {
    private static final List<InsightExplanationPort.Request> MODEL_REQUESTS=new CopyOnWriteArrayList<>();
    private static volatile String MODEL_MODE="unavailable";
    @TestConfiguration static class ExplanationConfiguration {
        @Bean InsightExplanationPort controlledExplanationPort() {
            return request->{
                MODEL_REQUESTS.add(request);
                if(MODEL_MODE.equals("unavailable")) return java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("controlled offline provider"));
                String json=MODEL_MODE.equals("invalid") ? "not-json" : "{\"conclusion\":\"Controlled advisory\",\"impact\":\"Review only\",\"recommendedAction\":\"Inspect only\",\"confidence\":0.8,\"evidenceRefs\":[\"metric:"+request.metricId()+"\"]}";
                return java.util.concurrent.CompletableFuture.completedFuture(new InsightExplanationPort.Response("controlled-local-provider",json));
            };
        }
    }
    private static final String DB="jdbc:h2:mem:insight-readonly-"+UUID.randomUUID()
            +";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String SYSTEM="insight-readonly";
    private static final List<String> PROTECTED=List.of(
            "sessions","session_turns","session_fact_events","session_event_inbox","reliable_fact_outbox",
            "metric_fact","metrics_agg","spans","logs","business_events","obs_system","obs_system_producer",
            "display_config","metric_catalog_version","metric_catalog_entry","alert_rules","alert_events",
            "graph_topology","graph_run_binding","graph_run_execution","insight_finding_audit");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->DB);
        r.add("OBS_BOOTSTRAP_ADMIN_USERNAME",()->"insight-bootstrap");
        r.add("OBS_BOOTSTRAP_ADMIN_PASSWORD",()->"A-"+UUID.randomUUID()+"!9");
        r.add("server.address",()->"127.0.0.1");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired PasswordEncoder encoder;
    @Autowired SessionRepository sessions;
    @Autowired SessionTurnRepository turns;
    @MockBean RedisMetricsService redis;
    private HttpClient human;
    private String csrf;
    private String sid;
    private final List<Map<String,Object>> requests=new ArrayList<>();

    public static final class WriteWitness implements Trigger {
        static volatile boolean armed;
        static final List<String> attempts=new CopyOnWriteArrayList<>();
        private String table;
        @Override public void init(Connection connection,String schema,String name,String table,boolean before,int type) {
            this.table=table;
        }
        @Override public void fire(Connection connection,Object[] oldRow,Object[] newRow) {
            if(armed) attempts.add(table);
        }
    }

    @BeforeEach void prepare() throws Exception {
        MODEL_MODE="unavailable"; MODEL_REQUESTS.clear();
        WriteWitness.armed=false; WriteWitness.attempts.clear();
        try(var connection=jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:insight-readonly-");
        }
        for(String table:PROTECTED) jdbc.execute("CREATE TRIGGER IF NOT EXISTS witness_"+table
                +" BEFORE INSERT, UPDATE, DELETE ON "+table+" CALL '"+WriteWitness.class.getName()+"'");
        Instant at=InsightWindow.floorToStep(Instant.now()).minusSeconds(10);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM obs_system WHERE system_key=?",Long.class,SYSTEM)==0) {
            jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,?,?,?,?,?)",
                    SYSTEM,SYSTEM,"ACTIVE","legacy-default-v1","[]",at,at);
            jdbc.update("INSERT INTO obs_system_producer(system_key,producer,created_at) VALUES (?,?,?)",SYSTEM,"insight-producer",at);
        }
        sid="readonly-session-"+UUID.randomUUID().toString().substring(0,8);
        sessions.saveAndFlush(Session.builder().systemKey(SYSTEM).producer("insight-producer").sessionId(sid)
                .startTime(at).endTime(at.plusSeconds(8)).durationMs(8_000L).durationSeconds(8L)
                .turnCount(1).status("completed").satisfactionRating("unsatisfied").intentFlow("readonly")
                .build());
        turns.saveAndFlush(SessionTurn.builder().systemKey(SYSTEM).producer("insight-producer").sessionId(sid)
                .turnId("turn-1").turnNumber(1).timestamp(at).status("completed").durationMs(8_000L)
                .userMessage("Controlled readonly input").aiResponse("Controlled readonly output").build());
        jdbc.update("INSERT INTO metric_fact(fingerprint,metric_id,canonical_name,window_start,window_end,agg_window,"
                +"metric_value,sample_count,sample_sum,instrument_type,temporality,tags_json,source,status,observed_at,ingested_at,system_key)"
                +" VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",UUID.randomUUID().toString(),"RUN-011",
                "gen_ai.client.token.usage",at.minusSeconds(300),at,"5m",7.0,1.0,7.0,"COUNTER","DELTA",
                "{\"gen_ai.token.type\":\"input\"}","insight-readonly","FRESH",at,at,SYSTEM);
        String username="insight-admin-"+UUID.randomUUID().toString().substring(0,8),password="A-"+UUID.randomUUID()+"!9";
        users.saveAndFlush(AuthUser.builder().username(username).displayName(username).enabled(true)
                .mustChangePassword(false).passwordHash(encoder.encode(password))
                .createdAt(at).updatedAt(at).roles(Set.of(roles.findByCode("SUPER_ADMIN").orElseThrow())).build());
        human=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        csrf=send("GET","/api/v1/auth/csrf").at("/data/token").asText();
        var login=human.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .header("Content-Type","application/x-www-form-urlencoded").header("X-XSRF-TOKEN",csrf)
                .POST(HttpRequest.BodyPublishers.ofString("username="+username+"&password="
                        +URLEncoder.encode(password,StandardCharsets.UTF_8))).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        csrf=send("GET","/api/v1/auth/csrf").at("/data/token").asText();
        requests.clear();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions WHERE system_key=?",Long.class,SYSTEM)).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_turns WHERE system_key=?",Long.class,SYSTEM)).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact WHERE system_key=?",Long.class,SYSTEM)).isPositive();
    }

    @AfterEach void evidence(TestInfo info) throws Exception {
        WriteWitness.armed=false;
        Path target=Path.of("../../tmp/test/jiuwen-insight-batch-20261013",
                System.getProperty("task1.evidenceRun","run-"+System.currentTimeMillis()),
                info.getTestMethod().orElseThrow().getName()+".json").toAbsolutePath().normalize();
        Files.createDirectories(target.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(target.toFile(),Map.of(
                "test",info.getTestMethod().orElseThrow().getName(),"requests",requests,
                "protectedTables",PROTECTED,"writeAttempts",List.copyOf(WriteWitness.attempts),
                "boundary","actual HTTP and statement-level isolated H2 witness; authentication/security audit excluded; no native model/Agent/Redis acceptance"));
    }

    @Test void v2OverviewSevenTabsAndRefreshNeverAttemptFactOrConfigurationWrites() throws Exception {
        String before=digest(); WriteWitness.armed=true;
        JsonNode overview=send("GET","/api/v1/ai/insights/v2/overview?range=6h&systemKey="+SYSTEM).path("data");
        assertThat(overview.path("coverage").size()).isEqualTo(99);
        JsonNode tokenRow=null;
        for(JsonNode row:overview.path("coverage")) if(row.path("metricId").asText().equals("RUN-011")) tokenRow=row;
        assertThat(tokenRow).isNotNull();
        assertThat(tokenRow.path("value").isNumber()).isTrue();
        assertThat(tokenRow.path("value").asDouble()).isPositive();
        String snapshot=overview.path("snapshotId").asText(); assertThat(snapshot).isNotBlank();
        for(String tab:List.of("diagnosis","accuracy","perf","token","external","funnel","satisfaction")) {
            JsonNode data=send("GET","/api/v1/ai/insights/v2/tabs/"+tab+"?range=6h&systemKey="+SYSTEM
                    +"&snapshotId="+URLEncoder.encode(snapshot,StandardCharsets.UTF_8)).path("data");
            assertThat(data.path("snapshotId").asText()).isEqualTo(snapshot);
            assertThat(data.path("tabKey").asText()).isEqualTo(tab);
        }
        assertThat(send("POST","/api/v1/ai/insights/v2/refresh?range=6h&systemKey="+SYSTEM).at("/data/refreshed").asBoolean()).isTrue();
        assertThat(WriteWitness.attempts).isEmpty(); assertThat(digest()).isEqualTo(before);
    }

    @Test void v2FactMetadataIsSameAcrossTabsScopedAndReadonlyWithoutClobDisclosure() throws Exception {
        Instant at=InsightWindow.floorToStep(Instant.now()).minusSeconds(10);
        String event=UUID.randomUUID().toString();
        for(String producer:List.of("insight-producer","insight-second-producer")) {
            jdbc.update("INSERT INTO session_fact_events(schema_version,event_id,event_type,occurred_at,producer,system_key,session_id,sequence_no,safe_projection_json,received_at) VALUES ('v1',?,'CONTEXT_COMMITTED',?,?,?,?,1,?,?)",
                    event,at,producer,SYSTEM,sid,"{\"secret\":\"sk-do-not-disclose-fixture999\"}",at);
        }
        jdbc.update("INSERT INTO session_fact_events(schema_version,event_id,event_type,occurred_at,producer,system_key,session_id,sequence_no,safe_projection_json,received_at) VALUES ('v1',?,'TRAJECTORY_RECORDED',?,?,?,?,1,'{}',?)",
                event,at,"outside-producer","outside-system",sid,at);
        String before=digest(); WriteWitness.armed=true;
        JsonNode overview=send("GET","/api/v1/ai/insights/v2/overview?range=6h&systemKey="+SYSTEM).path("data");
        JsonNode refs=overview.path("fact_evidence_refs");
        assertThat(overview.path("factEvidenceStatus").asText()).isEqualTo("AVAILABLE");
        // Earlier test methods may have left other safe facts in this isolated schema; inspect our exact session.
        List<JsonNode> ours=new ArrayList<>();
        for(JsonNode ref:refs) {
            assertThat(ref.path("systemKey").asText()).isEqualTo(SYSTEM);
            assertThat(ref.path("relation").asText()).isEqualTo("WINDOW_CONTEXT");
            if(ref.path("sessionId").asText().equals(sid)) ours.add(ref);
        }
        assertThat(ours).hasSize(2);
        assertThat(ours.stream().map(r->r.path("refId").asText()).distinct().count()).isEqualTo(2);
        assertThat(ours.stream().map(r->r.path("producer").asText()).toList())
                .containsExactlyInAnyOrder("insight-producer","insight-second-producer");
        assertThat(overview.toString()).doesNotContain("do-not-disclose-fixture999","outside-system","safe_projection_json");
        String snapshot=overview.path("snapshotId").asText();
        for(String tab:List.of("diagnosis","accuracy","perf","token","external","funnel","satisfaction")) {
            JsonNode data=send("GET","/api/v1/ai/insights/v2/tabs/"+tab+"?range=6h&systemKey="+SYSTEM
                    +"&snapshotId="+URLEncoder.encode(snapshot,StandardCharsets.UTF_8)).path("data");
            assertThat(data.path("fact_evidence_refs")).isEqualTo(refs);
            assertThat(data.path("factEvidenceStatus")).isEqualTo(overview.path("factEvidenceStatus"));
        }
        assertThat(WriteWitness.attempts).isEmpty();
        assertThat(digest()).isEqualTo(before);
    }

    @Test void realV2ModelBoundaryWhitelistAndFailureFallbackKeepHttpAndRuleSuccessful() throws Exception {
        Instant at=InsightWindow.floorToStep(Instant.now()).minusSeconds(10);
        jdbc.update("INSERT INTO metric_fact(fingerprint,metric_id,canonical_name,window_start,window_end,agg_window,metric_value,sample_count,sample_sum,instrument_type,temporality,tags_json,source,status,observed_at,ingested_at,system_key) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(),"RUN-004","gen_ai.client.operation.time_to_first_chunk",at.minusSeconds(300),at,"5m",8000d,40d,320000d,"TIMER","DELTA",
                "{\"controlled_secret\":\"sk-should-not-reach-provider999\"}","insight-readonly","FRESH",at,at,SYSTEM);
        // The rule uses P95; a TIMER mean alone deliberately does not invent its distribution.
        jdbc.update("UPDATE metric_fact SET p95=8000 WHERE system_key=? AND metric_id='RUN-004'",SYSTEM);
        String before=digest(); WriteWitness.armed=true;
        for(String mode:List.of("unavailable","invalid","valid")) {
            MODEL_MODE=mode; MODEL_REQUESTS.clear();
            send("POST","/api/v1/ai/insights/v2/refresh?range=6h&systemKey="+SYSTEM);
            JsonNode data=send("GET","/api/v1/ai/insights/v2/overview?range=6h&systemKey="+SYSTEM).path("data");
            JsonNode finding=null;
            for(JsonNode item:data.path("topInsights")) if(item.path("metricId").asText().equals("RUN-004")) finding=item;
            assertThat(finding).as("RUN-004 must really form a fresh eligible finding").isNotNull();
            assertThat(finding.path("conclusion").asText()).isNotBlank().isNotEqualTo("Controlled advisory");
            assertThat(finding.at("/explanation/status").asText()).isEqualTo(mode.equals("valid")?"MODEL_SUPPLEMENT":"RULE_ONLY");
            if(!mode.equals("valid")) assertThat(finding.at("/explanation/reason").asText()).isEqualTo(mode.equals("invalid")?"INVALID_JSON":"UNAVAILABLE");
            assertThat(MODEL_REQUESTS).isNotEmpty();
            for(var request:MODEL_REQUESTS) {
                String payload=mapper.writeValueAsString(request);
                assertThat(payload).doesNotContain("should-not-reach-provider999","controlled_secret","tags","safe_projection","sessionId",SYSTEM);
                assertThat(Double.isFinite(request.value())).isTrue();
            }
        }
        assertThat(WriteWitness.attempts).isEmpty(); assertThat(digest()).isEqualTo(before);
    }

    @Test void legacyReportRootCauseSuggestionsAndRefreshNeverAttemptProtectedWrites() throws Exception {
        String before=digest(); WriteWitness.armed=true;
        for(String endpoint:List.of("/api/v1/ai/insights-report","/api/v1/ai/insights/bottlenecks",
                "/api/v1/ai/insights/root-cause/"+sid,"/api/v1/ai/insights/unsatisfied",
                "/api/v1/ai/insights/conversion","/api/v1/ai/insights/actions")) send("GET",endpoint+"?systemKey="+SYSTEM);
        send("POST","/api/v1/ai/insights/refresh?systemKey="+SYSTEM);
        assertThat(WriteWitness.attempts).isEmpty(); assertThat(digest()).isEqualTo(before);
    }

    @Test void statementWitnessDetectsZeroRowAndRolledBackWritesEvenWhenFinalDataIsUnchanged() throws Exception {
        String before=digest(); WriteWitness.armed=true;
        assertThat(jdbc.update("UPDATE sessions SET status=status WHERE session_id='not-a-session'")).isZero();
        try(var connection=jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try(var statement=connection.prepareStatement("UPDATE sessions SET status='witness-control' WHERE session_id=?")) {
                statement.setString(1,sid); assertThat(statement.executeUpdate()).isEqualTo(1);
            } finally { connection.rollback(); }
        }
        assertThat(WriteWitness.attempts).containsExactly("sessions","sessions");
        assertThat(digest()).isEqualTo(before);
    }

    private JsonNode send(String method,String path) throws Exception {
        var request=HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(60));
        if(!method.equals("GET")) request.header("X-XSRF-TOKEN",csrf);
        var response=human.send(request.method(method,HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.ofString());
        JsonNode data=mapper.readTree(response.body());
        if(!path.contains("/auth/")) requests.add(Map.of("method",method,"path",path,"httpStatus",response.statusCode(),"code",data.path("code").asInt(-1)));
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        assertThat(data.path("code").asInt(-1)).as(path).isZero();
        return data;
    }
    private URI uri(String path) { return URI.create("http://127.0.0.1:"+port+path); }
    private String digest() throws Exception {
        var data=new LinkedHashMap<String,List<String>>();
        for(String table:PROTECTED) {
            List<String> rows=jdbc.query("SELECT * FROM "+table,(row,n)->{
                var values=new LinkedHashMap<String,Object>();
                for(int c=1;c<=row.getMetaData().getColumnCount();c++) {
                    Object value=row.getObject(c);
                    values.put(row.getMetaData().getColumnLabel(c),value instanceof Clob?row.getString(c):value);
                }
                try { return mapper.writeValueAsString(values); } catch(Exception failure) { throw new IllegalStateException(failure); }
            });
            data.put(table,rows.stream().sorted().toList());
        }
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(data)));
    }
}
