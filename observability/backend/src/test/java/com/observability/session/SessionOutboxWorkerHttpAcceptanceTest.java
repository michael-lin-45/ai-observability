package com.observability.session;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.ingest.IngestMutationCoordinator;
import com.observability.ingest.JpaSystemDirectory;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.Clob;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import static org.assertj.core.api.Assertions.assertThat;

/** A02-W3-1/W3-2A/B1 scheduler gates and B2 public single-step algorithm gate, on owned files only.
 * No shared databases, historical outbox or native-model acceptance.
 * Absent external manifest is a skipped external gate; a supplied invalid manifest is a failure.
 */
class SessionOutboxWorkerHttpAcceptanceTest {
    private static final String MANIFEST_PROPERTY = "r37.outbox.carrier.classpathManifest";
    private static final String MANIFEST_SHA_PROPERTY = "r37.outbox.carrier.classpathManifestSha256";
    private static final String CARRIER = "SessionOutboxWorkerCarrier";
    private final ObjectMapper json = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private final List<Map<String,Object>> processes = new CopyOnWriteArrayList<>();
    private final List<Map<String,Object>> legs = new ArrayList<>();
    private Path run, repository, carrierSource, testSource, compiled;
    private String token, system, producer, classpath, manifestSha;
    private Path manifest;
    private Map<String,String> artifactHashes, sourceHashes;
    private Map<String,Object> baseline;
    private volatile Process lastStartedProcess;
    private JsonNode lastHaltReady;
    private Map<String,Object> lastHaltLifecycle;

