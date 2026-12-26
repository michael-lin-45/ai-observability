package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

/** Explicit opt-in restriction remains effective for ordinary OTLP, including the aliases. */
@SpringBootTest(classes=ObservabilityBackendApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"observability.demo.seed-systems=true",
        "server.address=127.0.0.1","management.server.port=0","spring.jpa.hibernate.ddl-auto=none","spring.sql.init.mode=never",
        "observability.demo.seed-business-events=false","observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false","observability.metrics.query-source=sql","spring.task.scheduling.enabled=false",
        "OBS_INGEST_SYSTEMS=mbank-demo,orders_api"})
class RestrictedSystemsIngestHttpTest {
    static final String TOKEN=UUID.randomUUID().toString();
    static final String DB="jdbc:h2:mem:restricted-systems-"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->DB);r.add("OBS_INGEST_TOKEN",()->TOKEN);
        r.add("OBS_BOOTSTRAP_ADMIN_USERNAME",()->"restricted-systems-test");r.add("OBS_BOOTSTRAP_ADMIN_PASSWORD",()->"A-"+TOKEN+"!9");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @MockBean RedisMetricsService redis;
    final HttpClient http=HttpClient.newHttpClient();

    @Test void restrictedListAcceptsBankAndRegisteredUnderscoreSystem() throws Exception {
        jdbc.update("insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values (?,?,?,?,?,?,?)",
                "orders_api","Orders","ACTIVE","legacy-default-v1","[\"order_worker\"]",Instant.now(),Instant.now());
        jdbc.update("insert into obs_system_producer(producer,system_key,created_at) values (?,?,?)","order_worker","orders_api",Instant.now());
        post("/v1/traces",trace("mbank-demo","mobile-ai-bank-agent","mobile-ai-demo"),200);
        post("/api/v1/traces",trace("orders_api","order_worker","order_worker"),200);
        post("/v1/traces",trace("orders_api","order_worker","mobile-ai-demo"),403);
        var forged = trace("orders_api","order_worker","order_worker");
        ((com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/resourceSpans/0/scopeSpans/0/spans/0"))
                .putArray("attributes").add(mapper.valueToTree(attr("producer.id","mobile-ai-bank-agent")));
        post("/v1/traces",forged,403);
        assertThat(jdbc.queryForObject("select count(*) from spans where system_key='orders_api'",Integer.class)).isEqualTo(1);
    }

    @Test void disallowedNewSourceCannotRegisterOrPersist() throws Exception {
        String system="denied_"+UUID.randomUUID().toString().substring(0,8);
        post("/v1/traces",trace(system,"denied.producer","denied-service"),403);
        assertThat(jdbc.queryForObject("select count(*) from obs_system where system_key=?",Integer.class,system)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from spans where system_key=?",Integer.class,system)).isZero();
    }

    JsonNode trace(String system,String producer,String service) {
        String trace=UUID.randomUUID().toString().replace("-","");
        String now=Long.toString(System.currentTimeMillis()*1_000_000L);
        return mapper.valueToTree(Map.of("resourceSpans",List.of(Map.of("resource",Map.of("attributes",List.of(
                attr("system_key",system),attr("producer.id",producer),attr("service.name",service))),"scopeSpans",List.of(Map.of("spans",List.of(Map.of(
                "traceId",trace,"spanId",trace.substring(0,16),"name","TEST_RESTRICTED_SOURCE","kind",1,"startTimeUnixNano",now,"endTimeUnixNano",now))))))));
    }
    Map<String,Object> attr(String key,String value){return Map.of("key",key,"value",Map.of("stringValue",value));}
    void post(String path,JsonNode body,int expected) throws Exception {
        var r=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).header("Authorization","Bearer "+TOKEN).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(path+": "+r.body()).isEqualTo(expected);
    }
}
