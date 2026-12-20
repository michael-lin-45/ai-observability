package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.repository.AuthPermissionRepository;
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
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** Real authenticated HTTP + isolated SQL; Redis is outside this read-only diagnostic contract. */
@SpringBootTest(classes=ObservabilityBackendApplication.class,
        webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={"observability.demo.seed-systems=true",
        "spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never", "management.server.port=0",
        "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
        "observability.metrics.cache.enabled=false", "observability.metrics.query-source=sql",
        "observability.rejection.flush-interval=PT24H", "spring.task.scheduling.enabled=false"})
class UnknownDiagnosticsHttpTest {
    private static final String DB="jdbc:h2:mem:unknown-diagnostic-"+UUID.randomUUID()
            +";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url",()->DB);
        p.add("OBS_BOOTSTRAP_ADMIN_USERNAME",()->"unknown-bootstrap");
        p.add("OBS_BOOTSTRAP_ADMIN_PASSWORD",()->"A-"+UUID.randomUUID()+"!9");
        p.add("server.address",()->"127.0.0.1");
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MetricRejectionLedger ledger;
    @Autowired AuthUserRepository users;
    @Autowired AuthRoleRepository roles;
    @Autowired AuthPermissionRepository permissions;
    @Autowired PasswordEncoder encoder;
    @MockBean RedisMetricsService redis;
    HttpClient diagnostic, viewer;
    final String path="/api/v1/admin/unknown-observations";

    @BeforeEach void prepare() throws Exception {
        try(var connection=jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL()).contains("mem:unknown-diagnostic-");
        }
        ledger.flush();
        jdbc.update("DELETE FROM obs_metric_rejection");
        jdbc.update("DELETE FROM spans"); jdbc.update("DELETE FROM logs");
        String suffix=UUID.randomUUID().toString().substring(0,8);
        AuthRole role=roles.saveAndFlush(AuthRole.builder().code("DIAG_"+suffix).name("diagnostics only")
                .permissions(Set.of(permissions.findById("OBS_ADMIN_DIAGNOSTICS").orElseThrow())).build());
        diagnostic=login(role); viewer=login(roles.findByCode("VIEWER").orElseThrow());
        for(String system:List.of("UNKNOWN","mbank-demo")) {
            jdbc.update("INSERT INTO spans(trace_id,span_id,service_name,operation_name,start_time,system_key) VALUES (?,?,?,?,?,?)",
                    UUID.randomUUID().toString(),"span-test","safe-service","L0:test",Instant.now(),system);
            jdbc.update("INSERT INTO logs(message,\"level\",\"timestamp\",system_key) VALUES (?,?,?,?)",
                    "DO_NOT_EXPOSE_BODY","INFO",Instant.now(),system);
        }
        rejection("UNKNOWN","openjiuwen.trace.id","UNCLASSIFIED_KEY",25);
        rejection("UNKNOWN","vendor.metric","UNMAPPED",7);
        rejection("UNKNOWN","phone.13800138000","UNCLASSIFIED_KEY",3);
        rejection("mbank-demo","KNOWN_SYSTEM_PRIVATE","UNMAPPED",999);
    }

    @Test void onlyDiagnosticsAuthorityMayReadWithoutAnyBusinessSystemGrant() throws Exception {
        get(HttpClient.newHttpClient(),path,401); get(viewer,path,403);
        JsonNode body=get(diagnostic,path,200).path("data");
        assertThat(body.path("scope").asText()).isEqualTo("UNATTRIBUTED_ONLY");
        assertThat(body.path("snapshot").asText()).isEqualTo("PERSISTED_ONLY");
        assertThat(body.has("applied_systems")).isFalse();
        assertThat(body.at("/summary/span_count").asLong()).isEqualTo(1);
        assertThat(body.at("/summary/log_count").asLong()).isEqualTo(1);
        assertThat(body.at("/summary/rejection_rows").asLong()).isEqualTo(3);
        assertThat(body.at("/summary/rejection_attempts").asLong()).isEqualTo(35);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_system WHERE system_key='UNKNOWN'",Long.class)).isZero();
        get(viewer,"/api/v1/traces?systemKey=UNKNOWN",403);
    }

    @Test void topNamesIncludeAttributesAreBoundedMaskedAndNeverExposeRawOrKnownSystem() throws Exception {
        JsonNode body=get(diagnostic,path+"?limit=2&systemKey=mbank-demo",200).path("data");
        assertThat(body.path("top").size()).isEqualTo(2);
        assertThat(body.at("/top/0/source_name").asText()).isEqualTo("openjiuwen.trace.id");
        assertThat(body.at("/top/0/count").asInt()).isEqualTo(25);
        assertThat(body.at("/top/0/reason").asText()).isEqualTo("UNCLASSIFIED_KEY");
        assertThat(body.at("/top/0/first_seen_at").asText()).isNotBlank();
        String all=get(diagnostic,path,200).toString();
        assertThat(all).contains("phone.138****8000").doesNotContain("13800138000","KNOWN_SYSTEM_PRIVATE",
                "DO_NOT_EXPOSE_BODY","DO_NOT_EXPOSE_DETAIL","sample_hash","trace_id","span_id");
        for(String value:List.of("0","101","-1","abc")) get(diagnostic,path+"?limit="+value,400);
    }

    @Test void getDoesNotFlushPendingLedgerOrMutateSourceFacts() throws Exception {
        var before=facts();
        ledger.record(null,"not-yet-persisted","UNCLASSIFIED_KEY",null);
        for(int n=0;n<2;n++) {
            JsonNode body=get(diagnostic,path,200).path("data");
            assertThat(body.at("/summary/rejection_attempts").asLong()).isEqualTo(35);
            assertThat(body.toString()).doesNotContain("not-yet-persisted");
        }
        assertThat(ledger.pendingCount("UNKNOWN","not-yet-persisted","UNCLASSIFIED_KEY")).isEqualTo(1);
        assertThat(facts()).isEqualTo(before);
    }

    @Test void emptyPersistedDataIsAnExplicitEmptySnapshotNotAnUpstreamHealthClaim() throws Exception {
        jdbc.update("DELETE FROM spans WHERE system_key='UNKNOWN'");
        jdbc.update("DELETE FROM logs WHERE system_key='UNKNOWN'");
        jdbc.update("DELETE FROM obs_metric_rejection WHERE system_key='UNKNOWN'");
        JsonNode body=get(diagnostic,path,200).path("data");
        assertThat(body.path("top").size()).isZero();
        for(String key:List.of("span_count","log_count","rejection_rows","rejection_attempts"))
            assertThat(body.path("summary").path(key).asLong(-1)).isZero();
        assertThat(body.path("snapshot").asText()).isEqualTo("PERSISTED_ONLY");
    }

    private Map<String,Object> facts() {
        Map<String,Object> result=new LinkedHashMap<>();
        for(String table:List.of("spans","logs","obs_metric_rejection","obs_system","obs_user_system_scope"))
            result.put(table,jdbc.queryForList("SELECT * FROM "+table));
        return result;
    }
    private void rejection(String system,String name,String reason,int count) {
        jdbc.update("INSERT INTO obs_metric_rejection(system_key,source_metric_name,reason,count_value,first_seen_at,last_seen_at,detail) VALUES (?,?,?,?,?,?,?)",
                system,name,reason,count,Instant.now().minusSeconds(60),Instant.now(),"DO_NOT_EXPOSE_DETAIL");
    }
    private HttpClient login(AuthRole role) throws Exception {
        String username="unknown-user-"+UUID.randomUUID(),password="A-"+UUID.randomUUID()+"!9";
        users.saveAndFlush(AuthUser.builder().username(username).displayName("diagnostic test").enabled(true)
                .passwordHash(encoder.encode(password)).mustChangePassword(false).roles(Set.of(role))
                .createdAt(Instant.now()).updatedAt(Instant.now()).build());
        HttpClient client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        String csrf=get(client,"/api/v1/auth/csrf",200).at("/data/token").asText();
        var response=client.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .header("Content-Type","application/x-www-form-urlencoded").header("X-XSRF-TOKEN",csrf)
                .POST(HttpRequest.BodyPublishers.ofString("username="+username+"&password="+URLEncoder.encode(password,StandardCharsets.UTF_8))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200); return client;
    }
    private URI uri(String p) {return URI.create("http://127.0.0.1:"+port+p);}
    private JsonNode get(HttpClient client,String p,int status) throws Exception {
        var response=client.send(HttpRequest.newBuilder(uri(p)).timeout(Duration.ofSeconds(30)).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(p+": "+response.body()).isEqualTo(status);
        return response.body().isBlank()?mapper.createObjectNode():mapper.readTree(response.body());
    }
}
