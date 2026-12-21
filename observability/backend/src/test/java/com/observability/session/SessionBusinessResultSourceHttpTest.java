package com.observability.session;

import com.fasterxml.jackson.databind.*;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.*;
import com.observability.repository.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.assertj.core.api.Assertions.*;

/** Historical Root source -> real HTTP intake -> file DB -> authenticated API after restart.
 * The active Workflow reactor no longer contains the legacy producer. Supply its isolated build explicitly. */
@EnabledIfSystemProperty(named="bank.business-result.vertical.enabled",matches="true")
class SessionBusinessResultSourceHttpTest {
    @TempDir Path scratch;
    private final String token=UUID.randomUUID().toString();
    private final String password="Owned-"+UUID.randomUUID()+"!9a";
    private final String system="mobile-bank-jiuwen-java";
    private final String producer="bank-vertical-root";
    private final ObjectMapper json=new ObjectMapper();
    private Path evidence;

    @Test void actualSourceOutboxFactsAndAuthorizedApiReconcileAcrossRestart() throws Exception {
        Path project = requiredDirectory("bank.business-result.adapter.project");
        Path repository = requiredDirectory("bank.business-result.repository");
        Path maven = requiredDirectory("vertical.maven.home");
        if (!Files.isRegularFile(project.resolve("pom.xml")) || !Files.isRegularFile(project.resolve(
                "src/test/java/com/openjiuwen/service/app/orchestrator/BankBusinessResultHttpVerticalTest.java"))) {
            throw new IllegalArgumentException("Expected a complete legacy Root test project, not the Workflow reactor or source archive");
        }
        evidence=Path.of(System.getProperty("bank.business-result.evidence",scratch.resolve("evidence").toString()));
        Files.createDirectories(evidence);
        String url="jdbc:h2:file:"+scratch.resolve("source-http").toString().replace('\\','/')+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        List<JsonNode> expected;
        try(var app=start(url)) {
            var jdbc=app.getBean(JdbcTemplate.class);
            jdbc.update("MERGE INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) KEY(system_key) VALUES (?,?,'ACTIVE','openjiuwen','[]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",system,"Owned Jiuwen bank");
            jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)",producer,system);
            createViewer(app,"vertical-viewer",true); createViewer(app,"vertical-denied",false);
            runSource(app, project, repository, maven);
            expected=new ArrayList<>(); json.readTree(Files.readString(evidence.resolve("source-events.json"))).forEach(expected::add);
            assertThat(expected).hasSize(9);
            assertThat(expected).extracting(event -> event.path("safe_projection").path("input_summary").asText())
                .containsExactlyInAnyOrder("source-success-query", "source-success-stream", "source-failure-query",
                    "source-failure-stream", "source-no-extension", "source-bad-mac", "source-transport-down",
                    "source-transport-down-stream", "source-think-local-stream");
            var thinking = expected.stream().filter(event -> event.path("safe_projection").path("input_summary")
                .asText().equals("source-think-local-stream")).findFirst().orElseThrow();
            assertThat(thinking.path("status").asText()).isEqualTo("COMPLETED");
            var thinkingProjection = thinking.path("safe_projection");
            assertThat(thinkingProjection.path("business_result_state").asText()).isEqualTo("WAITING_SOURCE");
            assertThat(thinkingProjection.path("business_result_reason").asText()).isEqualTo("NO_EXTENSION");
            assertThat(thinkingProjection.path("presentation").path("segments")).extracting(node -> node.path("kind").asText())
                .containsExactly("THINK", "BODY");
            assertThat(thinking.toString()).doesNotContain("internal reasoning");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events WHERE producer=?",Long.class,producer)).isEqualTo(9L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions WHERE system_key='UNKNOWN'",Long.class)).isZero();
            assertApi(app,expected);
        }
        try(var app=start(url)) {
            assertApi(app,expected);
            var jdbc=app.getBean(JdbcTemplate.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events WHERE producer=?",Long.class,producer)).isEqualTo(9L);
            var client=HttpClient.newHttpClient();
            for(var event:expected) {
                var response=client.send(HttpRequest.newBuilder(uri(app,"/api/v1/sessions/events"))
                    .header("Content-Type","application/json").header("Authorization","Bearer "+token)
                    .POST(HttpRequest.BodyPublishers.ofString(event.toString())).build(),HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(200);
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events WHERE producer=?",Long.class,producer)).isEqualTo(9L);
        }
        Files.writeString(evidence.resolve("http-api-reconcile.json"),json.writeValueAsString(Map.of(
            "nativeLlm",false,"sourceEvents",9,"factsAfterRestart",9,"authorizedApi",true,"deniedApi",true,"unknownIncrement",0)));
    }
    private ServletWebServerApplicationContext start(String url) {
        return (ServletWebServerApplicationContext)new SpringApplicationBuilder(ObservabilityBackendApplication.class)
            .initializers(app->app.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                "owned-source-http",Map.of("OBS_INGEST_TOKEN",token,"OBS_BOOTSTRAP_ADMIN_USERNAME","vertical-bootstrap",
                    "OBS_BOOTSTRAP_ADMIN_PASSWORD","Owned-"+UUID.randomUUID()+"!8a"))))
            .run("--server.port=0","--server.address=127.0.0.1","--management.server.port=0","--spring.datasource.url="+url,
                "--spring.jpa.hibernate.ddl-auto=none","--spring.sql.init.mode=never","--observability.alerts.scheduler-enabled=false",
                "--observability.metrics.cache.enabled=false","--observability.demo.seed-business-events=false");
    }
    private void createViewer(ServletWebServerApplicationContext app,String username,boolean grant) {
        var roles=app.getBean(AuthRoleRepository.class); var users=app.getBean(AuthUserRepository.class);
        var user=users.saveAndFlush(AuthUser.builder().username(username).displayName("owned viewer")
            .passwordHash(app.getBean(PasswordEncoder.class).encode(password)).enabled(true).mustChangePassword(false)
            .authVersion(0).failedAttempts(0).createdAt(Instant.now()).updatedAt(Instant.now())
            .roles(Set.of(roles.findByCode("VIEWER").orElseThrow())).build());
        if(grant) app.getBean(UserSystemScopeRepository.class).saveAndFlush(ObsUserSystemScope.builder()
            .userId(user.getId()).systemKey(system).createdAt(Instant.now()).grantedBy("owned test").build());
    }
    private static Path requiredDirectory(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank() || !Files.isDirectory(Path.of(value))) {
            throw new IllegalArgumentException("Legacy Root integration requires an explicit directory for -D" + property);
        }
        return Path.of(value).toAbsolutePath().normalize();
    }
    private void runSource(ServletWebServerApplicationContext app, Path project, Path repository, Path maven) throws Exception {
        Path launcher;
        try(var jars=Files.list(maven.resolve("boot"))) { launcher=jars.filter(path->path.getFileName().toString().endsWith(".jar")).findFirst().orElseThrow(); }
        var command=new ArrayList<String>(List.of(Path.of(System.getProperty("java.home"),"bin","java.exe").toString(),
            "-Dmaven.home="+maven,"-Dclassworlds.conf="+maven.resolve("bin/m2.conf"),"-Dmaven.multiModuleProjectDirectory="+project,
            "-classpath",launcher.toString(),"org.codehaus.plexus.classworlds.launcher.Launcher","-o","-Dmaven.repo.local="+repository,
            "-Dbank.business-result.vertical.enabled=true","-Dbank.business-result.evidence="+evidence.toAbsolutePath(),
            "-Dbank.business-result.target="+uri(app,"/api/v1/sessions/events"),"-Dtest=BankBusinessResultHttpVerticalTest","test"));
        var builder=new ProcessBuilder(command).directory(project.toFile()).redirectErrorStream(true)
            .redirectOutput(evidence.resolve("source-jvm.log").toFile());
        builder.environment().remove("SERVER__PORT"); builder.environment().put("BANK_VERTICAL_INGEST_TOKEN",token);
        var process=builder.start();
        if(!process.waitFor(300,TimeUnit.SECONDS)) { process.destroyForcibly(); throw new AssertionError("Owned source JVM timed out; inspect source-jvm.log"); }
        assertThat(process.exitValue()).as("owned source JVM; inspect source-jvm.log").isZero();
    }
    private HttpClient login(ServletWebServerApplicationContext app,String username) throws Exception {
        var client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        var csrf=client.send(HttpRequest.newBuilder(uri(app,"/api/v1/auth/csrf")).GET().build(),HttpResponse.BodyHandlers.ofString());
        String csrfToken=json.readTree(csrf.body()).path("data").path("token").asText();
        var response=client.send(HttpRequest.newBuilder(uri(app,"/api/v1/auth/login"))
            .header("Content-Type","application/x-www-form-urlencoded").header("X-XSRF-TOKEN",csrfToken)
            .POST(HttpRequest.BodyPublishers.ofString("username="+username+"&password="+URLEncoder.encode(password,StandardCharsets.UTF_8))).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200); return client;
    }
    private void assertApi(ServletWebServerApplicationContext app,List<JsonNode> events) throws Exception {
        var authorized=login(app,"vertical-viewer"); var denied=login(app,"vertical-denied");
        for(var event:events) {
            String path="/api/v1/sessions/"+event.path("session_id").asText()+"?systemKey="+system+"&producer="+producer;
            var response=authorized.send(HttpRequest.newBuilder(uri(app,path)).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            var detail=json.readTree(response.body()).path("data"); var turn=detail.path("turns").get(0);
            assertThat(turn).isNotNull();
            var safe=event.path("safe_projection");
            assertThat(turn.path("businessResultState").asText()).isEqualTo(safe.path("business_result_state").asText());
            if(safe.has("business_result")) {
                assertThat(turn.path("businessResult").path("scope").asText()).isEqualTo("DEMO");
                assertThat(turn.path("businessResult").path("operations").get(0).path("codeSource").asText())
                    .isEqualTo(safe.path("business_result").path("operations").get(0).path("code_source").asText());
            } else assertThat(turn.path("businessResultReason").asText()).isEqualTo(safe.path("business_result_reason").asText());
            var foreign=denied.send(HttpRequest.newBuilder(uri(app,path)).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertThat(foreign.statusCode()).isEqualTo(404); assertThat(foreign.body()).doesNotContain("12800.5","BANK_UNAVAILABLE");
        }
    }
    private static URI uri(ServletWebServerApplicationContext app,String path) {
        return URI.create("http://127.0.0.1:"+app.getWebServer().getPort()+path);
    }
}
