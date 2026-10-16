package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.model.AuthUser;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.*;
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

/** Real machine intake -> isolated SQL -> logged-in VIEWER query. No browser/Redis acceptance. */
@SpringBootTest(classes=ObservabilityBackendApplication.class,
        webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
class AuthorizedSetQueryHttpAcceptanceTest {
    private static final String DB="jdbc:h2:mem:authorized-query-"+UUID.randomUUID()
            +";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String TOKEN=UUID.randomUUID().toString();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",()->DB);
        registry.add("OBS_INGEST_TOKEN",()->TOKEN);
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME",()->"query-bootstrap");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD",()->"A-"+UUID.randomUUID()+"!9");
        registry.add("server.address",()->"127.0.0.1");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MetricRejectionLedger ledger;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired PasswordEncoder encoder;
    @MockBean RedisMetricsService redis;
    private final HttpClient machine=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Map<String,Object>> evidence=new ArrayList<>();
    private HttpClient human;
    private String csrf;
    private Instant at;
    private String a,b,c;
    private Long viewerId;

    @BeforeEach void prepare() throws Exception {
        try(var connection=jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:authorized-query-");
        }
        ledger.flush();
        for(String table:List.of("reliable_fact_outbox","session_turns","sessions","session_fact_events",
                "session_event_inbox","session_event_quarantine","spans","logs","metric_fact",
                "obs_metric_rejection","observation_identity_quarantine")) jdbc.update("DELETE FROM "+table);
        String suffix=UUID.randomUUID().toString().substring(0,8);
        a="query-a-"+suffix; b="query-b-"+suffix; c="query-c-"+suffix;
        at=Instant.now().minusSeconds(60);
        int index=0;
        for(String system:List.of(a,b,c)) {
            register(system);
            String trace=String.format("%032x",++index);
            parsed(post("/v1/traces",trace(system,trace),200),1);
            parsed(post("/v1/logs",log(system,trace),200),1);
            parsed(post("/v1/metrics",metric(system,index==1?7:index==2?11:999),200),1);
            assertThat(post("/api/v1/sessions/events",session(system,trace),202).path("code").asInt()).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions",Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact WHERE metric_id='RUN-011'",Long.class)).isEqualTo(3);
        String name="query-viewer-"+suffix, password="A-"+UUID.randomUUID()+"!9";
        AuthUser user=users.saveAndFlush(AuthUser.builder().username(name).displayName(name).enabled(true)
                .mustChangePassword(false).passwordHash(encoder.encode(password))
                .createdAt(Instant.now()).updatedAt(Instant.now())
                .roles(Set.of(roles.findByCode("VIEWER").orElseThrow())).build());
        viewerId=user.getId();
        for(String system:List.of(a,b)) jdbc.update(
                "INSERT INTO obs_user_system_scope(user_id,system_key,granted_by,created_at) VALUES (?,?,?,?)",
                viewerId,system,"query-fixture",Instant.now());
        assertThat(jdbc.queryForList("SELECT system_key FROM obs_user_system_scope WHERE user_id=? ORDER BY system_key",
                String.class,viewerId)).containsExactly(a,b);
        human=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        csrf=send(human,"GET","/api/v1/auth/csrf",null,false,200).at("/data/token").asText();
        var login=human.send(HttpRequest.newBuilder(uri("/api/v1/auth/login")).timeout(Duration.ofSeconds(20))
                .header("Content-Type","application/x-www-form-urlencoded").header("X-XSRF-TOKEN",csrf)
                .POST(HttpRequest.BodyPublishers.ofString("username="+name+"&password="+URLEncoder.encode(password,StandardCharsets.UTF_8))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        csrf=send(human,"GET","/api/v1/auth/csrf",null,false,200).at("/data/token").asText();
    }

    @AfterEach void save(TestInfo info) throws Exception {
        var output=new LinkedHashMap<String,Object>();
        output.put("test",info.getTestMethod().orElseThrow().getName());
        output.put("boundary","real HTTP/VIEWER grants/isolated H2; no browser, Redis or production DB");
        output.put("systems",Map.of("a",a,"b",b,"unauthorized",c));
        output.put("requests",evidence);
        output.put("sql",facts());
        Path path=Path.of(info.getTestMethod().orElseThrow().getName().startsWith("log")
                        ? "../../tmp/test/jiuwen-lognav-20261012" : "../../tmp/test/jiuwen-query-20261012",
                System.getProperty("task1.evidenceRun","run-"+System.currentTimeMillis()),
                info.getTestMethod().orElseThrow().getName()+".json").toAbsolutePath().normalize();
        Files.createDirectories(path.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(),output);
    }

    @Test void qry01And09MetricCurvesAndActualDashboardBatchKeepBothAuthorizedSystems() throws Exception {
        var before=facts();
        for(String requested:Arrays.asList(null,a)) {
            List<String> expected=requested==null?List.of(a,b):List.of(a);
            JsonNode curve=get(metricPath(requested),200);
            scope(curve.at("/meta/applied_systems"),expected);
            points(curve.path("data"),expected);
            ObjectNode body=batch(requested);
            JsonNode dashboard=send(human,"POST","/api/v1/metrics/query/batch",body,false,200);
            scope(dashboard.at("/meta/applied_systems"),expected);
            points(dashboard.at("/data/RUN-011"),expected);
            JsonNode annotation=get("/api/v1/metrics/clock-skew-rejections"+query(requested),200);
            scope(annotation.at("/meta/applied_systems"),expected);
            assertThat(annotation.at("/data/count").asLong()).isZero();
        }
        assertThat(facts()).isEqualTo(before);
    }

    @Test void log03SessionAndProducerComeFromAuthorizedLogRow() throws Exception {
        for(String system:List.of(a,b)) {
            ObjectNode payload=log(system,String.format("%032x",system.equals(a)?1:2));
            ObjectNode record=(ObjectNode)payload.at("/resourceLogs/0/scopeLogs/0/logRecords/0");
            record.putObject("body").put("stringValue","log-nav-positive-"+system);
            ArrayNode attrs=(ArrayNode)record.path("attributes");
            attr(attrs,"session.id","query-shared-session"); attr(attrs,"obs.producer",system+"-producer");
            parsed(post("/v1/logs",payload,200),1);
        }
        var before=facts();
        JsonNode rows=get("/api/v1/logs?q=log-nav-positive",200).at("/data/content");
        assertThat(rows.size()).isEqualTo(2);
        for(JsonNode row:rows) {
            assertThat(row.path("sessionId").asText()).isEqualTo("query-shared-session");
            assertThat(row.path("producer").asText()).isEqualTo(row.path("systemKey").asText()+"-producer");
        }
        assertThat(get("/api/v1/logs?q=log-nav-positive&systemKey="+a,200).at("/data/content").size()).isEqualTo(1);
        assertThat(facts()).isEqualTo(before);
    }

    @Test void log03ConflictingAndCrossSystemProducerNeverFallBackToService() throws Exception {
        jdbc.update("UPDATE obs_system SET resource_service_names=? WHERE system_key=?",
                mapper.writeValueAsString(List.of(a+"-agent",a+"-producer")),a);
        for(String variant:List.of("registered-service","cross-system","producer-conflict","session-conflict","malformed")) {
            ObjectNode payload=log(a,String.format("%032x",1));
            ArrayNode resourceAttrs=(ArrayNode)payload.at("/resourceLogs/0/resource/attributes");
            resourceAttrs.removeAll(); attr(resourceAttrs,"service.name",a+"-producer");
            ObjectNode record=(ObjectNode)payload.at("/resourceLogs/0/scopeLogs/0/logRecords/0");
            record.putObject("body").put("stringValue","log-nav-negative-"+variant);
            ArrayNode attrs=(ArrayNode)record.path("attributes"); attr(attrs,"session.id","query-shared-session");
            if(variant.equals("cross-system")) attr(attrs,"producer",b+"-producer");
            if(variant.equals("producer-conflict")) {attr(attrs,"producer",a+"-producer");attr(attrs,"obs.producer",b+"-producer");}
            if(variant.equals("session-conflict")) attr(attrs,"session_id","different-session");
            parsed(post("/v1/logs",payload,200),1);
        }
        jdbc.update("UPDATE logs SET attributes=? WHERE message=?","not-json","log-nav-negative-malformed");
        JsonNode rows=get("/api/v1/logs?q=log-nav-negative",200).at("/data/content");
        assertThat(rows.size()).isEqualTo(5);
        for(JsonNode row:rows) {
            assertThat(row.path("systemKey").asText()).isEqualTo(a);
            String variant=row.path("message").asText().replace("log-nav-negative-","");
            assertThat(row.has("attributes")).isFalse();
            if(variant.equals("registered-service")) assertThat(row.path("producer").asText()).isEqualTo(a+"-producer");
            else if(!variant.equals("session-conflict")) assertThat(row.path("producer").isNull()).isTrue();
            if(variant.equals("session-conflict")||variant.equals("malformed")) assertThat(row.path("sessionId").isNull()).isTrue();
        }
    }

    @Test void log06UnknownResponseCodeRetainsGovernedRawValueWithoutGuessingOutcome() throws Exception {
        for(String variant:List.of("unknown","http-200","missing","conflict","pii")) {
            ObjectNode payload=log(a,String.format("%032x",1));
            ObjectNode record=(ObjectNode)payload.at("/resourceLogs/0/scopeLogs/0/logRecords/0");
            record.putObject("body").put("stringValue","log-code-"+variant);
            ArrayNode attrs=(ArrayNode)record.path("attributes");
            if(variant.equals("unknown")) attr(attrs,"response.code","  vendor-X42  ");
            if(variant.equals("http-200")) attr(attrs,"responseCode","200");
            if(variant.equals("conflict")) {attr(attrs,"response.code","0");attr(attrs,"response_code","FAILED");}
            if(variant.equals("pii")) attr(attrs,"response_code","手机号13800138000");
            parsed(post("/v1/logs",payload,200),1);
        }
        var before=facts();
        JsonNode rows=get("/api/v1/logs?q=log-code-",200).at("/data/content");
        assertThat(rows.size()).isEqualTo(5);
        for(JsonNode row:rows) {
            String variant=row.path("message").asText().replace("log-code-","");
            String status=variant.equals("missing")?"NOT_PROVIDED":variant.equals("conflict")?"CONFLICT":"UNKNOWN";
            assertThat(row.path("responseCodeStatus").asText()).isEqualTo(status);
            if(variant.equals("unknown")) assertThat(row.path("responseCode").asText()).isEqualTo("  vendor-X42  ");
            if(variant.equals("http-200")) assertThat(row.path("responseCode").asText()).isEqualTo("200");
            if(variant.equals("pii")) assertThat(row.path("responseCode").asText()).isEqualTo("手机号138****8000");
            if(variant.equals("missing")||variant.equals("conflict")) assertThat(row.path("responseCode").isNull()).isTrue();
            assertThat(row.has("attributes")).isFalse();
        }
        assertThat(facts()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT attributes FROM logs WHERE message='log-code-unknown'",String.class)).contains("  vendor-X42  ");
    }

    @Test void qry08And09TraceListsRetainLegacyFieldsAndScopedRows() throws Exception {
        listMatrix("/api/v1/traces","traceId","sessionId","statusCode","timestamp","durationMs");
    }
    @Test void qry08And09SessionListsRetainLegacyFieldsAndScopedRows() throws Exception {
        listMatrix("/api/v1/sessions","sessionId","producer","status","createdAt");
    }
    @Test void qry08And09LogListsRetainLegacyFieldsAndScopedRows() throws Exception {
        listMatrix("/api/v1/logs","traceId","spanId","message","level","timestamp");
    }

    @Test void qry09ClientCannotRefillScopesAndZeroGrantIsNotNoData() throws Exception {
        var before=facts();
        for(String path:List.of("/api/v1/traces","/api/v1/sessions","/api/v1/logs")) {
            JsonNode forged=get(path+"?applied_systems="+c+"&grantedSystemKeys="+c,200);
            listRows(forged.path("data"),List.of(a,b));
            get(path+"?systemKey="+c,403);
        }
        JsonNode forgedCurve=get(metricPath(null)+"&applied_systems="+c+"&grantedSystemKeys="+c,200);
        scope(forgedCurve.at("/meta/applied_systems"),List.of(a,b));
        points(forgedCurve.path("data"),List.of(a,b));
        ObjectNode forgedBatch=batch(null); forgedBatch.putArray("applied_systems").add(c);
        JsonNode dashboard=send(human,"POST","/api/v1/metrics/query/batch",forgedBatch,false,200);
        scope(dashboard.at("/meta/applied_systems"),List.of(a,b));
        points(dashboard.at("/data/RUN-011"),List.of(a,b));
        get(metricPath(c),403);
        send(human,"POST","/api/v1/metrics/query/batch",batch(c),false,403);
        get("/api/v1/metrics/clock-skew-rejections?systemKey="+c,403);
        JsonNode noData=get(metricPath(a).replace("RUN-011","RUN-012"),200);
        assertThat(noData.at("/data/status").asText()).isEqualTo("NO_DATA");
        assertThat(noData.at("/data/points").size()).isZero();
        scope(noData.at("/meta/applied_systems"),List.of(a));
        jdbc.update("DELETE FROM obs_user_system_scope WHERE user_id=?",viewerId);
        for(String path:List.of("/api/v1/traces","/api/v1/sessions","/api/v1/logs",metricPath(null),
                "/api/v1/metrics/clock-skew-rejections")) get(path,403);
        send(human,"POST","/api/v1/metrics/query/batch",batch(null),false,403);
        assertThat(facts()).isEqualTo(before);
    }

    private void listMatrix(String path,String... legacyFields) throws Exception {
        var before=facts();
        for(String requested:Arrays.asList(null,a)) {
            JsonNode result=get(path+query(requested),200).path("data");
            listRows(result,requested==null?List.of(a,b):List.of(a));
            for(JsonNode row:result.path("content"))
                for(String field:legacyFields) assertThat(row.has(field)).as(path+" preserves "+field).isTrue();
            // Logs historically expose applied_filters, not the session/trace page number.
            for(String field:List.of("content","totalElements","totalPages",
                    path.endsWith("/logs")?"applied_filters":"number"))
                assertThat(result.has(field)).as(path+" preserves "+field).isTrue();
        }
        assertThat(facts()).isEqualTo(before);
    }
    private void listRows(JsonNode result,List<String> expected) {
        scope(result.path("applied_systems"),expected);
        assertThat(result.path("totalElements").asInt()).isEqualTo(expected.size());
        assertThat(result.path("content").size()).isEqualTo(expected.size());
        List<String> actual=new ArrayList<>();
        for(JsonNode row:result.path("content")) {
            actual.add(row.path("system_key").asText());
            assertThat(row.path("systemKey").asText()).isEqualTo(row.path("system_key").asText());
        }
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }
    private void points(JsonNode result,List<String> expected) {
        assertThat(result.path("metricId").asText()).isEqualTo("RUN-011");
        assertThat(result.path("points").size()).isEqualTo(expected.size());
        Map<String,Double> actual=new TreeMap<>();
        for(JsonNode point:result.path("points")) {
            assertThat(point.path("system_key").asText()).isEqualTo(point.path("systemKey").asText()).isNotBlank();
            actual.put(point.path("system_key").asText(),point.path("value").asDouble());
        }
        Map<String,Double> wanted=new TreeMap<>(); wanted.put(a,7.0);
        if(expected.contains(b)) wanted.put(b,11.0);
        assertThat(actual).containsExactlyInAnyOrderEntriesOf(wanted);
    }
    private void scope(JsonNode value,List<String> expected) {
        List<String> actual=new ArrayList<>(); value.forEach(x->actual.add(x.asText()));
        assertThat(actual).containsExactlyElementsOf(expected);
    }
    private Map<String,Object> facts() {
        var result=new LinkedHashMap<String,Object>();
        for(String table:List.of("spans","logs","sessions","metric_fact","session_fact_events"))
            result.put(table,jdbc.query("SELECT * FROM "+table+" ORDER BY id",(row,n)->{
                var values=new LinkedHashMap<String,Object>();
                for(int column=1;column<=row.getMetaData().getColumnCount();column++) {
                    Object value=row.getObject(column);
                    values.put(row.getMetaData().getColumnLabel(column),value instanceof java.sql.Clob?row.getString(column):value);
                }
                return values;
            }));
        return result;
    }
    private void register(String system) throws Exception {
        jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,?,?,?,?,?)",
                system,system,"ACTIVE","legacy-default-v1",mapper.writeValueAsString(List.of(system+"-agent")),Instant.now(),Instant.now());
        jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,?)",
                system+"-producer",system,Instant.now());
    }
    private String query(String system) {return system==null?"":"?systemKey="+system;}
    private String metricPath(String system) {
        return "/api/v1/metrics/query?metricId=RUN-011&step=5m&from="+at.minusSeconds(300)+"&to="+at.plusSeconds(1)
                +(system==null?"":"&systemKey="+system);
    }
    private ObjectNode batch(String system) {
        ObjectNode body=mapper.createObjectNode().put("from",at.minusSeconds(300).toString()).put("to",at.plusSeconds(1).toString()).put("step","5m");
        body.putArray("metricIds").add("RUN-011"); if(system!=null) body.put("systemKey",system); return body;
    }
    private URI uri(String path) {return URI.create("http://127.0.0.1:"+port+path);}
    private JsonNode get(String path,int status) throws Exception {return send(human,"GET",path,null,false,status);}
    private JsonNode post(String path,ObjectNode body,int status) throws Exception {return send(machine,"POST",path,body,true,status);}
    private JsonNode send(HttpClient client,String method,String path,JsonNode body,boolean ingest,int expected) throws Exception {
        var request=HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(45));
        if(ingest) request.header("Authorization","Bearer "+TOKEN);
        else if(!method.equals("GET")) request.header("X-XSRF-TOKEN",csrf);
        if(body!=null) request.header("Content-Type","application/json");
        request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        var response=client.send(request.build(),HttpResponse.BodyHandlers.ofString());
        JsonNode result=mapper.readTree(response.body());
        if(!path.contains("auth/")) evidence.add(Map.of("method",method,"path",path,"status",response.statusCode(),"body",result));
        assertThat(response.statusCode()).as(path+": "+response.body()).isEqualTo(expected);
        if(expected==200) assertThat(result.path("code").asInt(-1)).isZero();
        return result;
    }
    private void parsed(JsonNode response,int count) {assertThat(response.at("/data/parsed").asInt(-1)).isEqualTo(count);}
    private String nanos(Instant value) {return Long.toString(value.toEpochMilli()*1_000_000);}
    private void attr(ArrayNode attrs,String key,String value) {attrs.addObject().put("key",key).putObject("value").put("stringValue",value);}
    private ObjectNode resource(String system) {
        ObjectNode node=mapper.createObjectNode(); attr(node.putArray("attributes"),"service.name",system+"-agent"); return node;
    }
    private ObjectNode trace(String system,String id) {
        ObjectNode root=mapper.createObjectNode(), rs=root.putArray("resourceSpans").addObject(); rs.set("resource",resource(system));
        ObjectNode span=rs.putArray("scopeSpans").addObject().putArray("spans").addObject()
                .put("traceId",id).put("spanId","1234567890abcdef").put("name","L0:query-fixture").put("kind",1)
                .put("startTimeUnixNano",nanos(at)).put("endTimeUnixNano",nanos(at.plusMillis(10)));
        span.putObject("status").put("code",1);
        ArrayNode attrs=span.putArray("attributes"); attr(attrs,"ai.agent.name","query-agent"); attr(attrs,"session.id","query-shared-session");
        return root;
    }
    private ObjectNode log(String system,String trace) {
        ObjectNode root=mapper.createObjectNode(), rs=root.putArray("resourceLogs").addObject(); rs.set("resource",resource(system));
        ObjectNode row=rs.putArray("scopeLogs").addObject().putArray("logRecords").addObject()
                .put("traceId",trace).put("spanId","1234567890abcdef").put("severityText","INFO").put("timeUnixNano",nanos(at));
        row.putObject("body").put("stringValue","query visible "+system); row.putArray("attributes"); return root;
    }
    private ObjectNode metric(String system,int value) {
        ObjectNode root=mapper.createObjectNode(), rs=root.putArray("resourceMetrics").addObject(); rs.set("resource",resource(system));
        ObjectNode metric=rs.putArray("scopeMetrics").addObject().putArray("metrics").addObject()
                .put("name","gen_ai.client.token.usage").put("unit","{token}");
        ObjectNode point=metric.putObject("sum").put("aggregationTemporality",1).put("isMonotonic",true)
                .putArray("dataPoints").addObject().put("asInt",Integer.toString(value))
                .put("startTimeUnixNano",nanos(at.minusSeconds(60))).put("timeUnixNano",nanos(at));
        attr(point.putArray("attributes"),"gen_ai.token.type","input"); return root;
    }
    private ObjectNode session(String system,String trace) {
        ObjectNode node=mapper.createObjectNode().put("schema_version","1.0").put("event_id",system+"-started")
                .put("event_type","SESSION_STARTED").put("occurred_at",at.toString()).put("producer",system+"-producer")
                .put("session_id","query-shared-session").putNull("turn_id").put("sequence",1).put("trace_id",trace)
                .putNull("graph_run_id").putNull("resume_of_graph_run_id").putNull("graph_id").put("status","STARTED").putNull("payload_ref");
        node.putObject("safe_projection").put("channel","query-fixture"); return node;
    }
}
