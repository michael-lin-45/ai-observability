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

/** Writer authentication and mixed-resource admission through the real filter chain. */
@SpringBootTest(classes=ObservabilityBackendApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"observability.demo.seed-systems=true",
        "server.address=127.0.0.1","management.server.port=0","spring.jpa.hibernate.ddl-auto=none","spring.sql.init.mode=never",
        "observability.demo.seed-business-events=false","observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false","observability.metrics.query-source=sql","spring.task.scheduling.enabled=false",
        "observability.ingest.fixed-batch-admission=true","OBS_INGEST_SYSTEMS=orders_api"})
class BoundWriterIngestHttpTest {
    static final String SHARED = UUID.randomUUID().toString();
    static final String TOKEN=UUID.randomUUID().toString();
    static final String DB="jdbc:h2:mem:restricted-systems-"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->DB);r.add("OBS_INGEST_TOKEN",()->SHARED);
        r.add("OBS_INGEST_WRITERS",()-> {
            try {
                byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(TOKEN.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return java.util.HexFormat.of().formatHex(hash)+":orders_api:order_worker";
            } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        });
        r.add("OBS_BOOTSTRAP_ADMIN_USERNAME",()->"restricted-systems-test");r.add("OBS_BOOTSTRAP_ADMIN_PASSWORD",()->"A-"+TOKEN+"!9");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @MockBean RedisMetricsService redis;
    final HttpClient http=HttpClient.newHttpClient();

    @Test void rejectImpersonationAndKeepAuthorizedSibling() throws Exception {
        jdbc.update("insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values (?,?,?,?,?,?,?)",
                "orders_api","Orders","ACTIVE","legacy-default-v1","[\"order_worker\",\"shadow\"]",Instant.now(),Instant.now());
        for (String writer : List.of("order_worker", "shadow")) {
            jdbc.update("insert into obs_system_producer(producer,system_key,created_at) values (?,?,?)", writer,"orders_api",Instant.now());
        }
        var primary = resource("order_worker");
        var shadow = resource("shadow");
        post(SHARED, List.of(primary), 401);
        post(TOKEN, List.of(shadow), 403);
        post(TOKEN, List.of(shadow, shadow), 403);
        var data = post(TOKEN, List.of(shadow, primary, resource("unregistered")), 200);
        assertThat(data.path("parsed").asInt()).isEqualTo(3);
        assertThat(data.path("accepted").asInt()).isEqualTo(1);
        assertThat(data.path("quarantined").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from metric_fact", Integer.class)).isEqualTo(1);
    }

    private JsonNode resource(String writer) {
        long end = System.currentTimeMillis() * 1_000_000L;
        var point = Map.of("asInt", "1", "startTimeUnixNano", Long.toString(end - 1_000_000_000L),
                "timeUnixNano", Long.toString(end));
        var metric = Map.of("name", "ai.agent.http.request.count", "unit", "1",
                "sum", Map.of("aggregationTemporality", 1, "isMonotonic", true, "dataPoints", List.of(point)));
        return mapper.valueToTree(Map.of("resource", Map.of("attributes", List.of(
                attr("service.name", writer), attr("producer.id", writer))),
                "scopeMetrics", List.of(Map.of("scope", Map.of("name","m1"), "metrics",List.of(metric)))));
    }

    private Map<String,Object> attr(String key, String value) {
        return Map.of("key",key,"value",Map.of("stringValue",value));
    }

    private JsonNode post(String token, List<JsonNode> resources, int expected) throws Exception {
        var body = mapper.writeValueAsString(Map.of("resourceMetrics", resources));
        var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/metrics"))
                .header("Authorization", "Bearer " + token).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(expected);
        return mapper.readTree(response.body()).path("data");
    }
}
