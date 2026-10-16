package com.observability.ingest;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.model.AuthUser;
import com.observability.repository.*;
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

/** Negative latency must not poison 999 legitimate observations. Never uses the shared DB. */
@SpringBootTest(classes=ObservabilityBackendApplication.class, webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"spring.jpa.hibernate.ddl-auto=none","spring.sql.init.mode=never","management.server.port=0",
        "observability.demo.seed-business-events=false","observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false","observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H","spring.task.scheduling.enabled=false"})
class ClockMixedBatchHttpAcceptanceTest {
    private static final String DB="jdbc:h2:mem:clock-mixed-"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    private static final String TOKEN=UUID.randomUUID().toString();
    @DynamicPropertySource static void config(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->DB); r.add("OBS_INGEST_TOKEN",()->TOKEN);
        r.add("OBS_BOOTSTRAP_ADMIN_USERNAME",()->"clock-bootstrap");
        r.add("OBS_BOOTSTRAP_ADMIN_PASSWORD",()->"A-"+UUID.randomUUID()+"!9");
        r.add("server.address",()->"127.0.0.1");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MetricRejectionLedger ledger;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired PasswordEncoder encoder;
    @MockBean RedisMetricsService redis; // external recent-list/cache only; SQL/query are real
    private HttpClient human;
    private final HttpClient machine=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Map<String,Object>> evidence=new ArrayList<>();
    private Instant at;
    private String baseline,mixed;

