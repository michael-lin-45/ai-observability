package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ObservabilityBackendApplication;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.*;

/** Real machine HTTP, fresh private H2, no bank requests and no external Redis writes. */
@SpringBootTest(classes=ObservabilityBackendApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"observability.demo.seed-systems=true",
        "server.address=127.0.0.1","management.server.port=0","spring.jpa.hibernate.ddl-auto=none","spring.sql.init.mode=never",
        "observability.demo.seed-business-events=false","observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false","observability.metrics.query-source=sql","spring.task.scheduling.enabled=false"})
class AllSystemsIngestHttpTest {
    static final String TOKEN=UUID.randomUUID().toString();
    static final String DB="jdbc:h2:mem:all-systems-"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->DB);r.add("OBS_INGEST_TOKEN",()->TOKEN);
        r.add("OBS_BOOTSTRAP_ADMIN_USERNAME",()->"all-systems-test");r.add("OBS_BOOTSTRAP_ADMIN_PASSWORD",()->"A-"+TOKEN+"!9");
        // Intentionally no OBS_INGEST_SYSTEMS: application default must be ALL.
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @MockBean RedisMetricsService redis;
    final HttpClient http=HttpClient.newHttpClient();

    @Test void springJiuwenAndNewSystemMixedBatchesKeepAllThreeAttributions() throws Exception {
        String third="orders_api-"+shortId(), producer="inventory.api_worker-"+shortId();
        var owners=List.of(List.of("mbank-demo","mobile-ai-bank-agent","mobile-ai-demo"),
                List.of("mobile-bank-jiuwen-java","mobile-bank-jiuwen-java-workflow","mobile-bank-jiuwen-java-workflow"),
                List.of(third,producer,"third-framework-service"));
        for(String signal:List.of("traces","logs","metrics")) {
            var batch=mapper.createObjectNode();var array=batch.putArray(root(signal));
            for(var owner:owners) {
                var item=payload(signal,owner.get(0),owner.get(1),owner.get(2),uuidHex()).path(root(signal)).get(0);
                if(owner.get(0).equals(third)) {
                    var attrs=(com.fasterxml.jackson.databind.node.ArrayNode)item.at("/resource/attributes");
                    attr(attrs,"producer_flavor","langchain");attr(attrs,"service_language","python");attr(attrs,"source_schema","vendor-otlp-future-2");
                }
                array.add(item);
            }
            post("/v1/"+signal,batch,200);
        }
        assertThat(jdbc.queryForObject("select count(*) from obs_system where system_key=?",Integer.class,third)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select system_key from obs_system_producer where producer=?",String.class,producer)).isEqualTo(third);
        for(String table:List.of("spans","logs","metric_fact")) for(var owner:owners) {
            assertThat(jdbc.queryForObject("select count(*) from "+table+" where system_key=?",Integer.class,owner.get(0))).as(table+" system="+owner.get(0)).isPositive();
        }
    }

    @Test void firstDiscoveryAndReplayAreConcurrentInsertOnly() {
        String system="race-"+shortId(),producer="race."+shortId();
        var requests=new ArrayList<ObjectNode>();
        for(int i=0;i<8;i++)requests.add(payload("traces",system,producer,"race-service",uuidHex()));
        var futures=requests.stream().map(body->CompletableFuture.runAsync(()->{
            try {post("/v1/traces",body,200);}catch(Exception e){throw new RuntimeException(e);}
        })).toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        assertThat(jdbc.queryForObject("select count(*) from obs_system where system_key=?",Integer.class,system)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from obs_system_producer where producer=?",Integer.class,producer)).isEqualTo(1);
        try {post("/v1/traces",requests.get(0),200);}catch(Exception e){throw new RuntimeException(e);}
        assertThat(jdbc.queryForObject("select count(*) from spans where system_key=?",Integer.class,system)).isEqualTo(8);
    }

    @Test void aNewProducerCanJoinAnExistingSystemWithoutChangingItsDirectoryFields() throws Exception {
        String before=jdbc.queryForObject("select resource_service_names from obs_system where system_key='mbank-demo'",String.class);
        String producer="new.producer-"+shortId();
        post("/api/v1/logs",payload("logs","mbank-demo",producer,"additional-service",uuidHex()),200);
        assertThat(jdbc.queryForObject("select system_key from obs_system_producer where producer=?",String.class,producer)).isEqualTo("mbank-demo");
        assertThat(jdbc.queryForObject("select resource_service_names from obs_system where system_key='mbank-demo'",String.class)).isEqualTo(before);
    }

    @Test void conflictingProducerNeverOverwritesAdminDirectoryOrBecomesBankTelemetry() throws Exception {
        String claimed="conflict-"+shortId(), trace=uuidHex();
        post("/v1/traces",payload("traces",claimed,"mobile-ai-bank-agent","foreign-service",trace),403);
        assertThat(jdbc.queryForObject("select system_key from obs_system_producer where producer='mobile-ai-bank-agent'",String.class)).isEqualTo("mbank-demo");
        assertThat(jdbc.queryForObject("select count(*) from obs_system where system_key=?",Integer.class,claimed)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from spans where trace_id=?",Integer.class,trace)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from observation_identity_quarantine where signal='traces'",Integer.class)).isPositive();
    }

    @Test void missingIdentityIsRejectedAndRecordAttributesCannotOverrideTheResource() throws Exception {
        String trace=uuidHex();
        var missing=payload("traces",null,"unregistered-producer","mobile-ai-demo",trace);
        post("/v1/traces",missing,403);
        assertThat(jdbc.queryForObject("select count(*) from spans where trace_id=?",Integer.class,trace)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from observation_identity_quarantine where signal='traces'",Integer.class)).isPositive();
        String system="log-"+shortId(),p="log."+shortId(),logTrace=uuidHex();
        var log=payload("logs",system,p,"generic-log",logTrace);
        attr((com.fasterxml.jackson.databind.node.ArrayNode)log.at("/resourceLogs/0/scopeLogs/0/logRecords/0/attributes"),"system_key","mbank-demo");
        post("/v1/logs",log,200);
        assertThat(jdbc.queryForObject("select system_key from logs where trace_id=?",String.class,logTrace)).isEqualTo(system);
    }

    @Test void aDiscoveredThirdSystemCanUseExistingSessionAndGraphEntrances() throws Exception {
        String system="graph.demo_"+shortId(),producer="graph."+shortId(),trace=uuidHex(),session="s-"+shortId();
        post("/v1/traces",payload("traces",system,producer,"third-graph-service",trace),200);
        var event=mapper.createObjectNode().put("schema_version","1.0").put("event_id","event-"+shortId()).put("event_type","SESSION_STARTED")
                .put("occurred_at",Instant.now().toString()).put("producer",producer).put("session_id",session).put("sequence",1)
                .put("trace_id",trace).put("status","STARTED");
        event.putObject("safe_projection").put("channel","test-source");
        post("/api/v1/sessions/events",event,202);
        assertThat(jdbc.queryForObject("select system_key from session_event_inbox where producer=? and session_id=?",String.class,producer,session)).isEqualTo(system);
        String graph="graph-"+shortId();
        var definition=Map.of("graphId",graph,"system",system,"version","v1","nodes",List.of(Map.of("id","start","label","Probe")),"edges",List.of());
        var ack=post("/api/v1/graph-topologies",mapper.valueToTree(Map.of("systemKey",system,"graphId",graph,"source","static_api","definition",definition)),200);
        String hash=ack.path("contentHash").asText();assertThat(hash).hasSize(64);
        post("/api/v1/graph-runs",mapper.valueToTree(Map.of("systemKey",system,"graphId",graph,"runId","run-"+shortId(),"contentHash",hash,
                "executions",List.of(Map.of("executionId","exec-"+shortId(),"nodeId","start","index",0)))),200);
    }

    @Test void authenticationIsStillRequiredForNewSources() throws Exception {
        var request=HttpRequest.newBuilder(uri("/v1/traces")).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload("traces","denied-"+shortId(),"denied-producer","denied-service",uuidHex()).toString())).build();
        assertThat(http.send(request,HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
    }

    @Test void unknownFrameworkVersionKeepsBasicOtlpWithoutClaimingAConverter() throws Exception {
        String trace=uuidHex();
        var body=payload("traces","mobile-bank-jiuwen-java","mobile-bank-jiuwen-java-workflow","mobile-bank-jiuwen-java-workflow",trace);
        var resource=(com.fasterxml.jackson.databind.node.ArrayNode)body.at("/resourceSpans/0/resource/attributes");
        attr(resource,"producer_flavor","oj-java-future");attr(resource,"service_language","java");attr(resource,"source_schema","otlp-json-future");
        post("/v1/traces",body,200);
        assertThat(jdbc.queryForObject("select attributes from spans where trace_id=?",String.class,trace)).contains("UNRECOGNIZED_FRAMEWORK_CONVERSION");
        assertThat(body.at("/resourceSpans/0/resource/attributes").toString()).contains("oj-java-future");
    }

    @Test void unknownFrameworkCannotTurnANegativeTokenSampleIntoANormalFact() throws Exception {
        String system="bad_metric_"+shortId(),producer="bad.metric."+shortId();
        var body=payload("metrics",system,producer,"generic-negative-test",uuidHex());
        var attrs=(com.fasterxml.jackson.databind.node.ArrayNode)body.at("/resourceMetrics/0/resource/attributes");
        attr(attrs,"producer_flavor","future-framework");attr(attrs,"source_schema","future-otlp");
        ((ObjectNode)body.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0")).put("asInt","-7");
        post("/v1/metrics",body,200);
        assertThat(jdbc.queryForObject("select count(*) from metric_fact where system_key=?",Integer.class,system)).isZero();
    }

    JsonNode post(String path,JsonNode body,int status) throws Exception {
        var response=http.send(HttpRequest.newBuilder(uri(path)).header("Authorization","Bearer "+TOKEN).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path+": "+response.body()).isEqualTo(status);
        return mapper.readTree(response.body());
    }
    URI uri(String path){return URI.create("http://127.0.0.1:"+port+path);}
    static String shortId(){return UUID.randomUUID().toString().substring(0,8);}
    static String uuidHex(){return UUID.randomUUID().toString().replace("-","");}
    static String root(String signal){return switch(signal){case "traces"->"resourceSpans";case "logs"->"resourceLogs";default->"resourceMetrics";};}
    void attr(com.fasterxml.jackson.databind.node.ArrayNode array,String key,String value){if(value!=null)array.addObject().put("key",key).putObject("value").put("stringValue",value);}
    ObjectNode payload(String signal,String system,String producer,String service,String trace) {
        var body=mapper.createObjectNode();var resource=body.putArray(root(signal)).addObject();var attrs=resource.putObject("resource").putArray("attributes");
        attr(attrs,"system_key",system);attr(attrs,"producer.id",producer);attr(attrs,"service.name",service);
        String at=Long.toString(Instant.now().toEpochMilli()*1_000_000),before=Long.toString((Instant.now().toEpochMilli()-60000)*1_000_000);
        if("traces".equals(signal))resource.putArray("scopeSpans").addObject().putArray("spans").addObject().put("traceId",trace).put("spanId",trace.substring(0,16))
                .put("name","TEST_GENERIC_SOURCE").put("kind",1).put("startTimeUnixNano",before).put("endTimeUnixNano",at).putArray("attributes");
        else if("logs".equals(signal)) {
            var log=resource.putArray("scopeLogs").addObject().putArray("logRecords").addObject().put("traceId",trace).put("spanId",trace.substring(0,16)).put("severityText","INFO").put("timeUnixNano",at);
            log.putObject("body").put("stringValue","TEST_GENERIC_SOURCE");log.putArray("attributes");
        } else {
            var scope=resource.putArray("scopeMetrics").addObject();
            if("mobile-bank-jiuwen-java".equals(system)) scope.putObject("scope").put("name","openjiuwen.gen_ai.model.v1");
            var metric=scope.putArray("metrics").addObject().put("name","gen_ai.client.token.usage").put("unit","{token}");
            var point=metric.putObject("sum").put("aggregationTemporality",2).put("isMonotonic",true).putArray("dataPoints").addObject().put("asInt","7").put("startTimeUnixNano",before).put("timeUnixNano",at);
            attr(point.putArray("attributes"),"gen_ai.token.type","input");
        }
        return body;
    }
}