    /** External driver owns Java maintenance/workers; this JUnit owns only its real backend. */
    @Test void historicalCopiedEventsUseActualWorkerAndControlledBackend() throws Exception {
        String external = System.getProperty("r37.outbox.a14.caseManifest");
        Assumptions.assumeTrue(external != null && !external.isBlank(), "NOT_RUN external historical14 gate");
        Path caseFile = safeFile(Path.of(external));
        assertThat(sha(caseFile)).isEqualTo(System.getProperty("r37.outbox.a14.caseManifestSha256"));
        JsonNode definition = json.readTree(Files.readAllBytes(caseFile));
        assertThat(fieldNames(definition)).containsExactlyInAnyOrder("version","nonce","controlDirectory","entries");
        assertThat(definition.path("version").asText()).isEqualTo("historical-outbox-case/v1");
        assertThat(definition.path("entries").size()).isEqualTo(14);
        String nonce = definition.path("nonce").asText();
        assertThat(nonce).matches("[a-f0-9]{32}");
        Path control = Path.of(definition.path("controlDirectory").asText()).toAbsolutePath().normalize();
        assertThat(control.getParent().toRealPath()).isEqualTo(caseFile.getParent().toRealPath());
        assertThat(Files.exists(control)).isFalse();
        Files.createDirectory(control);
        run = control;
        token = "owned-a14-" + UUID.randomUUID();
        system = "owned-a14-" + UUID.randomUUID().toString().substring(0,8);
        var producers = new HashSet<String>();
        var ids = new HashSet<String>();
        for (JsonNode entry : definition.path("entries")) {
            producers.add(entry.path("producer").asText()); ids.add(entry.path("eventId").asText());
        }
        assertThat(producers).hasSize(1); assertThat(ids).hasSize(14);
        producer = producers.iterator().next();
        Path access = control.resolve("access.properties");
        String url = "jdbc:h2:file:" + slash(control.resolve("platform")) + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        int port = -1; boolean completed = false;
        try {
            try (var app = start(url)) {
                port = app.getWebServer().getPort();
                var jdbc = app.getBean(JdbcTemplate.class);
                assertIsolation(app,jdbc,url);
                for (String table : List.of("session_event_inbox","session_fact_events","sessions","session_turns","session_event_quarantine"))
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table,Long.class)).isZero();
                jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,'ACTIVE','legacy-default-v1','[]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",system,"Owned A14");
                jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)",producer,system);
                forceControl(access,token.getBytes(StandardCharsets.US_ASCII));
                forceControl(control.resolve("ready.json"),json.writeValueAsBytes(Map.of("version","historical-outbox-server/v1",
                        "nonce",nonce,"backendPid",ProcessHandle.current().pid(),"producer",producer,"system",system,"entries",definition.path("entries"),
                        "endpoint","http://127.0.0.1:"+port+"/api/v1/sessions/events")));
                forceControl(control.resolve("ready.signal"),new byte[0]);
                long deadline = System.nanoTime()+java.time.Duration.ofMinutes(12).toNanos();
                for (int sequence=1;;sequence++) {
                    Path signal=control.resolve("request-"+sequence+".signal");
                    while (!Files.exists(signal)) {
                        assertThat(System.nanoTime()<deadline).as("bounded external driver deadline").isTrue();
                        Thread.sleep(50);
                    }
                    assertThat(Files.size(signal)).isZero();
                    JsonNode command=json.readTree(Files.readAllBytes(control.resolve("request-"+sequence+".json")));
                    assertThat(fieldNames(command)).containsExactlyInAnyOrder("version","nonce","sequence","command");
                    assertThat(command.path("version").asText()).isEqualTo("historical-outbox-control/v1");
                    assertThat(command.path("nonce").asText()).isEqualTo(nonce);
                    assertThat(command.path("sequence").isIntegralNumber()).isTrue();
                    assertThat(command.path("sequence").intValue()).isEqualTo(sequence);
                    String action=command.path("command").asText();
                    assertThat(action).isIn("SNAPSHOT","FINISH");
                    var response = new LinkedHashMap<String,Object>();
                    response.put("nonce",nonce); response.put("sequence",sequence); response.put("system",system);
                    response.put("wholePlatform",wholePlatform(jdbc));
                    response.put("facts",safeHistoricalRows(jdbc,"session_fact_events"));
                    response.put("turns",safeHistoricalRows(jdbc,"session_turns"));
                    response.put("sessions",safeHistoricalRows(jdbc,"sessions"));
                    response.put("inbox",safeHistoricalRows(jdbc,"session_event_inbox"));
                    response.put("http",app.getBean(ResponseCapture.class).responses);
                    if (action.equals("FINISH")) {
                        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events",Long.class)).isEqualTo(15L);
                        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_turns",Long.class)).isEqualTo(15L);
                        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions",Long.class)).isEqualTo(7L);
                        for (JsonNode entry : definition.path("entries")) {
                            var fact=jdbc.queryForMap("SELECT * FROM session_fact_events WHERE producer=? AND event_id=?",producer,entry.path("eventId").asText());
                            assertThat(fact.get("system_key")).isEqualTo(system);
                            assertThat(fact.get("session_id")).isEqualTo(entry.path("sessionId").asText());
                            assertThat(fact.get("turn_id")).isEqualTo(entry.path("turnId").asText());
                            assertThat(((Number)fact.get("sequence_no")).longValue()).isEqualTo(entry.path("sequence").asLong());
                        }
                        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_event_quarantine",Long.class)).isZero();
                        assertThat(OwnedIsolation.redisAttempts.get()).isZero();
                    }
                    forceControl(control.resolve("response-"+sequence+".json"),json.writeValueAsBytes(response));
                    forceControl(control.resolve("response-"+sequence+".signal"),new byte[0]);
                    if (action.equals("FINISH")) {completed=true;break;}
                }
                writeJson(control.resolve("platform-final.json"),wholePlatform(jdbc));
                writeJson(control.resolve("http-responses.json"),app.getBean(ResponseCapture.class).responses);
            }
        } catch (Throwable failed) {
            writeJson(control.resolve("server-failed.json"),Map.of("type",failed.getClass().getSimpleName()));
            throw failed;
        } finally {
            Files.deleteIfExists(access);
            writeJson(control.resolve("server-result.json"),Map.of("completed",completed,"backendPid",ProcessHandle.current().pid(),"port",port));
        }
        try (var socket=new java.net.Socket()) {
            boolean connected=false;
            try {socket.connect(new java.net.InetSocketAddress("127.0.0.1",port),1000);connected=true;} catch (IOException expected) { }
            assertThat(connected).as("owned backend closed").isFalse();
        }
    }

    private List<Map<String,Object>> safeHistoricalRows(JdbcTemplate jdbc,String table) throws Exception {
        assertThat(table).isIn("session_event_inbox","session_fact_events","sessions","session_turns");
        List<Map<String,Object>> result=new ArrayList<>();
        for (var row:jdbc.queryForList("SELECT * FROM "+table+" ORDER BY 1")) {
            var safe=new LinkedHashMap<String,Object>();
            for(var item:row.entrySet()) {
                Object value=item.getValue();
                safe.put(item.getKey(),value instanceof Clob ? clobText(value) : value instanceof java.util.Date ? value.toString() : value);
            }
            result.add(safe);
        }
        return result;
    }

    @Test void stalePublicFinishCannotOverwriteTheOtherJvmHeldClaim() throws Exception {
        String external = System.getProperty(MANIFEST_PROPERTY);
        Assumptions.assumeTrue(external != null && !external.isBlank(),"NOT_RUN external B2 public single-step gate");
        String seedOption = System.getProperty("r37.outbox.b2.seedDatabase"), seedExpected = System.getProperty("r37.outbox.b2.seedDatabaseSha256");
        assertThat(seedOption == null).as("seed path and SHA must be provided together").isEqualTo(seedExpected == null);
        Path seed = seedOption == null ? null : safeFile(Path.of(seedOption));
        if (seed != null) { assertThat(seedExpected).matches("[0-9a-f]{64}"); assertClosedFixture(seed); assertThat(sha(seed)).isEqualTo(seedExpected); }
        manifest = safeFile(Path.of(external)); manifestSha = System.getProperty(MANIFEST_SHA_PROPERTY,""); repository = repositoryRoot();
        carrierSource = repository.resolve("test/observability/fixtures/SessionOutboxWorkerCarrier.java");
        testSource = repository.resolve("observability/backend/src/test/java/com/observability/session/SessionOutboxWorkerHttpAcceptanceTest.java");
        artifactHashes = verifyClasspath(); sourceHashes = Map.of(carrierSource.toString(),sha(carrierSource),testSource.toString(),sha(testSource));
        String requested = System.getProperty("r37.outbox.worker.evidence");
        Path output = requested == null ? repository.resolve("tmp/test/r37-a02-w3-2b2/step-" + UUID.randomUUID()) : Path.of(requested + "-dual-step");
        Files.createDirectories(output.toAbsolutePath().getParent()); run = Files.createDirectory(output.toAbsolutePath().normalize());
        Files.write(run.resolve("classpath-manifest.json"),Files.readAllBytes(manifest),StandardOpenOption.CREATE_NEW);
        compiled = Files.createDirectory(run.resolve("carrier-classes"));
        token = "owned-dual-" + UUID.randomUUID(); system = "dual-system-" + UUID.randomUUID().toString().substring(0,8);
        producer = "dual-producer-" + UUID.randomUUID().toString().substring(0,8);
        boolean completed = false; List<String> ordering = new ArrayList<>();
        try {
            compileCarrier();
            String url = "jdbc:h2:file:" + slash(run.resolve("platform")) + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
            try (var app = start(url)) {
                var jdbc = app.getBean(JdbcTemplate.class); var capture = app.getBean(ResponseCapture.class);
                OwnedChild a = null, b = null;
                try {
                    assertIsolation(app,jdbc,url); baseline = wholePlatform(jdbc);
                    for (String table : List.of("session_event_inbox","session_fact_events","sessions","session_turns","session_event_quarantine"))
                        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table,Long.class)).isZero();
                    String endpoint = "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/v1/sessions/events";
                    Path prepared = run.resolve("prepared11.db");
                    if (seed == null) carrier("prepare11",prepared,endpoint,"owned-dual-input-" + UUID.randomUUID(),null,null);
                    else { Files.copy(seed,prepared); assertThat(sha(prepared)).isEqualTo(seedExpected); assertThat(sha(seed)).isEqualTo(seedExpected); }
                    JsonNode original = inspect(prepared);
                    producer = payload(original).path("producer").asText(); // Shared-seed identity is authoritative.
                    assertThat(producer).isNotBlank(); assertPrepared(original,"1.1");
                    String preparedSha = sha(prepared), eventId = payload(original).path("event_id").asText();
                    writeJson(run.resolve("seed-provenance.json"),Map.of("external",seed != null,"preparedSha256",preparedSha,
                            "payloadSha256",bytesSha(original.at("/rows/0/event_json").asText().getBytes(StandardCharsets.UTF_8)),"snapshot",original));
                    jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,'ACTIVE','legacy-default-v1','[]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",system,"Owned dual step");
                    jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)",producer,system);
                    Path work = closedCopy(prepared,"dual-work.db");
                    String caseNonce = UUID.randomUUID().toString();
                    JsonNode origins = sealedClassOrigins(), artifacts = canonicalArtifactBindings();
                    a = startStepChild("A",caseNonce,work,endpoint,eventId,0,origins,artifacts);
                    JsonNode heldA = a.readPhase("HOLDING_REAL_RECEIPT"); ordering.add("A_ACTUAL_202_HELD");
                    JsonNode claimA = heldA.path("claim");
                    assertImmutableExcept(original,claimA,Set.of("status","attempt","next_attempt_at","lease_until","last_error"));
                    assertThat(claimA.at("/rows/0/status").asText()).isEqualTo("IN_FLIGHT"); assertThat(claimA.at("/rows/0/attempt").asLong()).isEqualTo(1);
                    assertThat(heldA.at("/receipt/disposition").asText()).isEqualTo("ACCEPTED");
                    assertThat(capture.responses).hasSize(1); assertThat(capture.responses.get(0)).containsEntry("httpStatus",202).containsEntry("eventId",eventId);
                    assertMaterialized(jdbc,original,"1.1"); assertOnlyCommittedIdentity(jdbc,eventId);
                    Map<String,Object> committed = wholePlatform(jdbc);
                    b = startStepChild("B",caseNonce,work,endpoint,eventId,claimA.at("/rows/0/lease_until").asLong(),origins,artifacts);
                    JsonNode heldB = b.readPhase("HOLDING_REAL_RECEIPT"); ordering.add("B_ACTUAL_DUP_HELD");
                    JsonNode claimB = heldB.path("claim");
                    assertThat(claimB.at("/rows/0/status").asText()).isEqualTo("IN_FLIGHT"); assertThat(claimB.at("/rows/0/attempt").asLong()).isEqualTo(2);
                    assertThat(heldB.at("/receipt/disposition").asText()).isEqualTo("DUPLICATE");
                    assertThat(heldB.at("/clock/injectedBefore").asLong()).isGreaterThan(claimA.at("/rows/0/lease_until").asLong());
                    assertThat(heldB.at("/clock/offsetMs").asLong()).isPositive();
                    assertImmutableExcept(original,claimB,Set.of("status","attempt","next_attempt_at","lease_until","last_error"));
                    JsonNode independentHeld = carrier("inspect-wal",work,null,null,null,null).path("snapshot");
                    assertThat(independentHeld).isEqualTo(claimB);
                    assertThat(capture.responses).hasSize(2); assertThat(capture.responses.get(1)).containsEntry("httpStatus",200).containsEntry("code","SESSION_EVENT_DUPLICATE").containsEntry("eventId",eventId);
                    assertThat(wholePlatform(jdbc)).isEqualTo(committed);
                    a.release(false); ordering.add("RELEASE_A_WHILE_B_HELD");
                    JsonNode afterA = a.readPhase("AFTER_PUBLIC_FINISH"); a.awaitNatural(); ordering.add("A_PUBLIC_CALL_RETURNED_AND_EXITED");
                    JsonNode readbackA = carrier("inspect-wal",work,null,null,null,null).path("snapshot");
                    writeJson(run.resolve("a-after-finish-and-independent-readback.json"),Map.of("afterFinish",afterA,"independentReadback",readbackA,"bHeld",claimB,"ordering",ordering));
                    // The legacy control must reach this exact oracle with its real SENT row, not fail inside the carrier.
                    assertThat(afterA.path("publicReturn").asInt()).isEqualTo(1); assertThat(afterA.path("outboxClosed").asBoolean()).isFalse();
                    assertThat(Files.exists(b.releaseSignal)).isFalse(); assertThat(b.process.isAlive()).isTrue();
                    assertThat(readbackA.at("/rows/0/status").asText()).as("stale A finish must preserve B's IN_FLIGHT2 before releasing B").isEqualTo("IN_FLIGHT");
                    assertThat(afterA.path("snapshot")).isEqualTo(claimB); assertThat(readbackA).isEqualTo(claimB);
                    b.release(false); ordering.add("RELEASE_B_AFTER_A_FENCE_PROVED");
                    JsonNode afterB = b.readPhase("AFTER_PUBLIC_FINISH"); b.awaitNatural(); ordering.add("B_PUBLIC_CALL_RETURNED_AND_EXITED");
                    JsonNode sent = inspect(work);
                    assertThat(afterB.path("publicReturn").asInt()).isEqualTo(1); assertThat(afterB.path("snapshot")).isEqualTo(sent);
                    assertThat(sent.at("/rows/0/status").asText()).isEqualTo("SENT"); assertThat(sent.at("/rows/0/attempt").asLong()).isEqualTo(2);
                    assertThat(sent.at("/rows/0/lease_until").asLong()).isZero(); assertThat(sent.at("/rows/0/next_attempt_at").asLong()).isZero(); assertThat(sent.at("/rows/0/last_error").isNull()).isTrue();
                    assertImmutableExcept(original,sent,Set.of("status","attempt","next_attempt_at","lease_until","last_error"));
                    assertOnlyCommittedIdentity(jdbc,eventId); assertThat(wholePlatform(jdbc)).isEqualTo(committed);
                    assertThat(inspect(prepared)).isEqualTo(original); assertThat(sha(prepared)).isEqualTo(preparedSha);
                    legs.add(Map.of("aHeld",heldA,"bHeld",heldB,"aAfterFinish",afterA,"aReadback",readbackA,"bAfterFinish",afterB,"sent",sent));
                    completed = true;
                } finally {
                    boolean restoreInterrupt = Thread.interrupted();
                    try {
                        closeOwnedChildren(b,a);
                    } finally {
                        boolean auditInterrupt=Thread.interrupted();
                        try { writeJson(run.resolve("platform-final.json"),wholePlatform(jdbc)); writeJson(run.resolve("http-responses.json"),capture.responses); }
                        finally { if (restoreInterrupt || auditInterrupt) Thread.currentThread().interrupt(); }
                    }
                }
            }
        } finally {
            boolean restoreInterrupt = Thread.interrupted();
            try {
                boolean artifactsStable = artifactHashes.equals(verifyClasspath());
                boolean sourcesStable = sourceHashes.equals(Map.of(carrierSource.toString(),sha(carrierSource),testSource.toString(),sha(testSource)));
                boolean seedStable = seed == null || (seedExpected.equals(sha(seed)) && isClosedFixture(seed));
                var summary = new LinkedHashMap<String,Object>();
                summary.put("completed",completed && artifactsStable && sourcesStable && seedStable);
                summary.put("scope","B2 public retryPending(false,1), startWorker=false; algorithm gate, not natural scheduler/native/original14");
                summary.put("processes",processes); summary.put("ordering",ordering); summary.put("legs",legs); summary.put("sources",sourceHashes); summary.put("artifacts",artifactHashes);
                summary.put("sourcesStable",sourcesStable); summary.put("artifactsStable",artifactsStable); summary.put("externalSeedStable",seedStable); summary.put("manifestSha256",manifestSha);
                writeJson(run.resolve("summary.json"),summary);
                assertThat(artifactsStable).isTrue(); assertThat(sourcesStable).isTrue(); assertThat(seedStable).isTrue();
            } finally { if (restoreInterrupt) Thread.currentThread().interrupt(); }
        }
    }

    @ParameterizedTest(name="owned background worker halt and recovery: {0}")
    @EnumSource(ExpectedHalt.class)
    void actualHaltedWorkerRecoversItsInflightClaimWithoutSqlReset(ExpectedHalt expectedHalt) throws Exception {
        String external = System.getProperty(MANIFEST_PROPERTY);
        Assumptions.assumeTrue(external != null && !external.isBlank(),"NOT_RUN external B1 owned-halt gate");
        manifest = safeFile(Path.of(external)); manifestSha = System.getProperty(MANIFEST_SHA_PROPERTY,"");
        repository = repositoryRoot();
        carrierSource = repository.resolve("test/observability/fixtures/SessionOutboxWorkerCarrier.java");
        testSource = repository.resolve("observability/backend/src/test/java/com/observability/session/SessionOutboxWorkerHttpAcceptanceTest.java");
        artifactHashes = verifyClasspath();
        sourceHashes = Map.of(carrierSource.toString(),sha(carrierSource),testSource.toString(),sha(testSource));
        String requested = System.getProperty("r37.outbox.worker.evidence");
        Path output = requested == null ? repository.resolve("tmp/test/r37-a02-w3-2b1/halt-" + expectedHalt.code + "-" + UUID.randomUUID())
                : Path.of(requested + "-halt-" + expectedHalt.code);
        Files.createDirectories(output.toAbsolutePath().getParent());
        run = Files.createDirectory(output.toAbsolutePath().normalize());
        Files.write(run.resolve("classpath-manifest.json"),Files.readAllBytes(manifest),StandardOpenOption.CREATE_NEW);
        compiled = Files.createDirectory(run.resolve("carrier-classes"));
        token = "owned-halt-" + UUID.randomUUID();
        system = "halt-system-" + UUID.randomUUID().toString().substring(0,8);
        producer = "halt-producer-" + UUID.randomUUID().toString().substring(0,8);
        boolean completed = false;
        try {
            compileCarrier();
            String url = "jdbc:h2:file:" + slash(run.resolve("platform")) + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
            try (var app = start(url)) {
                var jdbc = app.getBean(JdbcTemplate.class);
                var capture = app.getBean(ResponseCapture.class);
                try {
                    assertIsolation(app,jdbc,url);
                    baseline = wholePlatform(jdbc);
                    for (String table : List.of("session_event_inbox","session_fact_events","sessions","session_turns","session_event_quarantine"))
                        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table,Long.class)).isZero();
                    jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,'ACTIVE','legacy-default-v1','[]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",system,"Owned halt worker");
                    jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)",producer,system);
                    String endpoint = "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/v1/sessions/events";
                    Path prepared = run.resolve("prepared11.db");
                    carrier("prepare11",prepared,endpoint,"owned-halt-input-" + UUID.randomUUID(),null,null);
                    JsonNode original = inspect(prepared);
                    assertPrepared(original,"1.1");
                    String preparedSha = sha(prepared), eventId = payload(original).path("event_id").asText();
                    Path work = closedCopy(prepared,"halt-work.db");
                    Map<String,Object> beforeHaltPlatform = wholePlatform(jdbc);
                    HaltBinding binding = new HaltBinding(UUID.randomUUID().toString(),eventId,producer,
                            bytesSha(original.at("/rows/0/event_json").asText().getBytes(StandardCharsets.UTF_8)),original,
                            canonicalArtifactBindings(),sealedClassOrigins());
                    JsonNode halted = haltCarrier(expectedHalt,work,endpoint,binding);
                    JsonNode inflight = carrier("inspect-wal",work,null,null,null,null).path("snapshot");
                    assertThat(inflight).as("independent WAL-aware SQL equals the callback's committed claim").isEqualTo(halted.path("claim"));
                    assertThat(inflight.at("/rows/0/status").asText()).isEqualTo("IN_FLIGHT");
                    assertThat(inflight.at("/rows/0/attempt").asLong()).isEqualTo(1);
                    assertThat(inflight.at("/rows/0/lease_until").asLong()).isPositive();
                    assertImmutableExcept(original,inflight,Set.of("status","attempt","next_attempt_at","lease_until","last_error"));
                    assertThat(capture.responses).hasSize(expectedHalt == ExpectedHalt.BEFORE_HTTP ? 0 : 1);
                    Map<String,Object> afterHaltPlatform = wholePlatform(jdbc);
                    if (expectedHalt == ExpectedHalt.BEFORE_HTTP) {
                        assertThat(afterHaltPlatform).as("before-HTTP halt changes no platform base-table rows").isEqualTo(beforeHaltPlatform);
                        for (String table : List.of("session_event_inbox","session_fact_events","sessions","session_turns","session_event_quarantine"))
                            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table,Long.class)).isZero();
                    } else {
                        assertMaterialized(jdbc,original,"1.1"); assertOnlyCommittedIdentity(jdbc,eventId);
                        assertThat(capture.responses.get(0)).containsEntry("httpStatus",202).containsEntry("code","SESSION_EVENT_ACCEPTED").containsEntry("eventId",eventId);
                    }
                    writeJson(run.resolve("platform-after-halt.json"),afterHaltPlatform);
                    validateMalformedHaltMarkers(expectedHalt,binding,halted,lastHaltReady,((Number)lastHaltLifecycle.get("pid")).longValue());
                    JsonNode recovered = carrier("recover-inflight",work,endpoint,null,eventId,"SENT");
                    assertNaturalChild(recovered.path("pid").asLong());
                    JsonNode sent = inspect(work);
                    assertThat(recovered.path("before")).isEqualTo(inflight);
                    assertThat(recovered.path("snapshot")).isEqualTo(sent);
                    assertThat(sent.at("/rows/0/status").asText()).isEqualTo("SENT");
                    assertThat(sent.at("/rows/0/attempt").asLong()).isEqualTo(2);
                    assertThat(sent.at("/rows/0/lease_until").asLong()).isZero();
                    assertThat(sent.at("/rows/0/next_attempt_at").asLong()).isZero();
                    assertThat(sent.at("/rows/0/last_error").isNull()).isTrue();
                    assertImmutableExcept(original,sent,Set.of("status","attempt","next_attempt_at","lease_until","last_error"));
                    assertThat(recovered.at("/clock/leaseUntil").asLong()).isEqualTo(inflight.at("/rows/0/lease_until").asLong());
                    assertThat(recovered.at("/clock/offsetMs").asLong()).isPositive();
                    assertThat(recovered.at("/clock/injectedBefore").asLong()).isGreaterThan(inflight.at("/rows/0/lease_until").asLong());
                    assertThat(recovered.path("calls").size()).isEqualTo(1);
                    String disposition = expectedHalt == ExpectedHalt.BEFORE_HTTP ? "ACCEPTED" : "DUPLICATE";
                    assertThat(recovered.at("/calls/0/disposition").asText()).isEqualTo(disposition);
                    assertThat(recovered.at("/calls/0/acknowledgedEventId").asText()).isEqualTo(eventId);
                    assertThat(recovered.at("/calls/0/thread").asText()).isEqualTo("openjiuwen-session-event-outbox");
                    assertThat(capture.responses).hasSize(expectedHalt == ExpectedHalt.BEFORE_HTTP ? 1 : 2);
                    var response = capture.responses.get(capture.responses.size()-1);
                    assertThat(response).containsEntry("httpStatus",expectedHalt == ExpectedHalt.BEFORE_HTTP ? 202 : 200)
                            .containsEntry("code","SESSION_EVENT_" + disposition).containsEntry("eventId",eventId).containsEntry("appliedFault","NONE");
                    assertThat(capture.armed.get()).isNull(); assertThat(capture.faultConsumptions.get()).isZero();
                    assertMaterialized(jdbc,original,"1.1"); assertOnlyCommittedIdentity(jdbc,eventId);
                    Map<String,Object> finalPlatform = wholePlatform(jdbc);
                    if (expectedHalt == ExpectedHalt.AFTER_ACCEPTED) assertThat(finalPlatform).as("real DUP after accepted halt changes no base-table rows").isEqualTo(afterHaltPlatform);
                    assertThat(inspect(prepared)).isEqualTo(original); assertThat(sha(prepared)).isEqualTo(preparedSha);
                    assertThat(OwnedIsolation.redisAttempts.get()).isZero();
                    legs.add(Map.of("phase",expectedHalt.phase,"halt",halted,"inflight",inflight,"sent",sent,"clock",recovered.path("clock"),"recoveryPid",recovered.path("pid").asLong()));
                } finally {
                    boolean restoreInterrupt = Thread.interrupted();
                    try { writeJson(run.resolve("platform-final.json"),wholePlatform(jdbc)); writeJson(run.resolve("http-responses.json"),capture.responses); }
                    finally { if (restoreInterrupt) Thread.currentThread().interrupt(); }
                }
            }
            completed = true;
        } finally {
            boolean restoreInterrupt = Thread.interrupted();
            try {
                boolean artifactsStable = artifactHashes.equals(verifyClasspath());
                boolean sourcesStable = sourceHashes.equals(Map.of(carrierSource.toString(),sha(carrierSource),testSource.toString(),sha(testSource)));
                var summary = new LinkedHashMap<String,Object>();
                summary.put("completed",completed && artifactsStable && sourcesStable); summary.put("phase",expectedHalt.phase);
                summary.put("scope","B1 two owned halt windows only; no dual-worker/B2, original14, live services or native acceptance");
                summary.put("backendPid",ProcessHandle.current().pid()); summary.put("manifestSha256",manifestSha);
                summary.put("artifacts",artifactHashes); summary.put("sources",sourceHashes); summary.put("artifactsStable",artifactsStable); summary.put("sourcesStable",sourcesStable);
                summary.put("processes",processes); summary.put("legs",legs); summary.put("baseline",baseline == null ? Map.of() : baseline);
                summary.put("sourceReadPolicy","inspect-wal is logically read-only; no SHM/WAL/checkpoint physical-byte conservation claim");
                writeJson(run.resolve("summary.json"),summary);
                assertThat(artifactsStable).isTrue(); assertThat(sourcesStable).isTrue();
            } finally { if (restoreInterrupt) Thread.currentThread().interrupt(); }
        }
    }

    @ParameterizedTest(name="committed backend with invalid wire ACK: {0}")
    @EnumSource(AckFault.class)
    void actualCommittedEventNeedsRealDuplicateAckAfterInvalidWireAck(AckFault fault) throws Exception {
        String external = System.getProperty(MANIFEST_PROPERTY);
        Assumptions.assumeTrue(external != null && !external.isBlank(), "NOT_RUN external W3-2A ACK gate");
        manifest = safeFile(Path.of(external));
        manifestSha = System.getProperty(MANIFEST_SHA_PROPERTY, "");
        repository = repositoryRoot();
        carrierSource = repository.resolve("test/observability/fixtures/SessionOutboxWorkerCarrier.java");
        testSource = repository.resolve("observability/backend/src/test/java/com/observability/session/SessionOutboxWorkerHttpAcceptanceTest.java");
        artifactHashes = verifyClasspath();
        sourceHashes = Map.of(carrierSource.toString(), sha(carrierSource), testSource.toString(), sha(testSource));
        String requested = System.getProperty("r37.outbox.worker.evidence");
        Path output = requested == null ? repository.resolve("tmp/test/r37-a02-w3-2a/ack-" + fault.name().toLowerCase(Locale.ROOT) + "-" + UUID.randomUUID())
                : Path.of(requested + "-ack-" + fault.name().toLowerCase(Locale.ROOT));
        Files.createDirectories(output.toAbsolutePath().getParent());
        run = Files.createDirectory(output.toAbsolutePath().normalize());
        Files.write(run.resolve("classpath-manifest.json"), Files.readAllBytes(manifest), StandardOpenOption.CREATE_NEW);
        compiled = Files.createDirectory(run.resolve("carrier-classes"));
        token = "owned-ack-" + UUID.randomUUID();
        system = "ack-system-" + UUID.randomUUID().toString().substring(0,8);
        producer = "ack-producer-" + UUID.randomUUID().toString().substring(0,8);
        boolean completed = false;
        try {
            compileCarrier();
            String url = "jdbc:h2:file:" + slash(run.resolve("platform")) + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
            try (var app = start(url)) {
                var jdbc = app.getBean(JdbcTemplate.class);
                var capture = app.getBean(ResponseCapture.class);
                try {
                    assertIsolation(app, jdbc, url);
                    baseline = wholePlatform(jdbc);
                    for (String table : List.of("session_event_inbox", "session_fact_events", "sessions", "session_turns", "session_event_quarantine"))
                        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).as("initial " + table).isZero();
                    jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,'ACTIVE','legacy-default-v1','[]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", system, "Owned ACK worker");
                    jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)", producer, system);
                    String endpoint = "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/v1/sessions/events";
                    Path prepared = run.resolve("prepared11.db");
                    carrier("prepare11", prepared, endpoint, "owned-ack-input-" + UUID.randomUUID(), null, null);
                    JsonNode original = inspect(prepared);
                    assertPrepared(original, "1.1");
                    String preparedSha = sha(prepared), eventId = payload(original).path("event_id").asText();
                    Path work = closedCopy(prepared, "ack-work.db");
                    assertThat(inspect(work)).isEqualTo(original);
                    capture.arm(eventId, producer, fault);

                    JsonNode retryable = carrier("observe-retryable", work, endpoint, null, eventId, "PENDING");
                    JsonNode pending = inspect(work); // Separate read-only JVM, after natural worker exit0.
                    assertThat(pending.at("/rows/0/status").asText()).isEqualTo("PENDING");
                    assertThat(pending.at("/rows/0/attempt").asLong()).isEqualTo(1);
                    assertThat(pending.at("/rows/0/lease_until").asLong()).isZero();
                    assertThat(pending.at("/rows/0/last_error").asText()).isEqualTo("INVALID_INGEST_ACK");
                    assertThat(pending.at("/rows/0/next_attempt_at").asLong()).isGreaterThan(System.currentTimeMillis());
                    assertImmutableExcept(original, pending, Set.of("status", "attempt", "next_attempt_at", "lease_until", "last_error"));
                    assertThat(retryable.path("before")).isEqualTo(original);
                    assertThat(retryable.path("snapshot")).isEqualTo(pending);
                    assertThat(retryable.path("calls").size()).isEqualTo(1);
                    assertThat(retryable.at("/calls/0/thread").asText()).isEqualTo("openjiuwen-session-event-outbox");
                    assertThat(retryable.at("/calls/0/disposition").asText()).isEqualTo("RETRYABLE");
                    assertThat(retryable.at("/calls/0/reason").asText()).isEqualTo(fault == AckFault.MALFORMED_JSON ? "INVALID_INGEST_RESPONSE" : "INVALID_INGEST_ACK");
                    if (fault == AckFault.MALFORMED_JSON) assertThat(retryable.at("/calls/0/acknowledgedEventId").isNull()).isTrue();
                    else assertThat(retryable.at("/calls/0/acknowledgedEventId").asText()).isEqualTo(fault == AckFault.EVENT_ID ? "wrong-" + eventId : eventId);
                    assertNaturalChild(retryable.path("pid").asLong());
                    assertThat(capture.responses).hasSize(1);
                    assertThat(capture.faultConsumptions.get()).isEqualTo(1);
                    assertThat(capture.armed.get()).isNull();
                    JsonNode firstResponse = json.valueToTree(capture.responses.get(0));
                    assertThat(firstResponse.path("httpStatus").asInt()).isEqualTo(202);
                    assertThat(firstResponse.at("/backendAck/code").asText()).isEqualTo("SESSION_EVENT_ACCEPTED");
                    assertThat(firstResponse.at("/backendAck/eventId").asText()).isEqualTo(eventId);
                    assertThat(firstResponse.at("/backendAck/ingestStatus").asText()).isEqualTo("ACCEPTED");
                    assertThat(firstResponse.path("appliedFault").asText()).isEqualTo(fault.name());
                    JsonNode wire = firstResponse.path("wire");
                    assertThat(wire.path("httpStatus").asInt()).isEqualTo(202);
                    assertThat(firstResponse.path("backendBodySha256").asText()).isEqualTo(bytesSha(firstResponse.path("backendBody").asText().getBytes(StandardCharsets.UTF_8)));
                    assertThat(wire.path("bodySha256").asText()).isEqualTo(bytesSha(wire.path("body").asText().getBytes(StandardCharsets.UTF_8)));
                    assertThat(wire.path("bodySha256").asText()).isNotEqualTo(firstResponse.path("backendBodySha256").asText());
                    if (fault == AckFault.MALFORMED_JSON) {
                        assertThat(wire.path("jsonValid").asBoolean()).isFalse();
                        assertThat(wire.path("body").asText()).isEqualTo("{\"code\":");
                        org.assertj.core.api.Assertions.assertThatThrownBy(() -> json.readTree(wire.path("body").asText())).isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
                    } else {
                        assertThat(wire.path("jsonValid").asBoolean()).isTrue();
                        assertThat(wire.path("eventId").asText()).isEqualTo(fault == AckFault.EVENT_ID ? "wrong-" + eventId : eventId);
                        assertThat(wire.path("code").asText()).isEqualTo(fault == AckFault.CODE ? "SESSION_EVENT_ACK_TEST_INVALID" : "SESSION_EVENT_ACCEPTED");
                        var expectedWire = json.readTree(firstResponse.path("backendBody").asText());
                        if (fault == AckFault.EVENT_ID) ((com.fasterxml.jackson.databind.node.ObjectNode)expectedWire.path("data")).put("event_id", "wrong-" + eventId);
                        else ((com.fasterxml.jackson.databind.node.ObjectNode)expectedWire).put("code", "SESSION_EVENT_ACK_TEST_INVALID");
                        assertThat(json.readTree(wire.path("body").asText())).as("only the armed ACK field changes").isEqualTo(expectedWire);
                    }
                    assertMaterialized(jdbc, original, "1.1");
                    assertOnlyCommittedIdentity(jdbc, eventId);
                    Map<String,Object> committed = wholePlatform(jdbc);
                    writeJson(run.resolve("platform-after-commit.json"), committed);

                    JsonNode recovered = carrier("retry-existing", work, endpoint, null, eventId, "SENT");
                    JsonNode sent = inspect(work);
                    assertThat(recovered.path("before")).isEqualTo(pending);
                    assertThat(recovered.path("snapshot")).isEqualTo(sent);
                    assertThat(sent.at("/rows/0/status").asText()).isEqualTo("SENT");
                    assertThat(sent.at("/rows/0/attempt").asLong()).isEqualTo(2);
                    assertThat(sent.at("/rows/0/lease_until").asLong()).isZero();
                    assertThat(sent.at("/rows/0/next_attempt_at").asLong()).isZero();
                    assertThat(sent.at("/rows/0/last_error").isNull()).isTrue();
                    assertImmutableExcept(original, sent, Set.of("status", "attempt", "next_attempt_at", "lease_until", "last_error"));
                    assertThat(recovered.path("calls").size()).isEqualTo(1);
                    assertThat(recovered.at("/calls/0/thread").asText()).isEqualTo("openjiuwen-session-event-outbox");
                    assertThat(recovered.at("/calls/0/disposition").asText()).isEqualTo("DUPLICATE");
                    assertThat(recovered.at("/calls/0/acknowledgedEventId").asText()).isEqualTo(eventId);
                    assertThat(recovered.at("/calls/0/reason").isNull()).isTrue();
                    JsonNode clock = recovered.path("clock");
                    assertThat(clock.path("dueAt").asLong()).isEqualTo(pending.at("/rows/0/next_attempt_at").asLong());
                    assertThat(clock.path("offsetMs").asLong()).isPositive();
                    assertThat(clock.path("wallBefore").asLong()).isLessThan(clock.path("dueAt").asLong());
                    assertThat(clock.path("wallAfter").asLong()).isLessThan(clock.path("dueAt").asLong());
                    assertThat(clock.path("injectedBefore").asLong()).isGreaterThan(clock.path("dueAt").asLong());
                    assertNaturalChild(recovered.path("pid").asLong());
                    assertThat(capture.responses).hasSize(2);
                    JsonNode duplicate = json.valueToTree(capture.responses.get(1));
                    assertThat(duplicate.path("httpStatus").asInt()).isEqualTo(200);
                    assertThat(duplicate.at("/backendAck/code").asText()).isEqualTo("SESSION_EVENT_DUPLICATE");
                    assertThat(duplicate.at("/backendAck/eventId").asText()).isEqualTo(eventId);
                    assertThat(duplicate.at("/backendAck/ingestStatus").asText()).isEqualTo("DUPLICATE");
                    assertThat(duplicate.path("appliedFault").asText()).isEqualTo("NONE");
                    assertThat(duplicate.at("/wire/code").asText()).isEqualTo("SESSION_EVENT_DUPLICATE");
                    assertThat(duplicate.at("/wire/eventId").asText()).isEqualTo(eventId);
                    assertThat(duplicate.at("/wire/ingestStatus").asText()).isEqualTo("DUPLICATE");
                    assertThat(duplicate.at("/wire/bodySha256").asText()).isEqualTo(duplicate.path("backendBodySha256").asText());
                    assertThat(capture.faultConsumptions.get()).isEqualTo(1);
                    assertThat(capture.armed.get()).isNull();
                    assertThat(wholePlatform(jdbc)).as("all public base-table columns and rows unchanged after real DUP").isEqualTo(committed);
                    assertOnlyCommittedIdentity(jdbc, eventId);
                    assertThat(inspect(prepared)).isEqualTo(original);
                    assertThat(sha(prepared)).isEqualTo(preparedSha);
                    assertThat(OwnedIsolation.redisAttempts.get()).isZero();
                    legs.add(Map.of("fault", fault.name(), "original", original, "pending", pending, "sent", sent,
                            "firstWorkerPid", retryable.path("pid").asLong(), "retryWorkerPid", recovered.path("pid").asLong(), "clock", clock));
                } finally {
                    boolean restoreInterrupt = Thread.interrupted();
                    try {
                        writeJson(run.resolve("platform-final.json"), wholePlatform(jdbc));
                        writeJson(run.resolve("http-responses.json"), capture.responses);
                    } finally { if (restoreInterrupt) Thread.currentThread().interrupt(); }
                }
            }
            completed = true;
        } finally {
            boolean restoreInterrupt = Thread.interrupted();
            try {
                boolean artifactsStable = artifactHashes.equals(verifyClasspath());
                boolean sourcesStable = sourceHashes.equals(Map.of(carrierSource.toString(), sha(carrierSource), testSource.toString(), sha(testSource)));
                var summary = new LinkedHashMap<String,Object>();
                summary.put("completed", completed && artifactsStable && sourcesStable);
                summary.put("scope", "W3-2A response perturbation after actual commit; no halt, dual worker, historical14 or native acceptance");
                summary.put("fault", fault.name()); summary.put("backendPid", ProcessHandle.current().pid());
                summary.put("manifestSha256", manifestSha); summary.put("artifacts", artifactHashes); summary.put("sources", sourceHashes);
                summary.put("artifactsStable", artifactsStable); summary.put("sourcesStable", sourcesStable);
                summary.put("processes", processes); summary.put("legs", legs); summary.put("baseline", baseline == null ? Map.of() : baseline);
                summary.put("redisConnectionAttempts", OwnedIsolation.redisAttempts.get());
                writeJson(run.resolve("summary.json"), summary);
                assertThat(artifactsStable).isTrue(); assertThat(sourcesStable).isTrue();
            } finally { if (restoreInterrupt) Thread.currentThread().interrupt(); }
        }
    }

    private void assertNaturalChild(long pid) {
        var process = processes.stream().filter(item -> ((Number)item.get("pid")).longValue() == pid).findFirst().orElseThrow();
        assertThat(process).containsEntry("exit", 0).containsEntry("exitObserved", true).containsEntry("forcedCleanup", false)
                .containsEntry("timedOut", false).containsEntry("interrupted", false).containsEntry("cleanupFailed", false);
    }

    private void assertOnlyCommittedIdentity(JdbcTemplate jdbc, String eventId) {
        for (String table : List.of("session_event_inbox", "session_fact_events")) {
            assertThat(jdbc.queryForList("SELECT event_id FROM " + table, String.class)).containsExactly(eventId);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE producer=? AND system_key=?", Long.class, producer, system)).isEqualTo(1L);
        }
        for (String table : List.of("sessions", "session_turns"))
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_event_quarantine", Long.class)).isZero();
    }

    /** RED control for the owned child lifecycle; no application, HTTP, SQLite or worker starts here. */
    @Test void actualBlockedChildIsReapedWhenWaitingThreadIsInterrupted() throws Exception {
        String external = System.getProperty(MANIFEST_PROPERTY);
        Assumptions.assumeTrue(external != null && !external.isBlank(), "NOT_RUN external carrier interruption gate");
        manifest = safeFile(Path.of(external));
        manifestSha = System.getProperty(MANIFEST_SHA_PROPERTY, "");
        repository = repositoryRoot();
        carrierSource = repository.resolve("test/observability/fixtures/SessionOutboxWorkerCarrier.java");
        testSource = repository.resolve("observability/backend/src/test/java/com/observability/session/SessionOutboxWorkerHttpAcceptanceTest.java");
        artifactHashes = verifyClasspath();
        sourceHashes = Map.of(carrierSource.toString(), sha(carrierSource), testSource.toString(), sha(testSource));
        String requested = System.getProperty("r37.outbox.worker.evidence");
        Path output = requested == null ? repository.resolve("tmp/test/r37-a02-w3-1/interrupt-" + UUID.randomUUID())
                : Path.of(requested + "-interrupt-control");
        Files.createDirectories(output.toAbsolutePath().getParent());
        run = Files.createDirectory(output.toAbsolutePath().normalize());
        compiled = Files.createDirectory(run.resolve("carrier-classes"));
        token = "unused-interrupt-control-" + UUID.randomUUID();
        compileCarrier();
        Path config = run.resolve("interrupt.properties"), ready = run.resolve("blocked-ready.json");
        var properties = new Properties();
        properties.setProperty("mode", "block-for-interruption-test");
        properties.setProperty("ownedRoot", run.toString());
        properties.setProperty("database", run.resolve("never-created.db").toString());
        properties.setProperty("receipt", run.resolve("never-created-receipt.json").toString());
        properties.setProperty("ready", ready.toString());
        properties.setProperty("classpathManifest", manifest.toString());
        properties.setProperty("classpathManifestSha256", manifestSha);
        try (var outputStream = Files.newOutputStream(config, StandardOpenOption.CREATE_NEW)) { properties.store(outputStream, "owned interruption control; no credential"); }
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicBoolean returnedInterrupted = new AtomicBoolean();
        AtomicReference<Map<String,Object>> guards = new AtomicReference<>(Map.of());
        Thread waiting = new Thread(() -> {
            try {
                runTool("java", List.of("-cp", slash(compiled) + System.getProperty("path.separator") + classpath, CARRIER, slash(config)), "interrupt-block");
            } catch (Throwable actualFailure) {
                failure.set(actualFailure);
            } finally {
                boolean interrupted = Thread.currentThread().isInterrupted();
                returnedInterrupted.set(interrupted);
                // Audit IO must complete while preserving the interrupt state visible to the caller.
                Thread.interrupted();
                try {
                    boolean artifactsStable = artifactHashes.equals(verifyClasspath());
                    boolean sourcesStable = sourceHashes.equals(Map.of(carrierSource.toString(), sha(carrierSource), testSource.toString(), sha(testSource)));
                    Map<String,Object> evidence = Map.of("artifactsStable", artifactsStable, "sourcesStable", sourcesStable,
                            "enteredWithInterrupt", interrupted);
                    writeJson(run.resolve("interrupted-thread-guards.json"), evidence);
                    guards.set(evidence);
                } catch (Throwable auditFailure) {
                    guards.set(Map.of("auditFailureType", auditFailure.getClass().getSimpleName(), "enteredWithInterrupt", interrupted));
                } finally {
                    if (interrupted) Thread.currentThread().interrupt();
                }
            }
        }, "owned-carrier-wait-interruption-control");
        Process owned = null;
        boolean finishedBeforeFallback = false, aliveWhenRunnerReturned = true, fallbackCleanup = false;
        Integer actualExit = null;
        try (var watcher = FileSystems.getDefault().newWatchService()) {
            run.register(watcher, StandardWatchEventKinds.ENTRY_CREATE);
            waiting.start();
            // Atomic ready-file publication proves this actual child reached its indefinite latch.
            // There is no sleep-based guess about startup or interruption timing.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (!Files.exists(ready)) {
                long remaining = deadline - System.nanoTime();
                assertThat(remaining).as("real blocking child ready barrier").isPositive();
                var key = watcher.poll(remaining, TimeUnit.NANOSECONDS);
                assertThat(key).as("real blocking child ready event").isNotNull();
                key.pollEvents();
                assertThat(key.reset()).isTrue();
            }
            JsonNode barrier = json.readTree(Files.readAllBytes(ready));
            owned = lastStartedProcess;
            assertThat(owned).isNotNull();
            assertThat(owned.pid()).isEqualTo(barrier.path("pid").asLong());
            assertThat(barrier.path("parentPid").asLong()).isEqualTo(ProcessHandle.current().pid());
            assertThat(owned.toHandle().parent().orElseThrow().pid()).isEqualTo(ProcessHandle.current().pid());
            assertThat(owned.isAlive()).isTrue();
            waiting.interrupt();
            waiting.join(15_000);
            finishedBeforeFallback = !waiting.isAlive();
            aliveWhenRunnerReturned = owned.isAlive();
        } finally {
            // Test-only fallback protects the RED run from leaking its own demonstrably owned child.
            // Its success must never substitute for the runner's required cleanup evidence.
            if (owned == null && lastStartedProcess != null && lastStartedProcess.isAlive()) owned = lastStartedProcess;
            if (owned != null) {
                if (owned.isAlive()) { fallbackCleanup = true; owned.destroyForcibly(); }
                if (owned.waitFor(10, TimeUnit.SECONDS)) actualExit = owned.exitValue();
            }
            if (waiting.isAlive()) { waiting.interrupt(); waiting.join(10_000); }
            Files.deleteIfExists(config);
            var evidence = new LinkedHashMap<String,Object>();
            evidence.put("pid", owned == null ? null : owned.pid());
            evidence.put("actualExit", actualExit);
            evidence.put("runnerFailureType", failure.get() == null ? null : failure.get().getClass().getSimpleName());
            evidence.put("returnedInterrupted", returnedInterrupted.get());
            evidence.put("finishedBeforeFallback", finishedBeforeFallback);
            evidence.put("childAliveWhenRunnerReturned", aliveWhenRunnerReturned);
            evidence.put("testFallbackCleanup", fallbackCleanup);
            evidence.put("waitingThreadAliveAfterCleanup", waiting.isAlive());
            evidence.put("guards", guards.get());
            evidence.put("processes", processes);
            writeJson(run.resolve("interrupt-summary.json"), evidence);
        }
        assertThat(waiting.isAlive()).as("bounded waiting-thread completion").isFalse();
        assertThat(actualExit).as("actual child exit observed").isNotNull().isNotZero();
        assertThat(failure.get()).isInstanceOf(InterruptedException.class);
        assertThat(returnedInterrupted.get()).as("caller interrupt preserved").isTrue();
        assertThat(finishedBeforeFallback).isTrue();
        assertThat(aliveWhenRunnerReturned).as("runner must reap the child before returning").isFalse();
        assertThat(fallbackCleanup).as("test fallback must not provide the runner's cleanup").isFalse();
        assertThat(guards.get()).containsEntry("artifactsStable", true).containsEntry("sourcesStable", true).containsEntry("enteredWithInterrupt", true);
        Map<String,Object> lifecycle = processes.stream().filter(item -> "interrupt-block".equals(item.get("label"))).findFirst().orElseThrow();
        assertThat(lifecycle).containsEntry("interrupted", true).containsEntry("forcedCleanup", true).containsEntry("timedOut", false).containsEntry("exit", actualExit);
    }

    @Test void actualWorkerReconcilesAcceptedDuplicateLegacyConflictAndUnsupportedSchema() throws Exception {
        String external = System.getProperty(MANIFEST_PROPERTY);
        Assumptions.assumeTrue(external != null && !external.isBlank(),
                "NOT_RUN external gate: supply the frozen S carrier classpath manifest and its SHA-256");
        manifest = safeFile(Path.of(external));
        manifestSha = System.getProperty(MANIFEST_SHA_PROPERTY, "");
        repository = repositoryRoot();
        carrierSource = repository.resolve("test/observability/fixtures/SessionOutboxWorkerCarrier.java");
        testSource = repository.resolve("observability/backend/src/test/java/com/observability/session/SessionOutboxWorkerHttpAcceptanceTest.java");
        artifactHashes = verifyClasspath();
        sourceHashes = Map.of(carrierSource.toString(), sha(carrierSource), testSource.toString(), sha(testSource));
        Path output = Path.of(System.getProperty("r37.outbox.worker.evidence",
                repository.resolve("tmp/test/r37-a02-w3-1/worker-" + UUID.randomUUID()).toString())).toAbsolutePath().normalize();
        Files.createDirectories(output.getParent());
        run = Files.createDirectory(output); // Never reuse an earlier run, including failed runs.
        Files.write(run.resolve("classpath-manifest.json"), Files.readAllBytes(manifest), StandardOpenOption.CREATE_NEW);
        compiled = Files.createDirectory(run.resolve("carrier-classes"));
        token = "owned-w3-" + UUID.randomUUID();
        system = "w3-system-" + UUID.randomUUID().toString().substring(0,8);
        producer = "w3-producer-" + UUID.randomUUID().toString().substring(0,8);
        boolean completed = false;
        try {
            compileCarrier();
            String url = "jdbc:h2:file:" + slash(run.resolve("platform")) + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
            try (var app = start(url)) {
                var jdbc = app.getBean(JdbcTemplate.class);
                var capture = app.getBean(ResponseCapture.class);
                try {
                assertIsolation(app, jdbc, url);
                baseline = platform(jdbc);
                for (String table : List.of("session_event_inbox", "session_fact_events", "sessions", "session_turns", "session_event_quarantine"))
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).as("initial " + table).isZero();
                jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,'ACTIVE','legacy-default-v1','[]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", system, "Owned W3 worker");
                jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)", producer, system);
                String endpoint = "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/v1/sessions/events";
                Path prepared = run.resolve("prepared11.db");
                JsonNode prepare = carrier("prepare11", prepared, endpoint, "owned-input-" + UUID.randomUUID(), null, null);
                JsonNode original = inspect(prepared);
                assertPrepared(original, "1.1");
                assertThat(prepare.path("settlementRetriedSameIdentity").asBoolean()).isTrue();
                String originalSha = sha(prepared);
                Path first = closedCopy(prepared, "accepted.db");
                deliver("accepted11", first, endpoint, original, "SENT", 202, "SESSION_EVENT_ACCEPTED", capture);
                assertMaterialized(jdbc, original, "1.1");
                Map<String,Object> afterFirst = platform(jdbc);
                Path duplicate = closedCopy(prepared, "duplicate.db");
                deliver("duplicate11", duplicate, endpoint, original, "SENT", 200, "SESSION_EVENT_DUPLICATE", capture);
                assertThat(platform(jdbc)).as("duplicate leaves exact stored inbox/facts/materialization unchanged").isEqualTo(afterFirst);

                Path legacy = run.resolve("prepared10.db");
                carrier("prepare10", legacy, endpoint, "owned-legacy-" + UUID.randomUUID(), null, null);
                JsonNode legacyState = inspect(legacy);
                assertPrepared(legacyState, "1.0");
                String legacySha = sha(legacy);
                Path legacyWork = closedCopy(legacy, "legacy-work.db");
                deliver("accepted10", legacyWork, endpoint, legacyState, "SENT", 202, "SESSION_EVENT_ACCEPTED", capture);
                assertMaterialized(jdbc, legacyState, "1.0");

                Path conflict = run.resolve("prepared-conflict.db");
                carrier("prepare11", conflict, endpoint, payload(original).path("session_id").asText(), null, null);
                JsonNode conflictState = inspect(conflict);
                assertPrepared(conflictState, "1.1");
                assertThat(payload(conflictState).path("event_id").asText()).isNotEqualTo(payload(original).path("event_id").asText());
                assertThat(payload(conflictState).path("turn_id").asText()).isNotEqualTo(payload(original).path("turn_id").asText());
                assertThat(payload(conflictState).path("sequence").asLong()).isEqualTo(payload(original).path("sequence").asLong());
                String conflictSha = sha(conflict);
                Map<String,Object> beforeConflict = platform(jdbc);
                Path conflictWork = closedCopy(conflict, "conflict-work.db");
                deliver("sequence-conflict", conflictWork, endpoint, conflictState, "DEAD", 409, "SESSION_EVENT_SEQUENCE_CONFLICT", capture);
                assertThat(inspect(conflictWork).at("/rows/0/last_error").asText()).isEqualTo("HTTP_409");
                assertThat(platform(jdbc)).as("409 does not mutate facts or projections").isEqualTo(beforeConflict);

                Path corruptBase = run.resolve("prepared-schema.db");
                carrier("prepare11", corruptBase, endpoint, "owned-schema-" + UUID.randomUUID(), null, null);
                JsonNode validSchemaState = inspect(corruptBase);
                String corruptBaseSha = sha(corruptBase);
                Path corrupt = closedCopy(corruptBase, "unsupported-work.db");
                JsonNode mutation = carrier("corrupt-schema", corrupt, null, null,
                        payload(validSchemaState).path("event_id").asText(), null);
                JsonNode corruptState = inspect(corrupt);
                assertThat(mutation.path("fixtureOnlyMutation").asText()).isEqualTo("schema_version:1.1->9.9");
                var expectedPayload = payload(validSchemaState).deepCopy();
                ((com.fasterxml.jackson.databind.node.ObjectNode) expectedPayload).put("schema_version", "9.9");
                assertThat(payload(corruptState)).isEqualTo(expectedPayload);
                assertImmutableExcept(validSchemaState, corruptState, Set.of("event_json"));
                Map<String,Object> beforeUnsupported = platform(jdbc);
                deliver("unsupported-schema-fixture", corrupt, endpoint, corruptState, "DEAD", 422,
                        "SESSION_EVENT_UNSUPPORTED_SCHEMA", capture);
                assertThat(inspect(corrupt).at("/rows/0/last_error").asText()).isEqualTo("UNSUPPORTED_SCHEMA");
                Map<String,Object> afterUnsupported = platform(jdbc);
                for (String table : List.of("session_event_inbox", "session_fact_events", "sessions", "session_turns"))
                    assertThat(afterUnsupported.get(table)).isEqualTo(beforeUnsupported.get(table));
                var quarantine = jdbc.queryForMap("SELECT * FROM session_event_quarantine WHERE producer=? AND event_id=?", producer, payload(corruptState).path("event_id").asText());
                assertThat(quarantine.get("reason_code")).isEqualTo("UNSUPPORTED_SCHEMA");
                assertThat(quarantine.get("schema_version")).isEqualTo("9.9");
                assertThat(quarantine.get("system_key")).isEqualTo(system);
                assertThat(quarantine.get("session_id")).isEqualTo(payload(corruptState).path("session_id").asText());
                var backendMapper = app.getBean(ObjectMapper.class);
                var rejectedRequest = backendMapper.readValue(corruptState.at("/rows/0/event_json").asText(), SessionEventIngestRequest.class);
                assertThat(String.valueOf(quarantine.get("payload_digest"))).isEqualTo(HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(backendMapper.writeValueAsBytes(rejectedRequest))));
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_event_quarantine", Long.class)).isEqualTo(1L);
                assertThat(jdbc.queryForList("SELECT event_id FROM session_fact_events ORDER BY event_id", String.class))
                        .containsExactlyInAnyOrder(payload(original).path("event_id").asText(), payload(legacyState).path("event_id").asText());
                assertThat(jdbc.queryForList("SELECT event_id FROM session_event_inbox ORDER BY event_id", String.class))
                        .containsExactlyInAnyOrder(payload(original).path("event_id").asText(), payload(legacyState).path("event_id").asText());
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions WHERE system_key='UNKNOWN'", Long.class)).isZero();
                assertThat(sha(prepared)).isEqualTo(originalSha);
                assertThat(sha(legacy)).isEqualTo(legacySha);
                assertThat(sha(conflict)).isEqualTo(conflictSha);
                assertThat(sha(corruptBase)).isEqualTo(corruptBaseSha);
                assertThat(inspect(prepared)).isEqualTo(original);
                assertThat(capture.responses).hasSize(5);
                assertThat(OwnedIsolation.redisAttempts.get()).isZero();
                } finally {
                    // Retain actual HTTP and SQL evidence even when an assertion fails.
                    writeJson(run.resolve("platform-final.json"), platform(jdbc));
                    writeJson(run.resolve("http-responses.json"), capture.responses);
                }
            }
            completed = true;
        } finally {
            boolean restoreInterrupt = Thread.interrupted();
            try {
            boolean artifactsStable = artifactHashes.equals(verifyClasspath());
            boolean sourcesStable = sourceHashes.equals(Map.of(carrierSource.toString(), sha(carrierSource), testSource.toString(), sha(testSource)));
            var summary = new LinkedHashMap<String,Object>();
            summary.put("completed", completed && artifactsStable && sourcesStable);
            summary.put("scope", "A02-W3-1 owned fixtures; native/original14/W3-2 NOT_RUN");
            summary.put("backendPid", ProcessHandle.current().pid());
            summary.put("manifestSha256", manifestSha);
            summary.put("artifacts", artifactHashes);
            summary.put("sources", sourceHashes);
            summary.put("artifactsStable", artifactsStable);
            summary.put("sourcesStable", sourcesStable);
            summary.put("processes", processes);
            summary.put("legs", legs);
            summary.put("redisConnectionAttempts", OwnedIsolation.redisAttempts.get());
            summary.put("baseline", baseline == null ? Map.of() : baseline);
            writeJson(run.resolve("summary.json"), summary);
            assertThat(artifactsStable).isTrue();
            assertThat(sourcesStable).isTrue();
            } finally {
                if (restoreInterrupt) Thread.currentThread().interrupt();
            }
        }
    }

    private void deliver(String name, Path db, String endpoint, JsonNode before, String status,
                         int http, String code, ResponseCapture capture) throws Exception {
        String eventId = payload(before).path("event_id").asText();
        int offset = capture.responses.size();
        JsonNode sent = carrier("send", db, endpoint, null, eventId, status);
        // A fresh, read-only JVM, after the worker process has naturally exited, is the SQL oracle.
        JsonNode after = inspect(db);
        assertThat(after.at("/rows/0/status").asText()).isEqualTo(status);
        assertThat(after.at("/rows/0/attempt").asLong()).isEqualTo(before.at("/rows/0/attempt").asLong() + 1);
        assertThat(after.at("/rows/0/lease_until").asLong()).isZero();
        assertThat(after.at("/rows/0/next_attempt_at").asLong()).isZero();
        assertImmutableExcept(before, after, Set.of("status", "attempt", "next_attempt_at", "lease_until", "last_error"));
        assertThat(sent.path("calls").size()).isEqualTo(1);
        assertThat(sent.at("/calls/0/thread").asText()).isEqualTo("openjiuwen-session-event-outbox");
        assertThat(capture.responses).hasSize(offset + 1);
        Map<String,Object> response = capture.responses.get(offset);
        assertThat(response.get("httpStatus")).isEqualTo(http);
        assertThat(response.get("code")).isEqualTo(code);
        assertThat(response.get("eventId")).isEqualTo(eventId);
        assertThat(response.get("idempotencyKey")).isEqualTo(producer + ":" + eventId);
        String ingest = http == 202 ? "ACCEPTED" : http == 200 ? "DUPLICATE" : http == 422 ? "QUARANTINED" : "REJECTED";
        assertThat(response.get("ingestStatus")).isEqualTo(ingest);
        if (http < 300) {
            assertThat(sent.at("/calls/0/acknowledgedEventId").asText()).isEqualTo(eventId);
            assertThat(sent.at("/calls/0/disposition").asText()).isEqualTo(http == 202 ? "ACCEPTED" : "DUPLICATE");
            assertThat(after.at("/rows/0/last_error").isNull()).isTrue();
        } else assertThat(sent.at("/calls/0/disposition").asText()).isEqualTo("REJECTED");
        legs.add(Map.of("name", name, "before", before, "after", after, "http", response,
                "carrierPid", sent.path("pid").asLong(), "scope", name.equals("unsupported-schema-fixture") ? "corrupted owned negative fixture" : "production APIs"));
    }

    private void assertPrepared(JsonNode snapshot, String schema) throws Exception {
        assertThat(snapshot.path("rows").size()).isEqualTo(1);
        assertThat(snapshot.at("/rows/0/status").asText()).isEqualTo("PENDING");
        assertThat(snapshot.at("/rows/0/attempt").asLong()).isZero();
        assertThat(snapshot.at("/rows/0/lease_until").asLong()).isZero();
        assertThat(snapshot.path("sequenceRows").size()).isEqualTo(1);
        assertThat(snapshot.at("/sequenceRows/0/last_sequence").asLong()).isEqualTo(1);
        assertThat(payload(snapshot).path("schema_version").asText()).isEqualTo(schema);
        assertThat(payload(snapshot).path("producer").asText()).isEqualTo(producer);
        assertThat(payload(snapshot).path("sequence").asLong()).isEqualTo(1);
        assertThat(payload(snapshot).path("event_type").asText()).isEqualTo("TURN_COMPLETED");
    }

    private void assertMaterialized(JdbcTemplate jdbc, JsonNode source, String schema) throws Exception {
        JsonNode event = payload(source);
        String id = event.path("event_id").asText(), sid = event.path("session_id").asText(), turn = event.path("turn_id").asText();
        var inbox = jdbc.queryForMap("SELECT * FROM session_event_inbox WHERE producer=? AND event_id=?", producer, id);
        assertThat(inbox.get("system_key")).isEqualTo(system);
        assertThat(inbox.get("session_id")).isEqualTo(sid);
        assertThat(((Number)inbox.get("sequence_no")).longValue()).isEqualTo(event.path("sequence").asLong());
        assertThat(inbox.get("status")).isEqualTo("PROCESSED");
        var fact = jdbc.queryForMap("SELECT * FROM session_fact_events WHERE producer=? AND event_id=?", producer, id);
        assertThat(fact.get("system_key")).isEqualTo(system);
        assertThat(fact.get("session_id")).isEqualTo(sid);
        assertThat(fact.get("turn_id")).isEqualTo(turn);
        assertThat(fact.get("schema_version")).isEqualTo(schema);
        assertThat(fact.get("event_type")).isEqualTo("TURN_COMPLETED");
        assertThat(fact.get("status")).isEqualTo("COMPLETED");
        assertThat(((Number)fact.get("sequence_no")).longValue()).isEqualTo(event.path("sequence").asLong());
        assertThat(json.readTree(clobText(fact.get("safe_projection_json")))).isEqualTo(event.path("safe_projection"));
        var session = jdbc.queryForMap("SELECT * FROM sessions WHERE system_key=? AND producer=? AND session_id=?", system, producer, sid);
        // Check the existing materializer's stored projection, without expanding this to a business-session acceptance claim.
        assertThat(session.get("status")).isEqualTo("completed");
        assertThat(((Number)session.get("turn_count")).intValue()).isEqualTo(1);
        var materializedTurn = jdbc.queryForMap("SELECT * FROM session_turns WHERE system_key=? AND producer=? AND session_id=? AND turn_id=?", system, producer, sid, turn);
        assertThat(materializedTurn.get("status")).isEqualTo("completed");
        assertThat(((Number)materializedTurn.get("sequence_no")).longValue()).isEqualTo(event.path("sequence").asLong());
    }

    private void assertImmutableExcept(JsonNode before, JsonNode after, Set<String> mutable) {
        assertThat(after.path("columns")).isEqualTo(before.path("columns"));
        assertThat(after.path("schema")).isEqualTo(before.path("schema"));
        assertThat(after.path("sequenceRows")).isEqualTo(before.path("sequenceRows"));
        assertThat(after.path("rows").size()).isEqualTo(before.path("rows").size());
        var left = before.at("/rows/0").deepCopy();
        var right = after.at("/rows/0").deepCopy();
        for (String key : mutable) {
            ((com.fasterxml.jackson.databind.node.ObjectNode)left).remove(key);
            ((com.fasterxml.jackson.databind.node.ObjectNode)right).remove(key);
        }
        assertThat(right).isEqualTo(left);
    }

    private JsonNode payload(JsonNode snapshot) throws IOException {
        return json.readTree(snapshot.at("/rows/0/event_json").asText());
    }

    private Map<String,Object> platform(JdbcTemplate jdbc) throws Exception {
        var result = new LinkedHashMap<String,Object>();
        for (String table : List.of("obs_system", "obs_system_producer", "alert_rules", "session_event_inbox", "session_fact_events", "sessions", "session_turns", "session_event_quarantine", "reliable_fact_outbox")) {
            List<Map<String,Object>> rows = new ArrayList<>();
            for (var row : jdbc.queryForList("SELECT * FROM " + table + " ORDER BY 1")) {
                Map<String,Object> safe = new LinkedHashMap<>();
                for (var item : row.entrySet()) {
                    Object value = item.getValue();
                    safe.put(item.getKey(), value instanceof Clob ? clobText(value) : value instanceof java.util.Date ? value.toString() : value);
                }
                rows.add(safe);
            }
            result.put(table, rows);
        }
        return result;
    }

    /** Logical SQL oracle: hash every complete normalized row; never report raw auth/security values. */
    private Map<String,Object> wholePlatform(JdbcTemplate jdbc) throws Exception {
        var tables = new LinkedHashMap<String,Object>();
        try (var connection = jdbc.getDataSource().getConnection()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            List<String> names = new ArrayList<>();
            try (var statement = connection.createStatement(); var rows = statement.executeQuery(
                    "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=CURRENT_SCHEMA() AND TABLE_TYPE='BASE TABLE' ORDER BY TABLE_NAME")) {
                while (rows.next()) names.add(rows.getString(1));
            }
            assertThat(names).as("actual owned public base tables").isNotEmpty();
            for (String name : names) {
                List<Map<String,Object>> columns = new ArrayList<>();
                List<String> rowHashes = new ArrayList<>();
                String quotedName = "\"" + name.replace("\"", "\"\"") + "\"";
                try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT * FROM " + quotedName)) {
                    var metadata = rows.getMetaData();
                    for (int column = 1; column <= metadata.getColumnCount(); column++) {
                        columns.add(Map.of("name", metadata.getColumnLabel(column), "jdbcType", metadata.getColumnType(column),
                                "typeName", metadata.getColumnTypeName(column), "precision", metadata.getPrecision(column),
                                "scale", metadata.getScale(column), "nullable", metadata.isNullable(column)));
                    }
                    while (rows.next()) {
                        var row = new LinkedHashMap<String,Object>();
                        for (int column = 1; column <= metadata.getColumnCount(); column++)
                            row.put(metadata.getColumnLabel(column), normalizedJdbcValue(rows.getObject(column)));
                        String canonicalRow = json.writer().with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                                .writeValueAsString(row);
                        assertThat(canonicalRow.contains(token)).as("SQL row must not contain the ingest token").isFalse();
                        rowHashes.add(bytesSha(canonicalRow.getBytes(StandardCharsets.UTF_8)));
                    }
                }
                Collections.sort(rowHashes); // Preserve duplicate hashes and row count; do not reduce to a set.
                tables.put(name, Map.of("columns", columns, "rowCount", rowHashes.size(), "rowSha256", rowHashes));
            }
            connection.commit();
        }
        var snapshot = new LinkedHashMap<String,Object>();
        snapshot.put("scope", "all current public BASE TABLE metadata and complete normalized-row SHA-256 multisets; no raw security rows, engine-file or internal-sequence claim");
        snapshot.put("tables", tables);
        assertThat(json.writeValueAsString(snapshot).contains(token)).as("SQL evidence must not contain the ingest token").isFalse();
        return snapshot;
    }

    private static Object normalizedJdbcValue(Object value) throws Exception {
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Byte
                || value instanceof Short || value instanceof Integer || value instanceof Long) return value;
        if (value instanceof Character c) return c.toString();
        if (value instanceof byte[] bytes) return Map.of("valueType", "bytes", "hex", HexFormat.of().formatHex(bytes));
        if (value instanceof Clob clob) return Map.of("valueType", "clob", "text", clob.getSubString(1, Math.toIntExact(clob.length())));
        if (value instanceof java.sql.Blob blob) return Map.of("valueType", "blob", "hex", HexFormat.of().formatHex(blob.getBytes(1, Math.toIntExact(blob.length()))));
        if (value instanceof java.sql.SQLXML xml) return Map.of("valueType", "sqlxml", "text", xml.getString());
        if (value instanceof java.sql.Timestamp timestamp) return Map.of("valueType", "timestamp", "text", timestamp.toLocalDateTime().toString());
        if (value instanceof java.sql.Date date) return Map.of("valueType", "date", "text", date.toLocalDate().toString());
        if (value instanceof java.sql.Time time) return Map.of("valueType", "time", "text", time.toLocalTime().toString(), "epochMillis", time.getTime());
        if (value instanceof java.util.Date date) return Map.of("valueType", "date-epoch", "epochMillis", date.getTime());
        if (value instanceof java.time.temporal.TemporalAccessor temporal) return Map.of("valueType", temporal.getClass().getName(), "text", temporal.toString());
        if (value instanceof java.math.BigDecimal decimal) return Map.of("valueType", "decimal", "text", decimal.toPlainString());
        if (value instanceof java.math.BigInteger integer) return Map.of("valueType", "big-integer", "text", integer.toString());
        if (value instanceof Double number) {
            if (!Double.isFinite(number)) throw new java.sql.SQLException("UNSUPPORTED_NONFINITE_JDBC_DOUBLE");
            return Map.of("valueType", "double", "hex", Double.toHexString(number));
        }
        if (value instanceof Float number) {
            if (!Float.isFinite(number)) throw new java.sql.SQLException("UNSUPPORTED_NONFINITE_JDBC_FLOAT");
            return Map.of("valueType", "float", "hex", Float.toHexString(number));
        }
        if (value instanceof UUID uuid) return Map.of("valueType", "uuid", "text", uuid.toString());
        if (value instanceof java.sql.RowId rowId) return Map.of("valueType", "row-id", "hex", HexFormat.of().formatHex(rowId.getBytes()));
        if (value instanceof java.sql.Array array) return Map.of("valueType", "sql-array", "baseType", array.getBaseTypeName(), "values", normalizedJdbcValue(array.getArray()));
        if (value.getClass().isArray()) {
            List<Object> elements = new ArrayList<>();
            for (int index = 0; index < java.lang.reflect.Array.getLength(value); index++)
                elements.add(normalizedJdbcValue(java.lang.reflect.Array.get(value,index)));
            return elements;
        }
        throw new java.sql.SQLException("UNSUPPORTED_JDBC_VALUE_TYPE:" + value.getClass().getName());
    }

    private ServletWebServerApplicationContext start(String url) {
        OwnedIsolation.redisAttempts.set(0);
        return (ServletWebServerApplicationContext)new SpringApplicationBuilder(ObservabilityBackendApplication.class, OwnedIsolation.class)
                .initializers(app -> app.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-worker-secrets", Map.of(
                        "OBS_INGEST_TOKEN", token, "OBS_BOOTSTRAP_ADMIN_USERNAME", "owned-worker-admin", "OBS_BOOTSTRAP_ADMIN_PASSWORD", "Owned-" + UUID.randomUUID() + "!Aa9"))))
                .run("--server.port=0", "--server.address=127.0.0.1", "--management.server.port=0", "--spring.datasource.url=" + url,
                        "--spring.jpa.hibernate.ddl-auto=none", "--spring.sql.init.mode=never", "--management.health.redis.enabled=false",
                        "--spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration,org.springframework.boot.autoconfigure.data.redis.RedisReactiveAutoConfiguration,org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration",
                        "--observability.demo.seed-business-events=false", "--observability.alerts.scheduler-enabled=false",
                        "--observability.lifecycle.reliable-fact.retry.enabled=false", "--observability.metrics.legacy-snapshot-sync.enabled=false",
                        "--observability.studio.reader.enabled=false", "--observability.metrics.legacy-realtime-warmup.enabled=false",
                        "--observability.metrics.cache.enabled=false", "--observability.metrics.query-source=sql",
                        "--observability.retention.days=0", "--observability.session.identity-migration.run-on-startup=false");
    }

    private void assertIsolation(ServletWebServerApplicationContext app, JdbcTemplate jdbc, String url) throws Exception {
        assertThat(app.getEnvironment().getProperty("spring.datasource.url")).isEqualTo(url);
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL().split(";", 2)[0]).isEqualTo(url.split(";", 2)[0]);
        }
        assertThat(app.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class)).isEmpty();
        app.getBeansOfType(ScheduledTaskHolder.class).values().forEach(holder -> assertThat(holder.getScheduledTasks()).isEmpty());
        assertThat(app.getBean(RedisConnectionFactory.class).getClass().getName()).doesNotContain("Lettuce");
        var security = app.getBean("springSecurityFilterChain", org.springframework.security.web.FilterChainProxy.class);
        assertThat(security.getFilterChains().stream().flatMap(chain -> chain.getFilters().stream())
                .anyMatch(filter -> filter instanceof com.observability.security.IngestTokenFilter)).isTrue();
        for (Class<?> type : List.of(SessionEventIngestController.class, SessionEventIngestService.class, SessionMaterializer.class,
                IngestMutationCoordinator.class, JpaSystemDirectory.class, SessionInboxEventRepository.class, SessionFactEventRepository.class))
            assertThat(Mockito.mockingDetails(app.getBean(type)).isMock()).as("real " + type.getSimpleName()).isFalse();
    }

    private void compileCarrier() throws Exception {
        verifyClasspath();
        List<String> arguments = List.of("--release", "17", "-proc:none", "-encoding", "UTF-8", "-cp", classpath, "-d", slash(compiled), slash(carrierSource));
        runTool("javac", arguments, "compile");
        verifyClasspath();
    }

    private JsonNode inspect(Path db) throws Exception { return carrier("inspect", db, null, null, null, null).path("snapshot"); }

    private JsonNode carrier(String mode, Path db, String endpoint, String session, String event, String expected) throws Exception {
        verifyClasspath();
        String label = String.format("%02d-%s", processes.size(), mode);
        Path config = run.resolve(label + ".properties"), receipt = run.resolve(label + "-receipt.json");
        var properties = new Properties();
        properties.setProperty("mode", mode);
        properties.setProperty("ownedRoot", run.toString());
        properties.setProperty("database", db.toString());
        properties.setProperty("receipt", receipt.toString());
        properties.setProperty("producer", producer);
        properties.setProperty("classpathManifest", manifest.toString());
        properties.setProperty("classpathManifestSha256", manifestSha);
        if (endpoint != null) { properties.setProperty("endpoint", endpoint); properties.setProperty("token", token); }
        if (session != null) properties.setProperty("session", session);
        if (event != null) properties.setProperty("eventId", event);
        if (expected != null) properties.setProperty("expectedStatus", expected);
        try (var output = Files.newOutputStream(config, StandardOpenOption.CREATE_NEW)) { properties.store(output, "owned ephemeral carrier config; never copy into reports"); }
        try {
            runTool("java", List.of("-cp", slash(compiled) + System.getProperty("path.separator") + classpath, CARRIER, slash(config)), label);
        } finally {
            boolean restoreInterrupt = Thread.interrupted();
            try {
                // Preserve the config if cleanup could not confirm the child's exit.
                if (lastStartedProcess == null || !lastStartedProcess.isAlive()) Files.deleteIfExists(config);
            } finally {
                if (restoreInterrupt) Thread.currentThread().interrupt();
            }
        }
        verifyClasspath();
        JsonNode result = json.readTree(Files.readAllBytes(receipt));
        assertThat(result.path("pid").asLong()).isEqualTo(((Number)processes.get(processes.size()-1).get("pid")).longValue());
        return result;
    }

    private static boolean isClosedFixture(Path path) {
        for (String suffix : List.of("-wal","-shm","-journal")) if (Files.exists(Path.of(path + suffix))) return false;
        return true;
    }
    private static void assertClosedFixture(Path path) { assertThat(isClosedFixture(path)).as("coherent closed owned seed without sidecars").isTrue(); }

    private OwnedChild startStepChild(String client, String caseNonce, Path db, String endpoint, String event, long lease,
                                      JsonNode origins, JsonNode artifacts) throws Exception {
        verifyClasspath();
        String nonce = UUID.randomUUID().toString(), label = "step-" + client + "-" + nonce;
        Path config = run.resolve(label + ".properties"), args = run.resolve(label + ".args"), log = run.resolve(label + ".log");
        Path receipt = run.resolve(label + "-receipt.json");
        var properties = new Properties();
        properties.setProperty("mode","hold-single-step"); properties.setProperty("ownedRoot",run.toString());
        properties.setProperty("database",db.toString()); properties.setProperty("receipt",receipt.toString());
        properties.setProperty("producer",producer); properties.setProperty("eventId",event); properties.setProperty("endpoint",endpoint); properties.setProperty("token",token);
        properties.setProperty("client",client); properties.setProperty("nonce",nonce); properties.setProperty("caseNonce",caseNonce);
        properties.setProperty("classpathManifest",manifest.toString()); properties.setProperty("classpathManifestSha256",manifestSha);
        if (client.equals("B")) properties.setProperty("advancePastLease",Long.toString(lease));
        for (String field : List.of("heldMarker","heldReady","heldSignal","release","releaseSignal","afterMarker","afterReady","afterSignal"))
            properties.setProperty(field,run.resolve(label + "-" + field).toString());
        try (var output = Files.newOutputStream(config,StandardOpenOption.CREATE_NEW)) { properties.store(output,"owned B2 temporary credential config"); }
        List<String> arguments = List.of("-cp",slash(compiled) + System.getProperty("path.separator") + classpath,CARRIER,slash(config));
        List<String> quoted = new ArrayList<>();
        for (String argument : arguments) { assertThat(argument).doesNotContain("\n","\r","\"","\\"); quoted.add("\"" + argument + "\""); }
        Files.writeString(args,String.join("\n",quoted) + "\n",StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        Path exe = safeFile(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java"));
        String exeSha = sha(exe), argsSha = sha(args);
        var builder = new ProcessBuilder(exe.toString(),"@" + slash(args)).directory(run.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().keySet().removeIf(key -> Set.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","CLASSPATH").contains(key.toUpperCase(Locale.ROOT)));
        Process process;
        try { process = builder.start(); }
        catch (Exception failedStart) { Files.deleteIfExists(config); throw failedStart; }
        return new OwnedChild(process,client,caseNonce,nonce,event,config,receipt,log,properties,origins,artifacts,exeSha,argsSha);
    }

    /** B2 owns each real handle separately. This does not reuse the single-child lastStartedProcess field. */
    private final class OwnedChild implements AutoCloseable {
        final Process process;
        final String client,caseNonce,nonce,event;
        final Path config,receipt,log,heldMarker,heldReady,heldSignal,releaseFile,releaseSignal,afterMarker,afterReady,afterSignal;
        final JsonNode origins,artifacts;
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(110);
        final Map<String,Object> lifecycle = Collections.synchronizedMap(new LinkedHashMap<>());
        String heldSha;
        boolean released;
        OwnedChild(Process process, String client, String caseNonce, String nonce, String event, Path config, Path receipt, Path log,
                   Properties properties, JsonNode origins, JsonNode artifacts, String exeSha, String argsSha) {
            this.process=process; this.client=client; this.caseNonce=caseNonce; this.nonce=nonce; this.event=event;
            this.config=config; this.receipt=receipt; this.log=log; this.origins=origins; this.artifacts=artifacts;
            heldMarker=Path.of(properties.getProperty("heldMarker")); heldReady=Path.of(properties.getProperty("heldReady")); heldSignal=Path.of(properties.getProperty("heldSignal"));
            releaseFile=Path.of(properties.getProperty("release")); releaseSignal=Path.of(properties.getProperty("releaseSignal"));
            afterMarker=Path.of(properties.getProperty("afterMarker")); afterReady=Path.of(properties.getProperty("afterReady")); afterSignal=Path.of(properties.getProperty("afterSignal"));
            lifecycle.put("tool","java"); lifecycle.put("label","step-" + client); lifecycle.put("pid",process.pid()); lifecycle.put("nonce",nonce); lifecycle.put("caseNonce",caseNonce);
            lifecycle.put("exit",null); lifecycle.put("exitObserved",false); lifecycle.put("forcedCleanup",false); lifecycle.put("timedOut",false); lifecycle.put("interrupted",false); lifecycle.put("cleanupFailed",false);
            lifecycle.put("executableSha256",exeSha); lifecycle.put("argfileSha256",argsSha); lifecycle.put("configPath",config.toString()); lifecycle.put("logPath",log.toString());
            lifecycle.put("deadlineNanos",deadline); processes.add(lifecycle);
        }
        JsonNode readPhase(String phase) throws Exception {
            boolean held = phase.equals("HOLDING_REAL_RECEIPT");
            Path signal = held ? heldSignal : afterSignal, marker = held ? heldMarker : afterMarker, ready = held ? heldReady : afterReady;
            awaitSignal(signal);
            byte[] bytes = Files.readAllBytes(safeFile(marker));
            assertThat(new String(bytes,StandardCharsets.UTF_8).contains(token)).isFalse();
            JsonNode data = json.readTree(bytes), published = json.readTree(Files.readAllBytes(safeFile(ready)));
            verifyIdentity(data,phase); verifyIdentity(published,phase);
            assertThat(published.path("markerSha256").asText()).isEqualTo(bytesSha(bytes));
            assertThat(data.path("classOrigins")).isEqualTo(origins); assertThat(data.path("artifacts")).isEqualTo(artifacts);
            if (held) {
                heldSha = bytesSha(bytes);
                assertThat(data.at("/receipt/acknowledgedEventId").asText()).isEqualTo(event);
                assertThat(data.at("/receipt/disposition").asText()).isEqualTo(client.equals("A") ? "ACCEPTED" : "DUPLICATE");
                assertThat(bytesSha(data.at("/claim/rows/0/event_json").asText().getBytes(StandardCharsets.UTF_8))).isEqualTo(data.path("bodySha256").asText());
            } else {
                assertThat(data.path("publicReturn").isIntegralNumber()).isTrue(); assertThat(data.path("outboxClosed").isBoolean()).isTrue();
                assertThat(data.path("outboxClosed").asBoolean()).isFalse();
                assertThat(data.path("releasedRealReceipt").isBoolean()).isTrue(); assertThat(data.path("releasedRealReceipt").asBoolean()).isTrue();
            }
            lifecycle.put("phase",phase); lifecycle.put(held ? "heldMarkerSha256" : "afterMarkerSha256",bytesSha(bytes));
            verifyClasspath(); return data;
        }
        void verifyIdentity(JsonNode value, String phase) {
            assertThat(value.path("version").asText()).isEqualTo("owned-session-step/v1");
            assertThat(value.path("phase").asText()).isEqualTo(phase);
            assertThat(value.path("pid").isIntegralNumber()).isTrue(); assertThat(value.path("pid").asLong()).isEqualTo(process.pid());
            assertThat(value.path("parentPid").asLong()).isEqualTo(ProcessHandle.current().pid());
            for (var entry : Map.of("caseNonce",caseNonce,"nonce",nonce,"client",client,"eventId",event,"producer",producer,"classpathManifestSha256",manifestSha).entrySet()) {
                assertThat(value.path(entry.getKey()).isTextual()).isTrue(); assertThat(value.path(entry.getKey()).asText()).isEqualTo(entry.getValue());
            }
        }
        void awaitSignal(Path signal) throws Exception {
            try (var watcher = FileSystems.getDefault().newWatchService()) {
                run.register(watcher,StandardWatchEventKinds.ENTRY_CREATE);
                while (!Files.exists(signal)) {
                    if (!process.isAlive()) { recordExit(); throw new AssertionError("OWNED_STEP_EXITED_BEFORE_PHASE: " + client); }
                    long remaining = deadline-System.nanoTime();
                    if (remaining <= 0) { lifecycle.put("timedOut",true); throw new AssertionError("OWNED_STEP_PHASE_TIMEOUT: " + client); }
                    var key = watcher.poll(Math.min(remaining,TimeUnit.SECONDS.toNanos(5)),TimeUnit.NANOSECONDS);
                    if (key != null) { key.pollEvents(); assertThat(key.reset()).isTrue(); }
                }
            } catch (InterruptedException interrupted) { lifecycle.put("interrupted",true); Thread.currentThread().interrupt(); throw interrupted; }
        }
        void release(boolean cleanup) throws Exception {
            if (released) return;
            if (heldSha == null) readPhase("HOLDING_REAL_RECEIPT");
            var control = new LinkedHashMap<String,Object>();
            control.put("version","owned-session-step/v1"); control.put("phase","RELEASE_REAL_RECEIPT");
            control.put("caseNonce",caseNonce); control.put("nonce",nonce); control.put("client",client); control.put("eventId",event); control.put("producer",producer);
            control.put("classpathManifestSha256",manifestSha); control.put("pid",process.pid()); control.put("parentPid",ProcessHandle.current().pid()); control.put("heldMarkerSha256",heldSha);
            forceControl(releaseFile,json.writeValueAsBytes(control)); forceControl(releaseSignal,new byte[0]);
            released=true; lifecycle.put("releaseAsCleanup",cleanup); lifecycle.put("releaseSha256",sha(releaseFile));
        }
        void awaitNatural() throws Exception {
            try {
                long remaining=deadline-System.nanoTime();
                if (remaining <= 0 || !process.waitFor(remaining,TimeUnit.NANOSECONDS)) { lifecycle.put("timedOut",true); throw new AssertionError("OWNED_STEP_EXIT_TIMEOUT: " + client); }
                recordExit();
                assertThat(lifecycle).containsEntry("exit",0).containsEntry("forcedCleanup",false).containsEntry("interrupted",false).containsEntry("timedOut",false);
                JsonNode actual=json.readTree(Files.readAllBytes(safeFile(receipt)));
                assertThat(actual.path("pid").asLong()).isEqualTo(process.pid()); assertThat(actual.path("publicReturn").asInt()).isEqualTo(1);
                verifyClasspath();
            } catch (InterruptedException interrupted) { lifecycle.put("interrupted",true); Thread.currentThread().interrupt(); throw interrupted; }
            finally {
                boolean restoreInterrupt=Thread.interrupted();
                try { if (!process.isAlive()) Files.deleteIfExists(config); }
                finally { if (restoreInterrupt) Thread.currentThread().interrupt(); }
            }
        }
        void recordExit() throws Exception {
            if (!process.isAlive()) {
                lifecycle.put("exit",process.exitValue()); lifecycle.put("exitObserved",true); lifecycle.put("logSha256",sha(log));
                assertThat(Files.readString(log).contains(token)).as("owned step log cannot contain credential").isFalse();
            }
        }
        public void close() throws Exception {
            boolean interrupted=Thread.interrupted(); Throwable releaseFailure=null;
            try {
                if (process.isAlive() && !released && Files.exists(heldSignal)) {
                    try { release(true); } catch (Throwable failedRelease) { releaseFailure=failedRelease; lifecycle.put("cleanupReleaseFailure",failedRelease.getClass().getSimpleName()); }
                }
                long grace=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while (process.isAlive() && System.nanoTime()<grace) {
                    try { process.waitFor(grace-System.nanoTime(),TimeUnit.NANOSECONDS); } catch (InterruptedException again) { interrupted=true; lifecycle.put("interrupted",true); }
                }
                if (process.isAlive()) { lifecycle.put("forcedCleanup",true); process.destroyForcibly(); }
                long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                while (process.isAlive() && System.nanoTime()<end) {
                    try { process.waitFor(end-System.nanoTime(),TimeUnit.NANOSECONDS); } catch (InterruptedException again) { interrupted=true; lifecycle.put("interrupted",true); }
                }
                lifecycle.put("cleanupFailed",process.isAlive());
                assertThat(process.isAlive()).as("owned step must exit after bounded cleanup: " + process.pid()).isFalse();
                recordExit(); Files.deleteIfExists(config);
                if (releaseFailure instanceof Exception failed) throw failed;
                if (releaseFailure instanceof Error failed) throw failed;
            } finally { lifecycle.put("cleanupFailed",process.isAlive()); if (interrupted) Thread.currentThread().interrupt(); }
        }
    }
    private static void forceControl(Path path, byte[] bytes) throws Exception {
        try (var channel=java.nio.channels.FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
            var buffer=java.nio.ByteBuffer.wrap(bytes); while (buffer.hasRemaining()) channel.write(buffer); channel.force(true);
        }
    }
    private void closeOwnedChildren(OwnedChild... children) throws Exception {
        Throwable first=null; boolean interrupted=Thread.interrupted();
        for (OwnedChild child : children) if (child != null) {
            try { child.close(); } catch (Throwable failedClose) { if (first == null) first=failedClose; else first.addSuppressed(failedClose); }
            finally { interrupted |= Thread.interrupted(); }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (first instanceof Exception failed) throw failed;
        if (first instanceof Error failed) throw failed;
    }

    private void runTool(String tool, List<String> arguments, String label) throws Exception {
        Map<String,Object> lifecycle = runOwnedTool(tool,arguments,label);
        assertThat((Integer)lifecycle.get("exit")).as("actual child exit; inspect " + run.resolve(label + ".log")).isZero();
    }

    private Map<String,Object> runOwnedTool(String tool, List<String> arguments, String label) throws Exception {
        Path exe = safeFile(Path.of(System.getProperty("java.home"), "bin", tool + (System.getProperty("os.name").startsWith("Windows") ? ".exe" : "")));
        Path argfile = run.resolve(label + ".args"), log = run.resolve(label + ".log");
        List<String> quoted = new ArrayList<>();
        for (String argument : arguments) {
            assertThat(argument).doesNotContain("\n", "\r", "\"", "\\");
            quoted.add("\"" + argument + "\"");
        }
        Files.writeString(argfile, String.join("\n", quoted) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        var builder = new ProcessBuilder(exe.toString(), "@" + slash(argfile)).directory(run.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().keySet().removeIf(key -> Set.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH").contains(key.toUpperCase(Locale.ROOT)));
        String executableSha = sha(exe), argfileSha = sha(argfile);
        var process = builder.start();
        lastStartedProcess = process; // Exact owned handle for the independent interruption control.
        var lifecycle = new LinkedHashMap<String,Object>();
        lifecycle.put("tool", tool); lifecycle.put("label", label); lifecycle.put("pid", process.pid());
        lifecycle.put("executableSha256", executableSha); lifecycle.put("argfileSha256", argfileSha);
        lifecycle.put("exit", null); // Only an observed real exit may replace this value.
        processes.add(lifecycle);
        boolean timedOut = false, interrupted = false, forcedCleanup = false, exitObserved = false;
        boolean credentialInOutput = false;
        Integer exit = null;
        InterruptedException interruption = null;
        Exception auditFailure = null;
        RuntimeException cleanupFailure = null;
        try {
            timedOut = !process.waitFor(45, TimeUnit.SECONDS);
        } catch (InterruptedException actualInterruption) {
            interrupted = true;
            interruption = actualInterruption;
        } finally {
            // Do not let a pending interrupt prevent cleanup or its evidence. Restore it only after both.
            interrupted |= Thread.interrupted();
            if (process.isAlive()) {
                forcedCleanup = true;
                try { process.destroyForcibly(); }
                catch (RuntimeException failedCleanup) { cleanupFailure = failedCleanup; }
            }
            long cleanupDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (process.isAlive()) {
                long remaining = cleanupDeadline - System.nanoTime();
                if (remaining <= 0) break;
                try { process.waitFor(remaining, TimeUnit.NANOSECONDS); }
                catch (InterruptedException cleanupInterruption) {
                    interrupted = true;
                    if (interruption == null) interruption = cleanupInterruption;
                }
            }
            exitObserved = !process.isAlive();
            if (exitObserved) exit = process.exitValue();
            lifecycle.put("exit", exit);
            lifecycle.put("exitObserved", exitObserved);
            lifecycle.put("timedOut", timedOut);
            lifecycle.put("forcedCleanup", forcedCleanup);
            lifecycle.put("cleanupFailed", !exitObserved || cleanupFailure != null);
            if (cleanupFailure != null) lifecycle.put("cleanupFailureType", cleanupFailure.getClass().getSimpleName());
            try {
                if (exitObserved) {
                    lifecycle.put("logSha256", sha(log));
                    credentialInOutput = Files.readString(log).contains(token);
                }
            } catch (Exception failedAudit) {
                auditFailure = failedAudit;
                lifecycle.put("auditFailureType", failedAudit.getClass().getSimpleName());
            } finally {
                interrupted |= Thread.interrupted();
                lifecycle.put("interrupted", interrupted);
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
        assertThat(exitObserved).as("owned child did not exit within bounded cleanup; PID " + process.pid()).isTrue();
        if (cleanupFailure != null) throw cleanupFailure;
        if (interrupted) {
            if (interruption == null) interruption = new InterruptedException("OWNED_CHILD_WAIT_INTERRUPTED");
            if (auditFailure != null) interruption.addSuppressed(auditFailure);
            throw interruption;
        }
        if (auditFailure != null) throw auditFailure;
        assertThat(credentialInOutput).as("child output must not contain credential").isFalse();
        assertThat(timedOut).as("owned child timeout: " + label).isFalse();
        return lifecycle;
    }

    /** Only these two typed halt contracts can accept a nonzero exit. The default runner still requires zero. */
    private JsonNode haltCarrier(ExpectedHalt expected, Path db, String endpoint, HaltBinding binding) throws Exception {
        verifyClasspath();
        String label = String.format("%02d-%s",processes.size(),expected.mode);
        Path config = run.resolve(label + ".properties"), normalReceipt = run.resolve(label + "-receipt.json");
        Path marker = run.resolve(label + "-halt.json"), ready = run.resolve(label + "-ready.json");
        var properties = new Properties();
        properties.setProperty("mode",expected.mode); properties.setProperty("ownedRoot",run.toString());
        properties.setProperty("database",db.toString()); properties.setProperty("receipt",normalReceipt.toString());
        properties.setProperty("producer",producer); properties.setProperty("eventId",binding.eventId());
        properties.setProperty("endpoint",endpoint); properties.setProperty("token",token);
        properties.setProperty("marker",marker.toString()); properties.setProperty("haltReady",ready.toString()); properties.setProperty("nonce",binding.nonce());
        properties.setProperty("classpathManifest",manifest.toString()); properties.setProperty("classpathManifestSha256",manifestSha);
        try (var output = Files.newOutputStream(config,StandardOpenOption.CREATE_NEW)) { properties.store(output,"owned ephemeral halt config; never report credential"); }
        try {
            Map<String,Object> lifecycle = runOwnedTool("java",List.of("-cp",slash(compiled) + System.getProperty("path.separator") + classpath,CARRIER,slash(config)),label);
            assertThat(lifecycle).containsEntry("exit",expected.code).containsEntry("exitObserved",true).containsEntry("forcedCleanup",false)
                    .containsEntry("timedOut",false).containsEntry("interrupted",false).containsEntry("cleanupFailed",false);
            assertThat(lifecycle).doesNotContainKey("auditFailureType");
            assertThat(Files.exists(normalReceipt)).as("a halt cannot emit a normal completion receipt").isFalse();
            byte[] markerBytes = Files.readAllBytes(safeFile(marker));
            assertThat(new String(markerBytes,StandardCharsets.UTF_8).contains(token)).as("halt marker cannot contain credential").isFalse();
            JsonNode observed = json.readTree(markerBytes), published = json.readTree(Files.readAllBytes(safeFile(ready)));
            validateHaltMarker(markerBytes,observed,published,expected,binding,((Number)lifecycle.get("pid")).longValue());
            verifyClasspath();
            lifecycle.put("haltObservation","EXPECTED_HALT_OBSERVED");
            lifecycle.put("expectedHalt",expected.name()); lifecycle.put("markerSha256",bytesSha(markerBytes)); lifecycle.put("readySha256",sha(ready));
            lastHaltReady = published; lastHaltLifecycle = lifecycle;
            return observed;
        } finally {
            boolean restoreInterrupt = Thread.interrupted();
            try { if (lastStartedProcess == null || !lastStartedProcess.isAlive()) Files.deleteIfExists(config); }
            finally { if (restoreInterrupt) Thread.currentThread().interrupt(); }
        }
    }

    /** Pure validation: actual OS PID/exit is supplied only by the owned runner, never by the marker. */
    private void validateHaltMarker(byte[] bytes, JsonNode marker, JsonNode ready, ExpectedHalt expected, HaltBinding binding, long actualPid) {
        assertThat(fieldNames(marker)).containsExactlyInAnyOrder("version","phase","haltCode","nonce","pid","parentPid","eventId","producer",
                "bodySha256","thread","httpAttempted","claim","receipt","classpathManifestSha256","artifacts","classOrigins");
        assertThat(fieldNames(ready)).containsExactlyInAnyOrder("version","nonce","pid","parentPid","phase","haltCode","markerSha256");
        assertThat(marker.path("version").asText()).isEqualTo("owned-session-worker-halt/v1");
        assertThat(ready.path("version").asText()).isEqualTo("owned-session-worker-halt-ready/v1");
        for (String field : List.of("version","eventId","producer","bodySha256","thread","classpathManifestSha256"))
            assertThat(marker.path(field).isTextual()).as("typed marker field " + field).isTrue();
        for (JsonNode value : List.of(marker,ready)) {
            assertThat(value.path("phase").isTextual()).isTrue(); assertThat(value.path("phase").asText()).isEqualTo(expected.phase);
            assertThat(value.path("nonce").isTextual()).isTrue(); assertThat(value.path("nonce").asText()).isEqualTo(binding.nonce());
            assertThat(value.path("pid").isIntegralNumber()).isTrue(); assertThat(value.path("pid").asLong()).isEqualTo(actualPid);
            assertThat(value.path("parentPid").isIntegralNumber()).isTrue(); assertThat(value.path("parentPid").asLong()).isEqualTo(ProcessHandle.current().pid());
            assertThat(value.path("haltCode").isIntegralNumber()).isTrue(); assertThat(value.path("haltCode").asInt()).isEqualTo(expected.code);
        }
        assertThat(ready.path("markerSha256").isTextual()).isTrue(); assertThat(ready.path("markerSha256").asText()).isEqualTo(bytesSha(bytes));
        assertThat(marker.path("eventId").asText()).isEqualTo(binding.eventId()); assertThat(marker.path("producer").asText()).isEqualTo(binding.producer());
        assertThat(marker.path("bodySha256").asText()).isEqualTo(binding.bodySha256());
        assertThat(marker.path("classpathManifestSha256").asText()).isEqualTo(manifestSha);
        assertThat(marker.path("artifacts")).isEqualTo(binding.artifacts()); assertThat(marker.path("classOrigins")).isEqualTo(binding.classOrigins());
        assertThat(marker.path("thread").asText()).isEqualTo("openjiuwen-session-event-outbox");
        assertThat(marker.path("httpAttempted").isBoolean()).isTrue();
        assertThat(marker.path("httpAttempted").asBoolean()).isEqualTo(expected == ExpectedHalt.AFTER_ACCEPTED);
        JsonNode claim = marker.path("claim");
        assertThat(claim.path("rows").size()).isEqualTo(1); assertThat(claim.path("sequenceRows").size()).isEqualTo(1);
        assertThat(claim.at("/rows/0/status").isTextual()).isTrue(); assertThat(claim.at("/rows/0/attempt").isIntegralNumber()).isTrue();
        assertThat(claim.at("/rows/0/lease_until").isIntegralNumber()).isTrue(); assertThat(claim.at("/rows/0/event_json").isTextual()).isTrue();
        assertThat(claim.at("/rows/0/status").asText()).isEqualTo("IN_FLIGHT"); assertThat(claim.at("/rows/0/attempt").asLong()).isEqualTo(1);
        assertThat(claim.at("/rows/0/lease_until").asLong()).isPositive();
        assertThat(bytesSha(claim.at("/rows/0/event_json").asText().getBytes(StandardCharsets.UTF_8))).isEqualTo(binding.bodySha256());
        assertImmutableExcept(binding.original(),claim,Set.of("status","attempt","next_attempt_at","lease_until","last_error"));
        if (expected == ExpectedHalt.BEFORE_HTTP) assertThat(marker.path("receipt").isNull()).isTrue();
        else {
            assertThat(fieldNames(marker.path("receipt"))).containsExactlyInAnyOrder("disposition","acknowledgedEventId","reason");
            assertThat(marker.at("/receipt/disposition").isTextual()).isTrue(); assertThat(marker.at("/receipt/acknowledgedEventId").isTextual()).isTrue();
            assertThat(marker.at("/receipt/disposition").asText()).isEqualTo("ACCEPTED");
            assertThat(marker.at("/receipt/acknowledgedEventId").asText()).isEqualTo(binding.eventId()); assertThat(marker.at("/receipt/reason").isNull()).isTrue();
        }
    }

    private void validateMalformedHaltMarkers(ExpectedHalt expected, HaltBinding binding, JsonNode marker, JsonNode ready, long pid) throws Exception {
        List<String> mutations = new ArrayList<>();
        for (String field : List.of("phase","nonce","pid","parentPid","haltCode","eventId","producer","bodySha256","classpathManifestSha256")) {
            var bad = marker.deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode)bad).put(field,"INVALID_TEST_MARKER_FIELD");
            byte[] bytes = json.writeValueAsBytes(bad);
            var badReady = ready.deepCopy(); ((com.fasterxml.jackson.databind.node.ObjectNode)badReady).put("markerSha256",bytesSha(bytes));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> validateHaltMarker(bytes,bad,badReady,expected,binding,pid)).isInstanceOf(AssertionError.class);
            mutations.add(field);
        }
        var badReady = ready.deepCopy(); ((com.fasterxml.jackson.databind.node.ObjectNode)badReady).put("markerSha256","0".repeat(64));
        byte[] bytes = json.writeValueAsBytes(marker);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> validateHaltMarker(bytes,marker,badReady,expected,binding,pid)).isInstanceOf(AssertionError.class);
        mutations.add("ready.markerSha256");
        writeJson(run.resolve("marker-validator-negatives.json"),Map.of("scope","pure marker validation, no product RED or extra JVM","rejectedFields",mutations));
    }

    private JsonNode canonicalArtifactBindings() throws Exception {
        Map<String,String> bindings = new LinkedHashMap<>();
        for (var artifact : artifactHashes.entrySet()) bindings.put(Path.of(artifact.getKey()).toRealPath().toString(),artifact.getValue());
        return json.valueToTree(bindings);
    }

    private JsonNode sealedClassOrigins() throws Exception {
        Map<String,Object> origins = new LinkedHashMap<>();
        for (String type : List.of("com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.SessionEventOutbox",
                "com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.HttpSessionEventTransport",
                "com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.InputTurnBoundaryFactory",
                "com.openjiuwen.service.spec.dto.ServeRequest","com.fasterxml.jackson.databind.ObjectMapper","com.fasterxml.jackson.core.JsonFactory",
                "io.opentelemetry.api.trace.Span","io.opentelemetry.context.Context","org.sqlite.JDBC")) {
            String entry = type.replace('.','/') + ".class";
            for (var artifact : artifactHashes.entrySet()) {
                Path path = Path.of(artifact.getKey()).toRealPath();
                try (var jar = new JarFile(path.toFile(),true,java.util.zip.ZipFile.OPEN_READ,JarFile.runtimeVersion())) {
                    var found = jar.getJarEntry(entry);
                    if (found != null) try (var input = jar.getInputStream(found)) {
                        assertThat(origins.put(type,Map.of("artifact",path.toString(),"artifactSha256",artifact.getValue(),"classSha256",bytesSha(input.readAllBytes())))).isNull();
                    }
                }
            }
            assertThat(origins).containsKey(type);
        }
        return json.valueToTree(origins);
    }

    private enum ExpectedHalt {
        BEFORE_HTTP("halt-before-http","BEFORE_HTTP",91), AFTER_ACCEPTED("halt-after-accepted","AFTER_ACCEPTED_BEFORE_FINISH",92);
        final String mode,phase; final int code;
        ExpectedHalt(String mode, String phase, int code) { this.mode=mode; this.phase=phase; this.code=code; }
    }
    private record HaltBinding(String nonce,String eventId,String producer,String bodySha256,JsonNode original,JsonNode artifacts,JsonNode classOrigins) { }

    private Map<String,String> verifyClasspath() throws Exception {
        assertThat(manifestSha).matches("[0-9a-f]{64}");
        assertThat(sha(manifest)).isEqualTo(manifestSha);
        JsonNode spec = json.readTree(Files.readAllBytes(manifest));
        assertThat(fieldNames(spec)).containsExactlyInAnyOrder("version", "classpath");
        assertThat(spec.path("version").asText()).isEqualTo("session-outbox-worker-classpath/v1");
        assertThat(spec.path("classpath").isArray()).isTrue();
        assertThat(spec.path("classpath").size()).isPositive();
        var hashes = new LinkedHashMap<String,String>();
        var owners = new HashMap<String,Integer>();
        List<String> targets = List.of("com/openjiuwen/service/adapters/agentcore/ext/middleware/otel/session/SessionEventOutbox.class",
                "com/openjiuwen/service/adapters/agentcore/ext/middleware/otel/session/HttpSessionEventTransport.class",
                "com/openjiuwen/service/adapters/agentcore/ext/middleware/otel/session/InputTurnBoundaryFactory.class",
                "com/openjiuwen/service/spec/dto/ServeRequest.class", "com/fasterxml/jackson/databind/ObjectMapper.class");
        for (JsonNode entry : spec.path("classpath")) {
            assertThat(fieldNames(entry)).containsExactlyInAnyOrder("path", "sha256");
            Path path = Path.of(entry.path("path").asText());
            assertThat(path.isAbsolute()).isTrue();
            path = safeFile(path);
            assertThat(path.toString()).doesNotContain("*", System.getProperty("path.separator"));
            assertThat(path.getFileName().toString()).endsWith(".jar");
            String hash = sha(path);
            assertThat(entry.path("sha256").asText()).matches("[0-9a-f]{64}").isEqualTo(hash);
            assertThat(hashes.put(slash(path), hash)).as("duplicate classpath artifact").isNull();
            try (var jar = new JarFile(path.toFile())) {
                assertThat(Collections.list(jar.entries()).stream().map(java.util.jar.JarEntry::getName).filter(n -> n.equalsIgnoreCase("META-INF/INDEX.LIST")).count()).isZero();
                if (jar.getManifest() != null) {
                    var attributes = new ArrayList<java.util.jar.Attributes>();
                    attributes.add(jar.getManifest().getMainAttributes());
                    attributes.addAll(jar.getManifest().getEntries().values());
                    for (var attrs : attributes) {
                        String extra = attrs.getValue("Class-Path");
                        assertThat(extra == null || extra.isBlank()).as("no implicit manifest classpath").isTrue();
                    }
                }
                var names = Collections.list(jar.entries()).stream().map(java.util.jar.JarEntry::getName).toList();
                for (String target : targets) {
                    long count = names.stream().filter(target::equals).count();
                    assertThat(count).isLessThanOrEqualTo(1);
                    owners.merge(target, (int)count, Integer::sum);
                    assertThat(names.stream().anyMatch(n -> n.matches("META-INF/versions/[0-9]+/" + java.util.regex.Pattern.quote(target)))).isFalse();
                }
            }
        }
        targets.forEach(target -> assertThat(owners.get(target)).as("one sealed owner: " + target).isEqualTo(1));
        classpath = String.join(System.getProperty("path.separator"), hashes.keySet());
        if (artifactHashes != null) assertThat(hashes).isEqualTo(artifactHashes);
        return hashes;
    }

    private Path closedCopy(Path source, String filename) throws Exception {
        for (String suffix : List.of("-wal", "-shm", "-journal")) assertThat(Files.exists(Path.of(source + suffix))).as("closed coherent source: " + suffix).isFalse();
        String before = sha(source);
        Path copy = run.resolve(filename);
        Files.copy(source, copy); // prepare/inspect processes already exited; never a live SQLite file copy.
        assertThat(sha(copy)).isEqualTo(before);
        assertThat(sha(source)).isEqualTo(before);
        return copy;
    }

    private static Path safeFile(Path input) throws IOException {
        Path path = input.toAbsolutePath().normalize();
        if (path.toString().startsWith("\\\\") || path.toString().startsWith("//")) throw new IOException("LOCAL_FILE_REQUIRED");
        for (Path part = path; part != null; part = part.getParent()) {
            if (Files.isSymbolicLink(part) || Files.readAttributes(part, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isOther()) throw new IOException("LINK_OR_REPARSE_REJECTED");
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("REGULAR_FILE_REQUIRED");
        if (!path.toRealPath().equals(path)) throw new IOException("PATH_ALIAS_REJECTED");
        return path;
    }

    private static Set<String> fieldNames(JsonNode value) { Set<String> keys = new HashSet<>(); value.fieldNames().forEachRemaining(keys::add); return keys; }
    private static String sha(Path file) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))); }
    private static String slash(Path path) { return path.toAbsolutePath().normalize().toString().replace('\\', '/'); }
    private static String clobText(Object value) throws Exception { return value instanceof Clob c ? c.getSubString(1, Math.toIntExact(c.length())) : String.valueOf(value); }
    private void writeJson(Path path, Object value) throws IOException { Files.write(path, json.writerWithDefaultPrettyPrinter().writeValueAsBytes(value), StandardOpenOption.CREATE_NEW); }
    private static Path repositoryRoot() {
        for (Path path = Path.of("").toAbsolutePath(); path != null; path = path.getParent())
            if (Files.isRegularFile(path.resolve("test/observability/fixtures/SessionOutboxWorkerCarrier.java"))) return path;
        throw new IllegalStateException("OWNED_REPOSITORY_ROOT_REQUIRED");
    }

    @TestConfiguration(proxyBeanMethods=false)
    static class OwnedIsolation {
        static final AtomicInteger redisAttempts = new AtomicInteger();
        @Bean static BeanDefinitionRegistryPostProcessor disableOwnedScheduling() {
            return new BeanDefinitionRegistryPostProcessor() {
                public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) throws BeansException {
                    String name = "org.springframework.context.annotation.internalScheduledAnnotationProcessor";
                    if (registry.containsBeanDefinition(name)) registry.removeBeanDefinition(name);
                }
                public void postProcessBeanFactory(ConfigurableListableBeanFactory factory) throws BeansException { }
            };
        }
        @Bean RedisConnectionFactory ownedNoNetworkRedis() {
            return Mockito.mock(RedisConnectionFactory.class, invocation -> {
                if (Set.of("getConnection", "getClusterConnection", "getSentinelConnection").contains(invocation.getMethod().getName())) {
                    redisAttempts.incrementAndGet();
                    throw new AssertionError("OWNED_FIXTURE_REDIS_ACCESS_REJECTED");
                }
                return Mockito.RETURNS_DEFAULTS.answer(invocation);
            });
        }
        @Bean ResponseCapture responseCapture() { return new ResponseCapture(); }
        @Bean FilterRegistrationBean<OncePerRequestFilter> ownedResponseAudit(ResponseCapture capture, ObjectMapper mapper) {
            var registration = new FilterRegistrationBean<OncePerRequestFilter>();
            registration.setFilter(new OncePerRequestFilter() {
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
                    if (!request.getRequestURI().equals("/api/v1/sessions/events")) { chain.doFilter(request,response); return; }
                    var wrapper = new ContentCachingResponseWrapper(response);
                    try {
                        chain.doFilter(request, wrapper);
                        byte[] backendBytes = wrapper.getContentAsByteArray();
                        var body = mapper.readTree(backendBytes);
                        Map<String,Object> observed = new LinkedHashMap<>();
                        observed.put("httpStatus", wrapper.getStatus());
                        observed.put("code", body.path("code").asText());
                        observed.put("eventId", body.at("/data/event_id").asText());
                        observed.put("ingestStatus", body.at("/data/ingest_status").asText());
                        observed.put("reason", body.at("/data/reason_code").asText());
                        observed.put("idempotencyKey", request.getHeader("Idempotency-Key"));
                        observed.put("backendPid", ProcessHandle.current().pid());
                        observed.put("localAddress", request.getLocalAddr());
                        observed.put("localPort", request.getLocalPort());
                        observed.put("backendAck", ackFields(body, wrapper.getStatus()));
                        observed.put("backendBodySha256", bytesSha(backendBytes));
                        observed.put("backendBody", new String(backendBytes, StandardCharsets.UTF_8));
                        observed.put("phase", "after actual controller return, before wire response copy");
                        byte[] wireBytes = backendBytes;
                        String applied = "NONE";
                        ArmedAckFault armed = capture.armed.get();
                        if (armed != null && armed.eventId().equals(body.at("/data/event_id").asText())
                                && (armed.producer() + ":" + armed.eventId()).equals(request.getHeader("Idempotency-Key"))) {
                            if (wrapper.getStatus() != 202 || !"SESSION_EVENT_ACCEPTED".equals(body.path("code").asText())
                                    || !"ACCEPTED".equals(body.at("/data/ingest_status").asText()))
                                throw new ServletException("ACK_FAULT_REQUIRES_ACTUAL_BACKEND_ACCEPTANCE");
                            if (!capture.armed.compareAndSet(armed, null)) throw new ServletException("ACK_FAULT_SINGLE_CONSUMER_REQUIRED");
                            var damaged = body.deepCopy();
                            switch (armed.fault()) {
                                case EVENT_ID -> ((com.fasterxml.jackson.databind.node.ObjectNode)damaged.path("data")).put("event_id", "wrong-" + armed.eventId());
                                case CODE -> ((com.fasterxml.jackson.databind.node.ObjectNode)damaged).put("code", "SESSION_EVENT_ACK_TEST_INVALID");
                                case MALFORMED_JSON -> { }
                            }
                            wireBytes = armed.fault() == AckFault.MALFORMED_JSON ? "{\"code\":".getBytes(StandardCharsets.UTF_8) : mapper.writeValueAsBytes(damaged);
                            wrapper.resetBuffer();
                            wrapper.setContentLength(wireBytes.length);
                            wrapper.getOutputStream().write(wireBytes);
                            capture.faultConsumptions.incrementAndGet();
                            applied = armed.fault().name();
                        }
                        observed.put("appliedFault", applied);
                        var wire = new LinkedHashMap<String,Object>();
                        wire.put("httpStatus", wrapper.getStatus());
                        wire.put("bodySha256", bytesSha(wireBytes));
                        wire.put("body", new String(wireBytes, StandardCharsets.UTF_8));
                        try { wire.putAll(ackFields(mapper.readTree(wireBytes), wrapper.getStatus())); wire.put("jsonValid", true); }
                        catch (com.fasterxml.jackson.core.JsonProcessingException invalidWireJson) { wire.put("jsonValid", false); }
                        observed.put("wire", wire);
                        capture.responses.add(observed);
                    } finally { wrapper.copyBodyToResponse(); }
                }
            });
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
            return registration;
        }
    }
    private static Map<String,Object> ackFields(JsonNode body, int status) {
        return Map.of("httpStatus", status, "code", body.path("code").asText(), "eventId", body.at("/data/event_id").asText(),
                "ingestStatus", body.at("/data/ingest_status").asText(), "reason", body.at("/data/reason_code").asText());
    }
    private static String bytesSha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA256_UNAVAILABLE"); }
    }
    private enum AckFault { EVENT_ID, CODE, MALFORMED_JSON }
    private record ArmedAckFault(String eventId, String producer, AckFault fault) { }
    static class ResponseCapture {
        final List<Map<String,Object>> responses = new CopyOnWriteArrayList<>();
        final AtomicReference<ArmedAckFault> armed = new AtomicReference<>();
        final AtomicInteger faultConsumptions = new AtomicInteger();
        void arm(String eventId, String producer, AckFault fault) {
            if (eventId == null || eventId.isBlank() || producer == null || producer.isBlank() || fault == null
                    || !armed.compareAndSet(null, new ArmedAckFault(eventId, producer, fault)))
                throw new IllegalStateException("ONE_EXACT_ACK_FAULT_REQUIRED");
        }
    }
}