    @BeforeEach void prepare() throws Exception {
        try(var c=jdbc.getDataSource().getConnection()) {
            assertThat(c.getMetaData().getURL()).startsWith("jdbc:h2:mem:clock-mixed-");
        }
        // Put recent samples before the final evaluation point in a complete 5m range.
        at=Instant.ofEpochMilli(System.currentTimeMillis()/300_000*300_000-60_000);
        String suffix=UUID.randomUUID().toString().substring(0,8);
        baseline="clock-base-"+suffix; mixed="clock-mixed-"+suffix;
        for(String system:List.of(baseline,mixed)) jdbc.update(
                "INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,?,?,?,?,?)",
                system,system,"ACTIVE","legacy-default-v1",mapper.writeValueAsString(List.of(system+"-agent")),at,at);
        String name="clock-viewer-"+suffix,password="A-"+UUID.randomUUID()+"!9";
        AuthUser user=users.saveAndFlush(AuthUser.builder().username(name).displayName(name).enabled(true)
                .mustChangePassword(false).passwordHash(encoder.encode(password)).createdAt(at).updatedAt(at)
                .roles(Set.of(roles.findByCode("VIEWER").orElseThrow())).build());
        for(String system:List.of(baseline,mixed)) jdbc.update(
                "INSERT INTO obs_user_system_scope(user_id,system_key,granted_by,created_at) VALUES (?,?,?,?)",
                user.getId(),system,"clock-fixture",at);
        human=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        String csrf=send(human,"/api/v1/auth/csrf",null,false).at("/data/token").asText();
        var response=human.send(HttpRequest.newBuilder(uri("/api/v1/auth/login")).timeout(Duration.ofSeconds(20))
                .header("Content-Type","application/x-www-form-urlencoded").header("X-XSRF-TOKEN",csrf)
                .POST(HttpRequest.BodyPublishers.ofString("username="+name+"&password="+URLEncoder.encode(password,StandardCharsets.UTF_8))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
    }

    @ParameterizedTest @ValueSource(strings={"/v1/","/api/v1/"})
    void skew06MixedBatchMatchesNonemptyNormalBaseline(String prefix) throws Exception {
        for(String system:List.of(baseline,mixed)) {
            boolean bad=system.equals(mixed);
            JsonNode spans=send(machine,prefix+"traces",traces(system,bad),true);
            assertThat(spans.at("/data/parsed").asInt()).isEqualTo(bad?1000:999);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spans WHERE system_key=?",Long.class,system)).isEqualTo(bad?1000:999);
            JsonNode metrics=send(machine,prefix+"metrics",metrics(system,bad),true);
            assertThat(metrics.at("/data/parsed").asInt()).isEqualTo(bad?2000:1998);
        }
        ledger.flush();
        var raw=jdbc.queryForMap("SELECT start_time,end_time,duration_ms,clock_skew_reason FROM spans WHERE system_key=? AND operation_name='clock-negative'",mixed);
        assertThat(((Number)raw.get("duration_ms")).longValue()).isEqualTo(-1000);
        assertThat(raw.get("clock_skew_reason")).isEqualTo("CLOCK_SKEW_NEGATIVE_DURATION");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spans WHERE system_key=? AND clock_skew_reason IS NOT NULL",Long.class,mixed)).isEqualTo(1);
        for(var entry:Map.of("RUN-004",300.0,"RUN-005",1200.0).entrySet()) {
            String id=entry.getKey(); double value=entry.getValue();
            JsonNode base=query(id,baseline),actual=query(id,mixed);
            assertThat(base.at("/data/status").asText()).isEqualTo("FRESH");
            assertThat(actual.at("/data/status").asText()).isEqualTo("FRESH");
            assertThat(base.at("/data/points").size()).isPositive();
            assertThat(actual.at("/data/points").size()).isEqualTo(base.at("/data/points").size());
            for(int i=0;i<base.at("/data/points").size();i++) {
                ObjectNode bp=((ObjectNode)base.at("/data/points").get(i)).deepCopy();
                ObjectNode ap=((ObjectNode)actual.at("/data/points").get(i)).deepCopy();
                bp.remove(List.of("systemKey","system_key"));ap.remove(List.of("systemKey","system_key"));
                assertThat(ap).as(id+" baseline at point "+i).isEqualTo(bp);
            }
            JsonNode point=actual.at("/data/points").get(actual.at("/data/points").size()-1);
            assertThat(point.path("count").asDouble()).isEqualTo(999);
            assertThat(point.path("value").asDouble()).isEqualTo(value);
            assertThat(point.path("sum").asDouble()).isEqualTo(id.equals("RUN-004")?299700:1198800);
            assertThat(point.path("p50").asDouble()).isCloseTo(value*.5,within(.0001));
            assertThat(point.path("p95").asDouble()).isCloseTo(value*.95,within(.0001));
            assertThat(point.path("p99").asDouble()).isCloseTo(value*.99,within(.0001));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact WHERE system_key=? AND metric_id=?",Long.class,mixed,id)).isEqualTo(999);
        }
        assertThat(jdbc.queryForObject("SELECT SUM(count_value) FROM obs_metric_rejection WHERE system_key=? AND reason='CLOCK_SKEW_NEGATIVE_DURATION'",Long.class,mixed)).isEqualTo(3);
        evidence.add(Map.of("prefix",prefix,"rawNegativeSpan",raw,"normalSpanCount",999,"negativeSpanCount",1,
                "metricObservationsPerId",999,"spanAndMetricPlanesIndependent",true));
    }

    @AfterEach void save(TestInfo info) throws Exception {
        ledger.flush();
        Path dir=Path.of("../../tmp/test/jiuwen-clock-20261013",System.getProperty("task1.evidenceRun","run-"+System.currentTimeMillis()));
        Files.createDirectories(dir);
        var result=new LinkedHashMap<String,Object>();result.put("test",info.getDisplayName());result.put("requests",evidence);
        result.put("boundary","real HTTP/isolated H2/VIEWER query; not native SDK, Redis or customer Collector");
        result.put("facts",jdbc.queryForList("SELECT system_key,metric_id,COUNT(*) AS rows,SUM(sample_count) AS samples,SUM(sample_sum) AS total FROM metric_fact WHERE system_key IN (?,?) GROUP BY system_key,metric_id",baseline,mixed));
        result.put("rejections",jdbc.queryForList("SELECT source_metric_name,reason,count_value FROM obs_metric_rejection WHERE system_key=?",mixed));
        mapper.writerWithDefaultPrettyPrinter().writeValue(dir.resolve(mixed+".json").toFile(),result);
    }
    @Test void legitimateZeroTimerRemainsObservedAndDoesNotEnterClockLedger() throws Exception {
        ObjectNode body=metrics(baseline,false);
        for(JsonNode metric:body.at("/resourceMetrics/0/scopeMetrics/0/metrics")) {
            ArrayNode points=(ArrayNode)metric.at("/histogram/dataPoints");
            ObjectNode zero=((ObjectNode)points.get(0)).deepCopy();
            zero.put("sum",0);((ArrayNode)zero.get("explicitBounds")).set(0,mapper.getNodeFactory().numberNode(0));
            points.removeAll().add(zero);
        }
        assertThat(send(machine,"/v1/metrics",body,true).at("/data/parsed").asInt()).isEqualTo(2);
        for(String id:List.of("RUN-004","RUN-005")) {
            JsonNode result=query(id,baseline);
            assertThat(result.at("/data/status").asText()).isEqualTo("FRESH");
            assertThat(result.at("/data/points").size()).isEqualTo(1);
            JsonNode point=result.at("/data/points/0");
            assertThat(point.path("count").asDouble()).isEqualTo(1);
            for(String field:List.of("value","sum","p50","p95","p99"))
                assertThat(point.path(field).asDouble(Double.NaN)).as(field).isZero();
        }
        ledger.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact WHERE system_key=?",Long.class,baseline)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_metric_rejection WHERE system_key=?",Long.class,baseline)).isZero();
    }
    private JsonNode query(String id,String system) throws Exception {
        return send(human,"/api/v1/metrics/query?metricId="+id+"&systemKey="+system+"&step=5m&from="+at.minusSeconds(240)+"&to="+at.plusSeconds(60),null,false);
    }
    private ObjectNode traces(String system,boolean bad) {
        ObjectNode body=mapper.createObjectNode(),rs=body.putArray("resourceSpans").addObject();
        attr(rs.putObject("resource").putArray("attributes"),"service.name",system+"-agent");
        ArrayNode spans=rs.putArray("scopeSpans").addObject().putArray("spans");
        String seed=UUID.randomUUID().toString().replace("-","").substring(0,24);
        for(int i=0;i<(bad?1000:999);i++) {
            boolean negative=i==999;long start=at.toEpochMilli()+i*2L,end=start+(negative?-1000:1200);
            ObjectNode span=spans.addObject().put("traceId",seed+String.format("%08x",i)).put("spanId",String.format("%016x",i+1))
                    .put("name",negative?"clock-negative":"clock-normal").put("kind",2)
                    .put("startTimeUnixNano",nanos(start)).put("endTimeUnixNano",nanos(end));
            attr(span.putArray("attributes"),"gen_ai.span.type","agent");
        }
        return body;
    }
    private ObjectNode metrics(String system,boolean bad) {
        ObjectNode body=mapper.createObjectNode(),rs=body.putArray("resourceMetrics").addObject();
        attr(rs.putObject("resource").putArray("attributes"),"service.name",system+"-agent");
        ArrayNode metrics=rs.putArray("scopeMetrics").addObject().putArray("metrics");
        for(String name:List.of("gen_ai.client.operation.time_to_first_chunk","gen_ai.client.operation.duration")) {
            double normal=name.endsWith("duration")?1200:300;
            ArrayNode points=metrics.addObject().put("name",name).put("unit","ms").putObject("histogram")
                    .put("aggregationTemporality",1).putArray("dataPoints");
            for(int i=0;i<(bad?1000:999);i++) {
                ObjectNode point=points.addObject().put("startTimeUnixNano",nanos(at.minusSeconds(30).toEpochMilli()))
                        .put("timeUnixNano",nanos(at.toEpochMilli()+i)).put("count","1").put("sum",i==999?-1000:normal);
                point.putArray("bucketCounts").add("1").add("0");point.putArray("explicitBounds").add(normal);
            }
        }
        return body;
    }
    private static String nanos(long millis){return Long.toString(millis*1_000_000);}
    private void attr(ArrayNode a,String k,String v){a.addObject().put("key",k).putObject("value").put("stringValue",v);}
    private URI uri(String path){return URI.create("http://127.0.0.1:"+port+path);}
    private JsonNode send(HttpClient client,String path,JsonNode body,boolean ingest) throws Exception {
        var request=HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(180));
        if(ingest)request.header("Authorization","Bearer "+TOKEN);
        if(body==null)request.GET();else request.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        var response=client.send(request.build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path).isEqualTo(200);JsonNode json=mapper.readTree(response.body());
        if(!path.contains("auth/"))evidence.add(Map.of("path",path,"status",response.statusCode(),"body",json));
        return json;
    }
}
