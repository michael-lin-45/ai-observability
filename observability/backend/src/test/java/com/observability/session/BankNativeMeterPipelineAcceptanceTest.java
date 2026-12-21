package com.observability.session;

import com.fasterxml.jackson.databind.*;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.*;
import com.observability.metrics.catalog.MetricCatalogDocument;
import com.observability.openjiuwen.OtlpProtobufDecoder;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;

/** Candidate-only pipeline: real original factory -> SDK -> owned collector -> real SQL/query. */
class BankNativeMeterPipelineAcceptanceTest {
    final ObjectMapper json=new ObjectMapper().registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    final List<Map<String,Object>> exits=new CopyOnWriteArrayList<>();
    final List<Process> owned=new CopyOnWriteArrayList<>();
    Path root,run,manifest;
    JsonNode spec;
    String classpath,token,producer;
    static final String SYSTEM="mobile-bank-jiuwen-java";

    @ParameterizedTest(name="actual native meter pipeline {0}")
    @ValueSource(strings={"available","waiting-source","native-off","unknown-producer","auth-rejected","discovered-producer"})
    void originalSdkCollectorAndPlatformReconcile(String mode) throws Exception {
        String external=System.getProperty("r37.meter.pipeline.manifest");
        Assumptions.assumeTrue(external!=null && !external.isBlank(),"NOT_RUN owned meter pipeline external inputs");
        root=repositoryRoot();manifest=Path.of(external).toRealPath();
        assertThat(sha(manifest)).isEqualTo(System.getProperty("r37.meter.pipeline.manifestSha256"));
        spec=json.readTree(Files.readAllBytes(manifest));
        assertThat(spec.path("version").asText()).isEqualTo("bank-native-meter-pipeline-input/v1");
        var artifacts=verifyArtifacts();
        classpath=String.join(System.getProperty("path.separator"),spec.path("classpath").findValuesAsText("path"));
        Path output=Path.of(System.getProperty("r37.meter.pipeline.evidence")).toAbsolutePath().normalize();
        Files.createDirectories(output);run=Files.createDirectory(output.resolve(mode));
        String nonce=UUID.randomUUID().toString();
        producer="m5-"+nonce;
        // An authenticated, well-formed new producer is registered on first use.
        // Keep the original unknown-<producer> input as a discovery positive.
        // The negative must be ineligible for registration even with a valid system key.
        String wireProducer = switch (mode) {
            case "discovered-producer" -> "unknown-" + producer;
            case "unknown-producer" -> "unknown-" + producer + "-x".repeat(10);
            default -> producer;
        };
        boolean discovered = mode.equals("discovered-producer");
        boolean accepted = mode.equals("available") || discovered;
        assertThat(com.observability.ingest.SystemIdentifiers.producer(wireProducer))
                .isEqualTo(!mode.equals("unknown-producer"));
        token="owned-m5-"+UUID.randomUUID();
        String url="jdbc:h2:file:"+slash(run.resolve("platform"))+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        boolean completed=false;Throwable primaryFailure=null;
        String boundManifestSha=sha(manifest);
        Process collector=null;
        Path config=run.resolve("collector.yaml"),childConfig=run.resolve("child.properties");
        int backendPort=-1,collectorPort=freePort(),healthPort=freePort();
        while(healthPort==collectorPort)healthPort=freePort();
        try {
            Path classes=Files.createDirectory(run.resolve("carrier-classes"));
            tool("javac",List.of("-encoding","UTF-8","-cp",classpath,"-d",slash(classes),
                    slash(root.resolve("test/observability/fixtures/BankNativeMeterPipelineCarrier.java"))),"compile",Duration.ofSeconds(60));
            try(var app=start(url)) {
                backendPort=app.getWebServer().getPort();
                var jdbc=app.getBean(JdbcTemplate.class);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact",Long.class)).isZero();
                assertThat(app.getEnvironment().getProperty("spring.datasource.url")).isEqualTo(url);
                jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,'ACTIVE','openjiuwen-v1','[\"balance-agent\"]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",SYSTEM,"Owned native meter");
                jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)",producer,SYSTEM);
                String owners = "SELECT system_key FROM obs_system_producer WHERE producer=?";
                if (!wireProducer.equals(producer)) {
                    assertThat(jdbc.queryForList(owners, String.class, wireProducer)).isEmpty();
                }
                var catalog=app.getBean(BackendMetricCatalog.class);
                assertThat(catalog.describe("AGT-020").status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE);
                // AGT-020 is now live. Only the negative control gets an isolated waiting snapshot.
                if (mode.equals("waiting-source")) {
                    installWaitingSourceControl(catalog);
                    assertThat(catalog.describe("AGT-020").status())
                            .isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);
                }
                try(var egress=new Audit("egress","http://127.0.0.1:"+backendPort+"/v1/metrics");
                    var ingress=new Audit("ingress","http://127.0.0.1:"+collectorPort+"/v1/metrics")) {
                    String yaml="""
                        receivers:
                          otlp:
                            protocols:
                              http:
                                endpoint: 127.0.0.1:%d
                        exporters:
                          otlp_http/owned:
                            metrics_endpoint: http://127.0.0.1:%d/v1/metrics
                            compression: none
                            encoding: proto
                            headers:
                              Authorization: ${env:OWNED_M5_AUTH}
                            sending_queue:
                              enabled: false
                            retry_on_failure:
                              enabled: false
                        extensions:
                          health_check:
                            endpoint: 127.0.0.1:%d
                        service:
                          extensions: [health_check]
                          telemetry:
                            metrics:
                              level: none
                          pipelines:
                            metrics:
                              receivers: [otlp]
                              exporters: [otlp_http/owned]
                        """.formatted(collectorPort,egress.port(),healthPort);
                    Files.writeString(config,yaml,StandardOpenOption.CREATE_NEW);
                    Files.copy(config,run.resolve("collector-config-recorded.yaml"));
                    String auth=mode.equals("auth-rejected") ? "Bearer owned-rejected" : "Bearer "+token;
                    var env=Map.of("OWNED_M5_AUTH",auth);
                    runProcess(List.of(spec.path("collector").path("path").asText(),"validate","--config="+slash(config)),"collector-validate",Duration.ofSeconds(30),env);
                    collector=startProcess(List.of(spec.path("collector").path("path").asText(),"--config="+slash(config)),"collector",env);
                    awaitHealth(collector,healthPort);
                    Properties child=new Properties();
                    child.setProperty("ownedRoot",slash(run));child.setProperty("receipt",slash(run.resolve("child.json")));
                    child.setProperty("enabled",String.valueOf(!mode.equals("native-off")));
                    child.setProperty("expectExport",String.valueOf(accepted));
                    child.setProperty("nonce",nonce);child.setProperty("producer",wireProducer);
                    child.setProperty("endpoint","http://127.0.0.1:"+ingress.port()+"/v1/metrics");
                    child.setProperty("manifest",slash(manifest));child.setProperty("manifestSha256",sha(manifest));
                    try {
                        try(var stream=Files.newOutputStream(childConfig,StandardOpenOption.CREATE_NEW)) {child.store(stream,"Owned test input; no credential");}
                        Process actor=tool("java",List.of("-cp",slash(classes)+System.getProperty("path.separator")+classpath,
                                "BankNativeMeterPipelineCarrier",slash(childConfig)),"sdk-original-balance",Duration.ofSeconds(75));
                        JsonNode receipt=json.readTree(Files.readAllBytes(run.resolve("child.json")));
                        assertThat(receipt.path("pid").asLong()).isEqualTo(actor.pid());
                        assertThat(receipt.path("nonce").asText()).isEqualTo(nonce);
                        assertThat(receipt.path("originalToolReturns").asInt()).isEqualTo(2);
                        assertThat(receipt.path("recordingAfterClose").asBoolean()).isFalse();
                        assertThat(receipt.path("exportingAfterClose").asBoolean()).isFalse();
                        assertThat(receipt.path("origins").size()).isEqualTo(9);
                        if(accepted)assertThat(receipt.path("exportingBeforeClose").asBoolean()).isTrue();
                        if(mode.equals("auth-rejected") || mode.equals("native-off"))assertThat(receipt.path("exportingBeforeClose").asBoolean()).isFalse();
                        awaitIdle(ingress,egress);
                        var decoder=app.getBean(OtlpProtobufDecoder.class);
                        var sourcePoints=points(ingress.requests,decoder);
                        var collectorPoints=points(egress.requests,decoder);
                        verifyPointSets(sourcePoints,collectorPoints,!mode.equals("native-off"),child.getProperty("producer"));
                        MetricQueryPort sql=app.getBean("sqlMetricQueryAdapter",MetricQueryPort.class);
                        var governed=app.getBean(com.observability.service.MetricsQueryService.class);
                        Instant evaluation=Instant.now();
                        var query=new MetricQuery("AGT-020","ai.agent.tool.execution.count",evaluation,evaluation,"5m",Map.of())
                                .withGrantedSystemKeys(List.of(SYSTEM));
                        MetricQueryResult directResult=sql.query(query);
                        MetricQueryResult result=governed.queryGoverned(query);
                        var rows=jdbc.queryForList("SELECT * FROM metric_fact ORDER BY id");
                        write("query-request.json",query);write("query.json",result);write("query-port.json",directResult);
                        verifyHttpBoundary(app,query,result);
                        write("facts.json",safeRows(rows));write("source-points.json",sourcePoints);write("collector-points.json",collectorPoints);
                        write("audit.json",Map.of("ingress",ingress.summary(),"egress",egress.summary()));
                        if (discovered) {
                            assertThat(jdbc.queryForList(owners, String.class, wireProducer)).containsExactly(SYSTEM);
                        } else if (mode.equals("unknown-producer")) {
                            assertThat(jdbc.queryForList(owners, String.class, wireProducer)).isEmpty();
                        }
                        if (accepted) {
                            assertThat(rows).isNotEmpty();
                            assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
                            assertThat(result.points().stream().mapToDouble(p->p.value()).sum()).isEqualTo(2);
                            assertThat(directResult.points()).isEqualTo(result.points());
                            var precisionRows=jdbc.queryForList("SELECT column_name,datetime_precision FROM information_schema.columns WHERE table_schema=CURRENT_SCHEMA() AND table_name='metric_fact' AND column_name IN ('window_start','window_end','observed_at') ORDER BY column_name");
                            assertThat(precisionRows).hasSize(3);
                            for(var column:precisionRows)assertThat(((Number)column.get("datetime_precision")).intValue()).isEqualTo(6);
                            verifyFacts(collectorPoints,rows,6);
                            write("expected-facts.json",expectedFacts(collectorPoints,6));write("timestamp-precision.json",precisionRows);
                            String old=canonicalFacts(jdbc);
                            byte[] same=egress.requests.get(0).body();
                            var response=HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+backendPort+"/v1/metrics"))
                                    .header("Authorization","Bearer "+token).header("Content-Type","application/x-protobuf")
                                    .POST(HttpRequest.BodyPublishers.ofByteArray(same)).build(),HttpResponse.BodyHandlers.ofByteArray());
                            assertThat(response.statusCode()).isEqualTo(200);
                            assertThat(canonicalFacts(jdbc)).isEqualTo(old);
                            var repeated=governed.queryGoverned(query);
                            assertThat(repeated.points()).isEqualTo(result.points());
                            assertThat(repeated.status()).isEqualTo(result.status());
                            assertThat(repeated.sourceUpdatedAt()).isEqualTo(result.sourceUpdatedAt());
                            write("duplicate-query.json",repeated);
                        } else {
                            assertThat(rows).isEmpty();verifyAbsence(mode,directResult,result);
                        }
                        for(var record:egress.requests) {
                            if (mode.equals("unknown-producer")) {
                                // Scope validation precedes metric parsing and rejects the entire request.
                                assertThat(record.status()).isEqualTo(403);
                                var denied = com.google.rpc.Status.parseFrom(record.response());
                                assertThat(denied.getCode()).isEqualTo(7);
                                assertThat(denied.getMessage()).isEqualTo("INGEST_SYSTEM_DENIED");
                                continue;
                            }
                            assertThat(record.status()).isEqualTo(mode.equals("auth-rejected") ? 401 : 200);
                            if(mode.equals("auth-rejected")) assertThat(com.google.rpc.Status.parseFrom(record.response()).getMessage()).isEqualTo("AUTH_REQUIRED");
                            else {
                                var actual=io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse.parseFrom(record.response());
                                if(mode.equals("waiting-source"))assertThat(actual.getPartialSuccess().getRejectedDataPoints()).isPositive();
                                else assertThat(actual.getPartialSuccess().getRejectedDataPoints()).isZero();
                            }
                        }
                        assertThat(SessionOutboxWorkerHttpAcceptanceTest.OwnedIsolation.redisAttempts.get()).isZero();
                    } finally {Files.deleteIfExists(childConfig);}
                    stopCollector(collector);collector=null;
                }
            }
            assertPortClosed(backendPort);assertPortClosed(collectorPort);assertPortClosed(healthPort);
            completed=true;
        } catch(Throwable failure) {primaryFailure=failure;throw failure;}
        finally {
            boolean interrupted=Thread.interrupted();Process toStop=collector;boolean reachedEnd=completed;
            try {
                cleanupSteps(
                    ()->{if(toStop!=null)stopCollector(toStop);},
                    ()->{List<CleanupStep> reap=new ArrayList<>();for(Process process:owned)reap.add(()->{
                        if(process.isAlive()){process.destroyForcibly();assertThat(process.waitFor(10,TimeUnit.SECONDS)).isTrue();}
                        assertThat(process.isAlive()).isFalse();});cleanupSteps(reap.toArray(CleanupStep[]::new));},
                    ()->{if(Files.exists(config))assertThat(sha(config)).isEqualTo(sha(run.resolve("collector-config-recorded.yaml")));},
                    ()->Files.deleteIfExists(childConfig),
                    ()->Files.deleteIfExists(config),
                    ()->{assertThat(sha(manifest)).isEqualTo(boundManifestSha);assertThat(verifyArtifacts()).isEqualTo(artifacts);},
                    ()->write("summary.json",Map.of("completed",reachedEnd && cleanupFailures.isEmpty(),"mode",mode,
                            "backendPid",ProcessHandle.current().pid(),"processes",exits,"manifestSha256",boundManifestSha,
                            "artifactsStable",cleanupFailures.isEmpty(),"cleanupFailures",cleanupFailures,"catalogSourceStatus","AVAILABLE","testCatalogStatus",mode.equals("waiting-source") ? "WAITING_SOURCE" : "AVAILABLE"))
                );
            } catch(Throwable cleanupFailure) {
                if(primaryFailure!=null)primaryFailure.addSuppressed(cleanupFailure);else throw cleanupFailure;
            } finally {if(interrupted)Thread.currentThread().interrupt();}
        }
    }

    @ParameterizedTest(name="actual default Model observation pipeline enabled={0}")
    @ValueSource(booleans={true,false})
    void actualModelSdkCollectorObservationIsExcludedFromTruth(boolean enabled)throws Exception {
        actualModelSdkCollectorPipeline(enabled,false);
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void actualFullAgentStreamSdkCollectorObservationIsExcludedFromTruth(boolean enabled)throws Exception {
        actualModelSdkCollectorPipeline(enabled,true);
    }
    private void actualModelSdkCollectorPipeline(boolean enabled,boolean fullAgentStream)throws Exception {
        String external=System.getProperty("r37.model.pipeline.manifest");
        Assumptions.assumeTrue(external!=null&&!external.isBlank(),"NOT_RUN external actual Model pipeline inputs");
        root=repositoryRoot();manifest=Path.of(external).toRealPath();String bound=sha(manifest);
        assertThat(bound).isEqualTo(System.getProperty("r37.model.pipeline.manifestSha256"));
        spec=json.readTree(Files.readAllBytes(manifest));assertThat(spec.path("version").asText()).isEqualTo("bank-model-meter-pipeline-input/v1");
        var artifacts = verifyArtifacts();
        classpath = verifyModelClasspath(spec.path("classpath"));
        Path output=Path.of(System.getProperty("r37.model.pipeline.evidence")).toAbsolutePath().normalize();Files.createDirectories(output);run=Files.createDirectory(output.resolve((fullAgentStream?"agent-stream-":"")+(enabled?"enabled":"disabled")));
        String nonce=UUID.randomUUID().toString();producer="m10-"+nonce;token="owned-m10-"+UUID.randomUUID();
        Process collector=null;Path config=run.resolve("collector.yaml"),childConfig=run.resolve("child.properties");
        int backendPort=-1,collectorPort=freePort(),healthPort=freePort();while(healthPort==collectorPort)healthPort=freePort();
        boolean completed=false;Throwable primary=null;
        try {
            Path classes=Files.createDirectory(run.resolve("carrier-classes"));
            tool("javac",List.of("-encoding","UTF-8","-cp",classpath,"-d",slash(classes),slash(root.resolve("test/observability/fixtures/BankModelMeterPipelineCarrier.java"))),"model-compile",Duration.ofSeconds(60));
            String url="jdbc:h2:file:"+slash(run.resolve("platform"))+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
            try(var app=start(url)) {
                backendPort=app.getWebServer().getPort();var jdbc=app.getBean(JdbcTemplate.class);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact",Long.class)).isZero();
                jdbc.update("INSERT INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) VALUES (?,?,'ACTIVE','openjiuwen-v1','[\"owned-model-agent\"]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",SYSTEM,"Owned model observation");
                jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES (?,?,CURRENT_TIMESTAMP)",producer,SYSTEM);
                assertThat(app.getBean(BackendMetricCatalog.class).describe("AGT-020").status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE);
                try(var egress=new Audit("egress","http://127.0.0.1:"+backendPort+"/v1/metrics");var ingress=new Audit("ingress","http://127.0.0.1:"+collectorPort+"/v1/metrics")) {
                    String yaml="""
                        receivers:
                          otlp:
                            protocols:
                              http:
                                endpoint: 127.0.0.1:%d
                        exporters:
                          otlp_http/owned:
                            metrics_endpoint: http://127.0.0.1:%d/v1/metrics
                            compression: none
                            encoding: proto
                            headers:
                              Authorization: ${env:OWNED_M10_AUTH}
                            sending_queue:
                              enabled: false
                            retry_on_failure:
                              enabled: false
                        extensions:
                          health_check:
                            endpoint: 127.0.0.1:%d
                        service:
                          extensions: [health_check]
                          telemetry:
                            metrics:
                              level: none
                          pipelines:
                            metrics:
                              receivers: [otlp]
                              exporters: [otlp_http/owned]
                        """.formatted(collectorPort,egress.port(),healthPort);
                    Files.writeString(config,yaml,StandardOpenOption.CREATE_NEW);Files.copy(config,run.resolve("collector-config-recorded.yaml"));
                    var env=Map.of("OWNED_M10_AUTH","Bearer "+token);
                    runProcess(List.of(spec.path("collector").path("path").asText(),"validate","--config="+slash(config)),"model-collector-validate",Duration.ofSeconds(30),env);
                    collector=startProcess(List.of(spec.path("collector").path("path").asText(),"--config="+slash(config)),"collector",env);awaitHealth(collector,healthPort);
                    Properties child=new Properties();child.setProperty("ownedRoot",slash(run));child.setProperty("receipt",slash(run.resolve("child.json")));child.setProperty("enabled",String.valueOf(enabled));
                    child.setProperty("nonce",nonce);child.setProperty("producer",producer);child.setProperty("endpoint","http://127.0.0.1:"+ingress.port()+"/v1/metrics");child.setProperty("manifest",slash(manifest));child.setProperty("manifestSha256",bound);child.setProperty("entry",fullAgentStream?"full-agent-stream":"sync-then-model-stream");
                    try(var stream=Files.newOutputStream(childConfig,StandardOpenOption.CREATE_NEW)){child.store(stream,"Owned input; no credential");}
                    Process actor=tool("java",List.of("-cp",slash(classes)+System.getProperty("path.separator")+classpath,"BankModelMeterPipelineCarrier",slash(childConfig)),"sdk-original-model",Duration.ofSeconds(90));
                    JsonNode receipt=json.readTree(Files.readAllBytes(run.resolve("child.json")));
                    assertThat(receipt.path("pid").isIntegralNumber()).isTrue();assertThat(receipt.path("enabled").isBoolean()).isTrue();
                    assertThat(receipt.path("providerRequests").isIntegralNumber()).isTrue();assertThat(receipt.path("providerHoldNanos").isIntegralNumber()).isTrue();
                    assertThat(receipt.path("providerPort").isIntegralNumber()).isTrue();assertThat(receipt.path("providerPort").intValue()).isBetween(1,65535);
                    for(String flag:List.of("recordingAfterClose","exportingAfterClose","globalProvidersUnchanged"))assertThat(receipt.path(flag).isBoolean()).isTrue();
                    assertThat(receipt.path("pid").longValue()).isEqualTo(actor.pid());assertThat(receipt.path("nonce").textValue()).isEqualTo(nonce);assertThat(receipt.path("enabled").booleanValue()).isEqualTo(enabled);
                    assertThat(receipt.path("providerRequests").intValue()).isEqualTo(2);assertThat(receipt.path("providerHoldNanos").longValue()).isGreaterThan(0);
                    assertThat(receipt.path("entry").textValue()).isEqualTo(fullAgentStream?"full-agent-stream":"sync-then-model-stream");
                    assertThat(receipt.path("providerStreamFlags")).isEqualTo(json.valueToTree(fullAgentStream?List.of(true,true):List.of(false,true)));
                    assertThat(receipt.path("agentStreamOutputs").isArray()).isTrue();
                    if(fullAgentStream){
                        verifyAgentStreamMarkers(receipt);
                        for(int round=0;round<2;round++){
                            int answerCount=0,contentCount=0,terminalCount=0;
                            for(var event:receipt.path("agentStreamOutputs"))if(event.path("round").isIntegralNumber()&&event.path("round").intValue()==round){
                                if(event.path("type").asText().equals("answer"))answerCount++;
                                if(event.path("type").asText().equals("llm_output"))contentCount++;
                                if(event.path("type").asText().equals("controller_output")&&event.path("controllerPhase").asText().equals("all_tasks_processed"))terminalCount++;
                            }
                            assertThat(answerCount).isEqualTo(1);assertThat(contentCount).isGreaterThanOrEqualTo(1);
                            write("agent-stream-round-"+round+".json",Map.of("round",round,"answers",answerCount,"contentEvents",contentCount,"controllerCompletionEvents",terminalCount,"iteratorEof",true));
                        }
                    }else assertThat(receipt.path("agentStreamOutputs").size()).isZero();
                    for(var event:receipt.path("agentStreamOutputs")){
                        assertThat(event.path("type").textValue()).isIn("controller_output","task_output","llm_output","llm_usage","llm_reasoning","answer");
                        verifyAgentStreamIndex(event.path("index"));
                        assertThat(event.path("round").isIntegralNumber()).isTrue();assertThat(event.path("round").intValue()).isIn(0,1);
                        assertThat(event.path("originalPayloadValidated").isBoolean()).isTrue();assertThat(event.path("originalPayloadValidated").booleanValue()).isTrue();
                    }
                    assertThat(receipt.path("recordingAfterClose").booleanValue()).isFalse();assertThat(receipt.path("exportingAfterClose").booleanValue()).isFalse();assertThat(receipt.path("globalProvidersUnchanged").booleanValue()).isTrue();
                    var expectedOrigins=Set.of("com.bankdemo.jiuwen.result.meter.NativeModelMeterObservation","com.bankdemo.jiuwen.result.meter.NativeModelObservationBinding",
                        "com.bankdemo.jiuwen.result.meter.OwnedSdkNativeMeterSource","com.bankdemo.jiuwen.result.BusinessResultAutoConfiguration",
                        "com.openjiuwen.example.bankintent.agent.BankDemoAgentFactory","com.openjiuwen.core.foundation.llm.Model","com.openjiuwen.harness.deep_agent.DeepAgent",
                        "io.opentelemetry.sdk.metrics.SdkMeterProvider","io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter");
                    assertThat(receipt.path("origins").isObject()).isTrue();assertThat(receipt.path("origins").properties().stream().map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet())).isEqualTo(expectedOrigins);
                    for(var entry:receipt.path("origins").properties()){
                        var origin=entry.getValue();String file=Path.of(origin.path("artifact").asText()).toRealPath().toString();assertThat(artifacts).containsEntry(file,origin.path("artifactSha256").asText());
                        try(var jar=new java.util.jar.JarFile(file);var in=jar.getInputStream(jar.getJarEntry(entry.getKey().replace('.','/')+".class"))){assertThat(bytesSha(in.readAllBytes())).isEqualTo(origin.path("classSha256").asText());}
                    }
                    if(fullAgentStream){
                        Path invalidConfig=run.resolve("invalid-entry.properties");var invalid=new Properties();invalid.putAll(child);invalid.setProperty("entry","unsupported-entry");invalid.setProperty("receipt",slash(run.resolve("invalid-entry.json")));
                        try {
                            try(var stream=Files.newOutputStream(invalidConfig,StandardOpenOption.CREATE_NEW)){invalid.store(stream,"Owned negative input; no credential");}
                            assertThatThrownBy(()->tool("java",List.of("-cp",slash(classes)+System.getProperty("path.separator")+classpath,"BankModelMeterPipelineCarrier",slash(invalidConfig)),"invalid-entry",Duration.ofSeconds(30)))
                                .isInstanceOf(AssertionError.class);
                            assertThat(Files.readString(run.resolve("invalid-entry.log"))).contains("OWNED_MODEL_PIPELINE_FAILED:Check:UNKNOWN_MODEL_PIPELINE_ENTRY");
                            assertThat(Files.exists(run.resolve("invalid-entry.json"))).isFalse();
                            assertThat(exits).anySatisfy(exit->{assertThat(exit.get("label")).isEqualTo("invalid-entry");assertThat(exit.get("actualExit")).isEqualTo(1);assertThat(exit.get("natural")).isEqualTo(true);});
                        }finally{Files.deleteIfExists(invalidConfig);}
                    }
                    assertPortClosed(receipt.path("providerPort").intValue());awaitIdle(ingress,egress);
                    var sourcePoints=modelPoints(ingress.requests);var collectorPoints=modelPoints(egress.requests);
                    verifyModelPointSets(sourcePoints,collectorPoints,enabled,producer);
                    if(enabled){assertThat(sourcePoints.stream().filter(p->p.path("name").asText().equals("bank.jiuwen.llm.execution.duration")&&p.path("count").longValue()==2).mapToDouble(p->p.path("sum").doubleValue()).min().orElseThrow()*1_000_000d).isGreaterThanOrEqualTo(receipt.path("providerHoldNanos").longValue());}
                    write("source-points.json",sourcePoints);write("collector-points.json",collectorPoints);write("audit.json",Map.of("ingress",ingress.summary(),"egress",egress.summary()));
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metric_fact",Long.class)).isZero();
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM metrics_agg",Long.class)).isZero();
                    var ledger=app.getBean(MetricRejectionLedger.class);
                    long modelCount=collectorPoints.stream().filter(p->p.path("name").asText().equals("bank.jiuwen.llm.execution.duration")).count();
                    long sdkCount=collectorPoints.stream().filter(p->p.path("name").asText().equals("otel.sdk.metric_reader.collection.duration")).count();
                    assertThat(ledger.pendingCount(SYSTEM,"bank.jiuwen.llm.execution.duration","OBSERVATION_ONLY_SOURCE")).isEqualTo(modelCount);
                    assertThat(ledger.pendingCount(SYSTEM,"otel.sdk.metric_reader.collection.duration","UNMAPPED")).isEqualTo(sdkCount);ledger.flush();
                    write("rejections.json",safeRows(jdbc.queryForList("SELECT system_key,source_metric_name,reason,count_value FROM obs_metric_rejection ORDER BY id")));
                    var rejectionRows=jdbc.queryForList("SELECT system_key,source_metric_name,reason,count_value FROM obs_metric_rejection ORDER BY id");
                    assertThat(rejectionRows).hasSize(enabled?2:1);
                    for(var row:rejectionRows){assertThat(row.get("system_key")).isEqualTo(SYSTEM);boolean bank=row.get("source_metric_name").equals("bank.jiuwen.llm.execution.duration");
                        assertThat(row.get("source_metric_name")).isIn("bank.jiuwen.llm.execution.duration","otel.sdk.metric_reader.collection.duration");
                        assertThat(row.get("reason")).isEqualTo(bank?"OBSERVATION_ONLY_SOURCE":"UNMAPPED");assertThat(((Number)row.get("count_value")).longValue()).isEqualTo(bank?modelCount:sdkCount);}
                    for(var capture:ingress.requests){assertThat(capture.status()).isEqualTo(200);io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse.parseFrom(capture.response());}
                    var query=new MetricQuery("RUN-005","gen_ai.client.operation.duration",Instant.now(),Instant.now(),"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM));
                    var direct=app.getBean("sqlMetricQueryAdapter",MetricQueryPort.class).query(query);var governed=app.getBean(com.observability.service.MetricsQueryService.class).queryGoverned(query);
                    for(var result:List.of(direct,governed)){assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);assertThat(result.points()).isEmpty();}
                    write("query-request.json",query);write("query-port.json",direct);write("query.json",governed);verifyHttpBoundary(app,query,governed);
                    write("facts.json",safeRows(jdbc.queryForList("SELECT * FROM metric_fact ORDER BY id")));
                    for(var capture:egress.requests){assertThat(capture.status()).isEqualTo(200);var ack=io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse.parseFrom(capture.response());assertThat(ack.getPartialSuccess().getRejectedDataPoints()).isEqualTo(modelPoints(List.of(capture)).stream().filter(p->p.path("name").asText().equals("bank.jiuwen.llm.execution.duration")).count());}
                    assertThat(SessionOutboxWorkerHttpAcceptanceTest.OwnedIsolation.redisAttempts.get()).isZero();stopCollector(collector);collector=null;
                }
            }
            assertPortClosed(backendPort);assertPortClosed(collectorPort);assertPortClosed(healthPort);completed=true;
        }catch(Throwable failure){primary=failure;throw failure;}
        finally{
            Process toStop=collector;boolean reached=completed;
            try{cleanupSteps(()->{if(toStop!=null)stopCollector(toStop);},this::reapOwnedProcesses,
                ()->Files.deleteIfExists(childConfig),()->{if(Files.exists(config))assertThat(sha(config)).isEqualTo(sha(run.resolve("collector-config-recorded.yaml")));},()->Files.deleteIfExists(config),
                ()->{assertThat(sha(manifest)).isEqualTo(bound);assertThat(verifyArtifacts()).isEqualTo(artifacts);},
                ()->write("summary.json",Map.of("completed",reached&&cleanupFailures.isEmpty(),"enabled",enabled,"processes",exits,"cleanupFailures",cleanupFailures,"manifestSha256",bound,"catalogSourceStatus","AVAILABLE")));
            }catch(Throwable failure){if(primary!=null)primary.addSuppressed(failure);else throw failure;}
        }
    }
    private static void verifyAgentStreamIndex(JsonNode index) {
        assertThat(index.isIntegralNumber() && index.canConvertToInt())
                .as("agent stream index must be an exact int").isTrue();
        assertThat(index.intValue()).isGreaterThanOrEqualTo(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "4294967296", "-4294967296", "\"0\"", "0.0", "null"})
    void agentStreamIndexRejectsInvalidValues(String encodedIndex) throws Exception {
        var index = json.readTree(encodedIndex);
        assertThatThrownBy(() -> verifyAgentStreamIndex(index)).isInstanceOf(AssertionError.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, Integer.MAX_VALUE})
    void agentStreamIndexAcceptsExactNonnegativeInt(int index) {
        verifyAgentStreamIndex(json.getNodeFactory().numberNode(index));
    }

    private void verifyAgentStreamMarkers(JsonNode receipt){
        String nonce=receipt.path("nonce").textValue();assertThat(nonce).isNotNull();assertThat(UUID.fromString(nonce).toString()).isEqualTo(nonce);
        assertThat(receipt.path("providerResponses").isArray()).isTrue();assertThat(receipt.path("providerResponses").size()).isEqualTo(2);
        for(var event:receipt.path("agentStreamOutputs")){
            assertThat(event.path("round").isIntegralNumber()&&event.path("round").canConvertToInt()).isTrue();assertThat(event.path("round").intValue()).isIn(0,1);
        }
        for(int round=0;round<2;round++){
            var provider=receipt.path("providerResponses").get(round);String expected="owned-answer-"+nonce+"-"+(round+1);
            assertThat(provider.path("requestOrdinal").isIntegralNumber()&&provider.path("requestOrdinal").canConvertToInt()).isTrue();assertThat(provider.path("requestOrdinal").intValue()).isEqualTo(round+1);
            assertThat(provider.path("marker").textValue()).isEqualTo(expected);assertThat(provider.path("inputMarker").textValue()).isEqualTo("owned-input-"+nonce+"-"+(round+1));
            assertThat(provider.path("requestLastUserSha256").textValue()).matches("[0-9a-f]{64}");
            int answers=0,content=0;StringBuilder actualContent=new StringBuilder();
            for(var event:receipt.path("agentStreamOutputs"))if(event.path("round").intValue()==round){
                if(event.path("type").asText().equals("answer")){answers++;assertThat(event.path("actualAnswer").textValue()).isEqualTo(expected);}
                if(event.path("type").asText().equals("llm_output")){content++;assertThat(event.path("actualContent").isTextual()).isTrue();actualContent.append(event.path("actualContent").textValue());}
            }
            assertThat(answers).isEqualTo(1);assertThat(content).isGreaterThanOrEqualTo(1);assertThat(actualContent.toString()).isEqualTo(expected);
        }
    }
    private com.fasterxml.jackson.databind.node.ObjectNode knownAgentStreamReceipt(){
        String nonce="00000000-0000-0000-0000-000000000001";var receipt=json.createObjectNode().put("nonce",nonce);
        var responses=receipt.putArray("providerResponses");var outputs=receipt.putArray("agentStreamOutputs");
        for(int round=0;round<2;round++){
            String marker="owned-answer-"+nonce+"-"+(round+1);responses.addObject().put("requestOrdinal",round+1).put("marker",marker).put("inputMarker","owned-input-"+nonce+"-"+(round+1)).put("requestLastUserSha256","0".repeat(64));
            outputs.addObject().put("round",round).put("type","llm_output").put("actualContent",marker);
            outputs.addObject().put("round",round).put("type","answer").put("actualAnswer",marker);
        }
        return receipt;
    }
    @Test void agentStreamMarkerOracleAcceptsDistinctActualResponses(){verifyAgentStreamMarkers(knownAgentStreamReceipt());}
    @ParameterizedTest @ValueSource(strings={"swapped-answer","replayed-answer","swapped-content","provider-ordinal","missing-provider"})
    void agentStreamMarkerOracleRejectsCrossTurnReplay(String mutation){
        var receipt=knownAgentStreamReceipt();var outputs=(com.fasterxml.jackson.databind.node.ArrayNode)receipt.path("agentStreamOutputs");
        String first=outputs.get(1).path("actualAnswer").asText(),second=outputs.get(3).path("actualAnswer").asText();
        switch(mutation){
            case "swapped-answer"->{((com.fasterxml.jackson.databind.node.ObjectNode)outputs.get(1)).put("actualAnswer",second);((com.fasterxml.jackson.databind.node.ObjectNode)outputs.get(3)).put("actualAnswer",first);}
            case "replayed-answer"->((com.fasterxml.jackson.databind.node.ObjectNode)outputs.get(3)).put("actualAnswer",first);
            case "swapped-content"->{((com.fasterxml.jackson.databind.node.ObjectNode)outputs.get(0)).put("actualContent",second);((com.fasterxml.jackson.databind.node.ObjectNode)outputs.get(2)).put("actualContent",first);}
            case "provider-ordinal"->((com.fasterxml.jackson.databind.node.ObjectNode)receipt.path("providerResponses").get(1)).put("requestOrdinal",1);
            default->receipt.remove("providerResponses");
        }
        assertThatThrownBy(()->verifyAgentStreamMarkers(receipt)).as(mutation).isInstanceOf(AssertionError.class);
    }

    private List<JsonNode> modelPoints(List<Captured> requests)throws Exception{
        var result=new ArrayList<JsonNode>();
        for(var capture:requests){
            assertThat(capture.type()).startsWith("application/x-protobuf");
            var request=io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest.parseFrom(capture.body());
            assertThat(request.getUnknownFields().asMap()).isEmpty();
            for(var resource:request.getResourceMetricsList())for(var scope:resource.getScopeMetricsList())for(var metric:scope.getMetricsList()){
                assertThat(resource.getUnknownFields().asMap()).isEmpty();assertThat(resource.getResource().getUnknownFields().asMap()).isEmpty();
                assertThat(resource.getResource().getDroppedAttributesCount()).isZero();
                assertThat(scope.getUnknownFields().asMap()).isEmpty();assertThat(scope.getScope().getUnknownFields().asMap()).isEmpty();
                assertThat(scope.getScope().getAttributesList()).as("pinned SDK has no scope attributes").isEmpty();
                assertThat(scope.getScope().getDroppedAttributesCount()).isZero();
                assertThat(metric.getUnknownFields().asMap()).isEmpty();
                assertThat(metric.hasHistogram()).as("only actual model histogram").isTrue();assertThat(metric.getHistogram().getUnknownFields().asMap()).isEmpty();
                for(var point:metric.getHistogram().getDataPointsList()){
                    assertThat(point.getUnknownFields().asMap()).isEmpty();assertThat(point.getFlags()).isZero();assertThat(point.hasSum()).isTrue();
                    assertThat(point.getExemplarsList()).as("pinned source has no exemplar context").isEmpty();
                    var node=json.createObjectNode().put("name",metric.getName()).put("description",metric.getDescription()).put("scope",scope.getScope().getName()).put("scopeVersion",scope.getScope().getVersion())
                        .put("resourceSchema",resource.getSchemaUrl()).put("scopeSchema",scope.getSchemaUrl()).put("unit",metric.getUnit()).put("temporality",metric.getHistogram().getAggregationTemporalityValue())
                        .put("start",point.getStartTimeUnixNano()).put("end",point.getTimeUnixNano()).put("count",point.getCount()).put("sum",point.getSum());
                    node.put("hasMin",point.hasMin()).put("hasMax",point.hasMax());
                    if(point.hasMin()){assertThat(Double.isFinite(point.getMin())).isTrue();node.put("min",point.getMin());}
                    if(point.hasMax()){assertThat(Double.isFinite(point.getMax())).isTrue();node.put("max",point.getMax());}
                    node.set("bounds",json.valueToTree(point.getExplicitBoundsList()));node.set("buckets",json.valueToTree(point.getBucketCountsList()));
                    var attributes=json.createObjectNode();for(var entry:point.getAttributesList()){assertThat(attributes.has(entry.getKey())).isFalse();assertThat(entry.getUnknownFields().asMap()).isEmpty();assertThat(entry.getValue().getUnknownFields().asMap()).isEmpty();assertThat(entry.getValue().hasStringValue()).isTrue();attributes.put(entry.getKey(),entry.getValue().getStringValue());}node.set("attributes",attributes);
                    var owner=json.createObjectNode();for(var entry:resource.getResource().getAttributesList()){assertThat(owner.has(entry.getKey())).isFalse();assertThat(entry.getUnknownFields().asMap()).isEmpty();assertThat(entry.getValue().getUnknownFields().asMap()).isEmpty();assertThat(entry.getValue().hasStringValue()).isTrue();owner.put(entry.getKey(),entry.getValue().getStringValue());}node.set("resource",owner);result.add(node);
                }
            }
        }
        return result;
    }
    private void verifyModelPointSets(List<JsonNode> source,List<JsonNode> collector,boolean enabled,String expectedProducer){
        // Every point is reconciled, including the SDK's own operational histogram.
        assertThat(source).isNotEmpty();assertThat(collector).containsExactlyInAnyOrderElementsOf(source);
        var model=source.stream().filter(p->p.path("name").textValue().equals("bank.jiuwen.llm.execution.duration")).toList();
        var operational=source.stream().filter(p->p.path("name").textValue().equals("otel.sdk.metric_reader.collection.duration")).toList();
        assertThat(operational).isNotEmpty();
        if(enabled)assertThat(model.stream().map(p->p.path("count").longValue()).toList()).contains(1L,2L);else assertThat(model).isEmpty();
        var identities=new HashMap<String,JsonNode>();var totals=new HashMap<String,Map<Long,JsonNode>>();
        for(var point:source){
            for(String field:List.of("name","description","scope","scopeVersion","resourceSchema","scopeSchema","unit"))assertThat(point.path(field).isTextual()).as(field).isTrue();
            String name=point.path("name").textValue();boolean isModel=name.equals("bank.jiuwen.llm.execution.duration");
            assertThat(isModel||name.equals("otel.sdk.metric_reader.collection.duration")).as("unexpected source metric").isTrue();
            for(String field:List.of("count","start","end","temporality"))assertThat(point.path(field).isIntegralNumber()&&point.path(field).canConvertToLong()).as(field).isTrue();
            assertThat(point.path("temporality").longValue()).isEqualTo(2);long count=point.path("count").longValue();assertThat(count).isIn(1L,2L);
            assertThat(point.path("start").longValue()).isPositive();assertThat(point.path("end").longValue()).isGreaterThanOrEqualTo(point.path("start").longValue());
            assertThat(point.path("sum").isNumber()).isTrue();double sum=point.path("sum").doubleValue();assertThat(Double.isFinite(sum)&&sum>=0).isTrue();if(isModel)assertThat(sum).isGreaterThan(0);
            assertThat(point.path("attributes").isObject()&&point.path("resource").isObject()).isTrue();
            assertThat(point.path("resource").path("system_key").textValue()).isEqualTo(SYSTEM);assertThat(point.path("resource").path("producer.id").textValue()).isEqualTo(expectedProducer);assertThat(point.path("resource").path("service.name").textValue()).isEqualTo("owned-model-agent");
            if(isModel){
                assertThat(point.path("scope").textValue()).isEqualTo("bank.native-execution");assertThat(point.path("unit").textValue()).isEqualTo("ms");assertThat(point.path("attributes").isEmpty()).isTrue();
                assertThat(point.path("bounds")).isEqualTo(json.valueToTree(List.of(5d,10d,25d,50d,100d,200d,500d,1000d,2000d,5000d,10000d,30000d,60000d)));
                assertThat(point.path("buckets").isArray()&&point.path("buckets").size()==14).isTrue();
            }else{
                assertThat(point.path("scope").textValue()).isEqualTo("io.opentelemetry.sdk.metrics");assertThat(point.path("unit").textValue()).isEqualTo("s");
                assertThat(point.path("bounds").isArray()&&point.path("bounds").isEmpty()).isTrue();assertThat(point.path("buckets").isArray()&&point.path("buckets").size()==1).isTrue();
                assertThat(point.path("attributes").size()).isEqualTo(2);assertThat(point.path("attributes").path("otel.component.type").textValue()).isEqualTo("periodic_metric_reader");
                assertThat(point.path("attributes").path("otel.component.name").textValue()).matches("periodic_metric_reader/[0-9]+");
            }
            long observed=0;for(var bucket:point.path("buckets")){assertThat(bucket.isIntegralNumber()&&bucket.canConvertToLong()).isTrue();assertThat(bucket.longValue()).isBetween(0L,count-observed);observed+=bucket.longValue();}assertThat(observed).isEqualTo(count);
            var identity=identities.putIfAbsent(name,point);if(identity!=null)for(String field:List.of("description","scope","scopeVersion","resourceSchema","scopeSchema","unit","temporality","start","resource"))assertThat(point.path(field)).as("single source "+field).isEqualTo(identity.path(field));
            var old=totals.computeIfAbsent(name,k->new HashMap<>()).putIfAbsent(count,point);if(old!=null){assertThat(point.path("sum")).isEqualTo(old.path("sum"));assertThat(point.path("buckets")).isEqualTo(old.path("buckets"));}
        }
    }

    private com.fasterxml.jackson.databind.node.ObjectNode knownModelPoint(long count){
        var point=json.createObjectNode().put("name","bank.jiuwen.llm.execution.duration").put("description","Real original Model duration").put("scope","bank.native-execution").put("scopeVersion","").put("resourceSchema","").put("scopeSchema","")
            .put("unit","ms").put("temporality",2).put("start",1000000000L).put("end",1000000000L+count*200000000L).put("count",count).put("sum",count*80d);
        point.set("attributes",json.createObjectNode());point.set("resource",json.createObjectNode().put("system_key",SYSTEM).put("producer.id","owned").put("service.name","owned-model-agent"));
        point.set("bounds",json.valueToTree(List.of(5d,10d,25d,50d,100d,200d,500d,1000d,2000d,5000d,10000d,30000d,60000d)));
        var buckets=new ArrayList<Long>(Collections.nCopies(14,0L));buckets.set(4,count);point.set("buckets",json.valueToTree(buckets));return point;
    }
    private com.fasterxml.jackson.databind.node.ObjectNode knownSdkCollectionPoint(){
        var point=knownModelPoint(1).deepCopy().put("name","otel.sdk.metric_reader.collection.duration").put("scope","io.opentelemetry.sdk.metrics").put("unit","s").put("sum",0.001);
        point.set("bounds",json.createArrayNode());point.set("buckets",json.createArrayNode().add(1));point.set("attributes",json.createObjectNode().put("otel.component.name","periodic_metric_reader/0").put("otel.component.type","periodic_metric_reader"));return point;
    }
    @Test void modelOracleMustAccountForSdkOperationalTelemetryWithoutCallingItModel(){
        var points=List.<JsonNode>of(knownModelPoint(1),knownModelPoint(2),knownSdkCollectionPoint());verifyModelPointSets(points,points,true,"owned");
        var onlySdk=List.<JsonNode>of(knownSdkCollectionPoint());verifyModelPointSets(onlySdk,onlySdk,false,"owned");
        assertThatThrownBy(()->verifyModelPointSets(List.of(),List.of(),true,"owned")).isInstanceOf(AssertionError.class);
        assertThatThrownBy(()->verifyModelPointSets(points,List.of(),true,"owned")).isInstanceOf(AssertionError.class);
    }
    @ParameterizedTest @ValueSource(strings={"count","floating-count","overflow-count","unit","temporality","floating-temporality","bucket","bounds","attributes","owner","reset","resource-mix","description","missing-sum"})
    void modelOracleRejectsMalformedOrMixedSnapshots(String mutation){
        var one=knownModelPoint(1);var two=knownModelPoint(2);var changed=mutation.equals("reset")||mutation.equals("resource-mix")||mutation.equals("description")?two:one;
        switch(mutation){
            case "count"->changed.put("count",3);
            case "floating-count"->changed.put("count",1d);
            case "overflow-count"->changed.put("count",new java.math.BigInteger("18446744073709551617"));
            case "unit"->changed.put("unit","s");
            case "temporality"->changed.put("temporality",1);
            case "floating-temporality"->changed.put("temporality",2d);
            case "bucket"->changed.set("buckets",json.createArrayNode().add(1));
            case "bounds"->changed.set("bounds",json.createArrayNode());
            case "attributes"->changed.set("attributes",json.createObjectNode().put("session_id","forbidden"));
            case "owner"->((com.fasterxml.jackson.databind.node.ObjectNode)changed.path("resource")).put("producer.id","wrong");
            case "reset"->changed.put("start",1100000000L);
            case "resource-mix"->((com.fasterxml.jackson.databind.node.ObjectNode)changed.path("resource")).put("extra-source","other");
            case "description"->changed.put("description","different instrument");
            default->changed.remove("sum");
        }
        var points=List.<JsonNode>of(one,two);assertThatThrownBy(()->verifyModelPointSets(points,points,true,"owned")).as(mutation).isInstanceOf(AssertionError.class);
    }

    @ParameterizedTest @ValueSource(strings={"scope-attribute","scope-dropped","resource-dropped","flags","missing-sum","min","max","exemplar"})
    void modelRawProjectionMustNotEraseCollectorChanges(String mutation)throws Exception {
        var point=io.opentelemetry.proto.metrics.v1.HistogramDataPoint.newBuilder().setStartTimeUnixNano(1).setTimeUnixNano(2).setCount(1).setSum(1).addBucketCounts(1);
        var scope=io.opentelemetry.proto.common.v1.InstrumentationScope.newBuilder().setName("bank.native-execution");
        var resource=io.opentelemetry.proto.resource.v1.Resource.newBuilder();
        var original=modelProjectionCapture(point,scope,resource);
        switch(mutation){
            case "scope-attribute"->scope.addAttributes(io.opentelemetry.proto.common.v1.KeyValue.newBuilder().setKey("changed").setValue(io.opentelemetry.proto.common.v1.AnyValue.newBuilder().setStringValue("collector")));
            case "scope-dropped"->scope.setDroppedAttributesCount(1);
            case "resource-dropped"->resource.setDroppedAttributesCount(1);
            case "flags"->point.setFlags(1);
            case "missing-sum"->point.clearSum();
            case "min"->point.setMin(1);
            case "max"->point.setMax(1);
            case "exemplar"->point.addExemplars(io.opentelemetry.proto.metrics.v1.Exemplar.newBuilder().setTimeUnixNano(2).setAsDouble(1));
            default->throw new IllegalArgumentException(mutation);
        }
        var changed=modelProjectionCapture(point,scope,resource);
        assertThatThrownBy(()->assertThat(modelPoints(List.of(changed))).containsExactlyInAnyOrderElementsOf(modelPoints(List.of(original))))
                .as("collector-only protobuf change "+mutation).isInstanceOf(AssertionError.class);
    }
    private Captured modelProjectionCapture(io.opentelemetry.proto.metrics.v1.HistogramDataPoint.Builder point,
            io.opentelemetry.proto.common.v1.InstrumentationScope.Builder scope,io.opentelemetry.proto.resource.v1.Resource.Builder resource){
        var metric=io.opentelemetry.proto.metrics.v1.Metric.newBuilder().setName("bank.jiuwen.llm.execution.duration").setUnit("ms")
            .setHistogram(io.opentelemetry.proto.metrics.v1.Histogram.newBuilder().setAggregationTemporalityValue(2).addDataPoints(point));
        var request=io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest.newBuilder()
            .addResourceMetrics(io.opentelemetry.proto.metrics.v1.ResourceMetrics.newBuilder().setResource(resource)
                .addScopeMetrics(io.opentelemetry.proto.metrics.v1.ScopeMetrics.newBuilder().setScope(scope).addMetrics(metric))).build();
        return new Captured(request.toByteArray(),200,"application/x-protobuf",new byte[0]);
    }

    @Test void httpProjectionUsesTheRequestedMetricIdentity(){
        var expected=new MetricQueryResult("RUN-005","gen_ai.client.operation.duration","5m",List.of(),MetricDataStatus.NO_DATA,null,-1,"sql",MetricThresholdStatus.UNKNOWN,Map.of(SYSTEM,MetricDataStatus.NO_DATA));
        var document=json.createObjectNode().put("code",0);document.putObject("data").set("RUN-005",json.valueToTree(expected));
        var meta=document.putObject("meta");meta.set("applied_systems",json.valueToTree(List.of(SYSTEM)));meta.put("scope_kind","AUTHORIZED_SET");
        verifyHttpProjection(document,expected);
    }

    @org.junit.jupiter.api.io.TempDir Path unitWork;
    @Test void interruptedOwnedJvmIsReapedAndCallerKeepsInterrupt() throws Exception {
        run=unitWork;
        Path src=run.resolve("OwnedBlock.java");
        Files.writeString(src,"""
            public class OwnedBlock {
                public static void main(String[] a) throws Exception {
                    java.nio.file.Files.writeString(java.nio.file.Path.of(a[0]),"ready");
                    new java.util.concurrent.CountDownLatch(1).await();
                }
            }
            """,StandardOpenOption.CREATE_NEW);
        tool("javac",List.of("-d",slash(run),slash(src)),"compile-block",Duration.ofSeconds(30));
        Path ready=run.resolve("blocking.ready");
        var preserved=new AtomicBoolean();var caught=new AtomicReference<Throwable>();
        Thread thread=new Thread(()->{
            try {runProcess(List.of(Path.of(System.getProperty("java.home"),"bin","java.exe").toString(),"-cp",slash(run),"OwnedBlock",slash(ready)),"blocking",Duration.ofSeconds(45),Map.of());}
            catch(Throwable failure){preserved.set(Thread.currentThread().isInterrupted());caught.set(failure);}
        });
        try {
            thread.start();long deadline=System.nanoTime()+Duration.ofSeconds(15).toNanos();
            while(!Files.exists(ready)){assertThat(System.nanoTime()<deadline).isTrue();Thread.sleep(20);}
            thread.interrupt();thread.join(15000);
            assertThat(thread.isAlive()).isFalse();assertThat(caught.get()).isInstanceOf(InterruptedException.class);
            assertThat(preserved).as("caller sees its interruption after owned child cleanup").isTrue();
            assertThat(owned).allSatisfy(p->assertThat(p.isAlive()).isFalse());
            assertThat(exits).anySatisfy(e->{assertThat(e.get("label")).isEqualTo("blocking");assertThat(e.get("actualExit")).isNotEqualTo(0);});
        } finally {
            thread.interrupt();for(Process p:owned)if(p.isAlive()){p.destroyForcibly();p.waitFor(10,TimeUnit.SECONDS);}
            thread.join(15000);
            System.out.println("M5_INTERRUPTION_CONTROL "+json.writeValueAsString(Map.of("preserved",preserved.get(),"children",exits)));
        }
    }

    private void verifyPointSets(List<JsonNode> sourcePoints,List<JsonNode> collectorPoints,boolean enabled,String expectedProducer) {
                        assertThat(collectorPoints).as("actual source/collector point multiset, not aggregate sent counters").containsExactlyInAnyOrderElementsOf(sourcePoints);
                        boolean active=enabled;
                        if(active) {
                            assertThat(sourcePoints).isNotEmpty();
                            for(var point:sourcePoints) {
                                assertThat(point.path("name").asText()).isEqualTo("bank.jiuwen.tool.execution.count");
                                assertThat(point.path("scope").asText()).isEqualTo("bank.native-execution");
                                assertThat(point.path("unit").asText()).isEqualTo("{call}");
                                assertThat(point.path("value").asLong()).isEqualTo(2);
                                assertThat(point.path("tool").asText()).isEqualTo("query_balance");
                                assertThat(point.path("producer").asText()).isEqualTo(expectedProducer);
                                assertThat(point.path("system").asText()).isEqualTo(SYSTEM);
                                assertThat(point.path("service").asText()).isEqualTo("balance-agent");
                                assertThat(point.path("start").asLong()).isPositive();
                                assertThat(point.path("end").asLong()).isGreaterThanOrEqualTo(point.path("start").asLong());
                            }
                        } else assertThat(sourcePoints).isEmpty();
    }

    @Test void pointSetOracleRejectsEmptyMismatchWrongOwnerValueAndTime() throws Exception {
        var point=json.createObjectNode().put("name","bank.jiuwen.tool.execution.count").put("scope","bank.native-execution")
                .put("unit","{call}").put("value",2).put("tool","query_balance").put("producer","owned")
                .put("system",SYSTEM).put("service","balance-agent").put("start",1).put("end",2);
        verifyPointSets(List.of(point),List.of(point),true,"owned");
        assertThatThrownBy(()->verifyPointSets(List.of(),List.of(),true,"owned")).isInstanceOf(AssertionError.class);
        assertThatThrownBy(()->verifyPointSets(List.of(point),List.of(),true,"owned")).isInstanceOf(AssertionError.class);
        for(String key:List.of("value","start","scope","producer","system","tool")) {
            var bad=point.deepCopy();if(key.equals("value") || key.equals("start"))bad.put(key,0);else bad.put(key,"wrong");
            assertThatThrownBy(()->verifyPointSets(List.of(bad),List.of(bad),true,"owned")).as(key).isInstanceOf(AssertionError.class);
        }
        assertThatThrownBy(()->verifyPointSets(List.of(point),List.of(point),false,"owned")).isInstanceOf(AssertionError.class);
    }

    /** Independent v1 identity reconstruction from actual wire; no parser/MetricObservation helpers. */
    private List<Map<String,Object>> expectedFacts(List<JsonNode> points,int precision) throws Exception {
        assertThat(precision).isEqualTo(6);assertThat(points).isNotEmpty();
        Map<String,Map<String,Object>> unique=new TreeMap<>();
        for(JsonNode point:points) {
            var resource=expandedAttributes(point.path("resourceAttributes"));
            var attributes=expandedAttributes(point.path("pointAttributes"));
            var material=Arrays.asList("otlp-source-series-v1",resource,point.path("scope").asText(),
                    point.path("scopeVersion").asText(),point.path("name").asText(),point.path("unit").asText(),attributes);
            String series=bytesSha(json.writeValueAsBytes(material));
            Instant start=nanos(point.path("start").longValue()),end=nanos(point.path("end").longValue());
            String raw=String.join("|","AGT-020","ai.agent.tool.execution.count",start.toString(),end.toString(),"raw",
                    Double.toString(point.path("value").doubleValue()),"","","","","","[]","[]",
                    "{tool_name="+point.path("tool").asText()+"}","COUNTER","CUMULATIVE","otlp","FRESH",end.toString());
            String fingerprint=bytesSha((bytesSha(raw.getBytes(StandardCharsets.UTF_8))+"|series|"+series).getBytes(StandardCharsets.UTF_8));
            Map<String,Object> expected=new LinkedHashMap<>();
            expected.put("fingerprint",fingerprint);expected.put("source_series_key",series);expected.put("system_key",point.path("system").asText());
            expected.put("metric_id","AGT-020");expected.put("canonical_name","ai.agent.tool.execution.count");
            expected.put("window_start",roundMicros(start));expected.put("window_end",roundMicros(end));expected.put("observed_at",roundMicros(end));
            expected.put("metric_value",point.path("value").doubleValue());expected.put("tags_json",Map.of("tool_name",point.path("tool").asText()));
            expected.put("agg_window","raw");expected.put("instrument_type","COUNTER");expected.put("temporality","CUMULATIVE");
            expected.put("source","otlp");expected.put("status","FRESH");
            var previous=unique.putIfAbsent(fingerprint,expected);if(previous!=null)assertThat(expected).isEqualTo(previous);
        }
        return new ArrayList<>(unique.values());
    }
    private Map<String,Object> expandedAttributes(JsonNode attributes) {
        assertThat(attributes.isObject()).isTrue();Map<String,Object> result=new TreeMap<>();
        attributes.fields().forEachRemaining(entry->{
            var value=entry.getValue();assertThat(value.isObject() && value.size()==1 && value.path("stringValue").isTextual()).isTrue();
            var expanded=new LinkedHashMap<String,Object>();expanded.put("stringValue",value.path("stringValue").asText());
            expanded.put("intValue",null);expanded.put("doubleValue",null);expanded.put("boolValue",null);result.put(entry.getKey(),expanded);
        });return result;
    }
    private void verifyFacts(List<JsonNode> points,List<Map<String,Object>> rows,int precision) throws Exception {
        var expected=expectedFacts(points,precision);assertThat(rows).hasSize(expected.size());
        Map<String,Map<String,Object>> actual=new HashMap<>();
        for(var row:rows)assertThat(actual.put((String)row.get("fingerprint"),row)).as("duplicate SQL fingerprint").isNull();
        assertThat(actual.keySet()).containsExactlyInAnyOrderElementsOf(expected.stream().map(r->(String)r.get("fingerprint")).toList());
        for(var fact:expected) {
            var row=actual.get(fact.get("fingerprint"));
            for(var field:fact.entrySet()) {
                Object value=row.get(field.getKey());
                if(Set.of("window_start","window_end","observed_at").contains(field.getKey()))value=sqlInstant(value);
                else if(field.getKey().equals("tags_json"))value=json.readValue(clob(value),Map.class);
                assertThat(value).as("wire/Fact "+field.getKey()).isEqualTo(field.getValue());
            }
            for(String key:List.of("sample_count","sample_sum","p50","p95","p99"))assertThat(row.get(key)).as(key).isNull();
            for(String key:List.of("bucket_counts_json","explicit_bounds_json"))assertThat(json.readTree(clob(row.get(key)))).isEqualTo(json.createArrayNode());
        }
        assertThat(rows.stream().map(r->r.get("source_series_key")).distinct().count()).as("one original SDK/source owner").isEqualTo(1);
    }
    private static Instant nanos(long value){return Instant.ofEpochSecond(value/1_000_000_000L,value%1_000_000_000L);}
    private static Instant roundMicros(Instant value) {
        long nanos=value.getNano();long rounded=((nanos+500)/1000)*1000;
        return Instant.ofEpochSecond(value.getEpochSecond(),rounded);
    }
    private static Instant sqlInstant(Object value) {
        if(value instanceof java.sql.Timestamp timestamp)return timestamp.toInstant();
        if(value instanceof java.time.OffsetDateTime time)return time.toInstant();
        if(value instanceof Instant time)return time;
        throw new AssertionError("UNSUPPORTED_SQL_TIMESTAMP_TYPE");
    }
    private void verifyAbsence(String mode,MetricQueryResult direct,MetricQueryResult governed) {
        var expected=mode.equals("waiting-source") ? MetricDataStatus.WAITING_SOURCE : MetricDataStatus.NO_DATA;
        for(var result:List.of(direct,governed)){assertThat(result.points()).isEmpty();assertThat(result.status()).isEqualTo(expected);}
    }
    @FunctionalInterface interface CleanupStep {void run() throws Exception;}
    final List<String> cleanupFailures=new CopyOnWriteArrayList<>();
    private void cleanupSteps(CleanupStep... steps) throws Exception {
        Throwable primary=null;boolean interrupted=Thread.interrupted();int index=0;
        try {
            for(CleanupStep step:steps) {
                try {step.run();}
                catch(Throwable failure) {
                    if(failure instanceof InterruptedException)interrupted=true;
                    interrupted |= Thread.interrupted();
                    cleanupFailures.add("step-"+index+":"+failure.getClass().getSimpleName());
                    if(primary==null)primary=failure;else primary.addSuppressed(failure);
                }
                index++;
            }
            if(primary instanceof Exception exception)throw exception;
            if(primary instanceof Error error)throw error;
            if(primary!=null)throw new AssertionError(primary);
        } finally {if(interrupted)Thread.currentThread().interrupt();}
    }
    private void reapOwnedProcesses() throws Exception {
        List<CleanupStep> reaps = new ArrayList<>();
        for (Process process : owned) {
            reaps.add(() -> {
                if (!process.isAlive()) return;
                process.destroyForcibly();
                assertThat(process.waitFor(10, TimeUnit.SECONDS))
                        .as("owned child exited: %s", process.pid()).isTrue();
            });
        }
        cleanupSteps(reaps.toArray(CleanupStep[]::new));
    }

    @Test void modelCleanupReapsLaterOwnedProcessAfterFirstFailure() throws Exception {
        run = unitWork;
        Path source = Files.writeString(run.resolve("CleanupBlock.java"), """
                public class CleanupBlock {
                    public static void main(String[] args) throws Exception {
                        new java.util.concurrent.CountDownLatch(1).await();
                    }
                }
                """);
        var firstFailure = new IllegalStateException("first owned process cleanup failure");
        owned.add(new Process() {
            @Override public boolean isAlive() { return true; }
            @Override public void destroy() { throw firstFailure; }
            @Override public java.io.OutputStream getOutputStream() { throw new UnsupportedOperationException(); }
            @Override public java.io.InputStream getInputStream() { throw new UnsupportedOperationException(); }
            @Override public java.io.InputStream getErrorStream() { throw new UnsupportedOperationException(); }
            @Override public int waitFor() { throw new UnsupportedOperationException(); }
            @Override public int exitValue() { throw new IllegalThreadStateException(); }
        });
        Process later = startProcess(List.of(Path.of(System.getProperty("java.home"), "bin", "java.exe")
                .toString(), slash(source)), "later-owned-child", Map.of());
        var laterCheck = new AtomicBoolean();
        try {
            assertThat(later.isAlive()).isTrue();
            assertThat(catchThrowable(() -> cleanupSteps(this::reapOwnedProcesses, () -> laterCheck.set(true))))
                    .isSameAs(firstFailure);
            assertThat(later.isAlive()).isFalse();
            assertThat(laterCheck).isTrue();
            assertThat(cleanupFailures).contains("step-0:IllegalStateException");
            System.out.println("M10_CLEANUP_CONTROL " + json.writeValueAsString(Map.of(
                    "laterOwnedPid", later.pid(), "laterOwnedExit", later.exitValue(),
                    "firstFailure", firstFailure.getClass().getSimpleName(), "laterCheckRan", laterCheck.get())));
        } finally {
            if (later.isAlive()) {
                later.destroyForcibly();
                assertThat(later.waitFor(10, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    private JsonNode knownPoint(int index) {
        var p=json.createObjectNode().put("name","bank.jiuwen.tool.execution.count").put("scope","bank.native-execution")
                .put("scopeVersion","").put("unit","{call}").put("value",2).put("tool","query_balance")
                .put("producer","owned").put("system",SYSTEM).put("service","balance-agent")
                .put("start",1000000501L).put("end",index==0 ? 2000000499L : 3000000499L);
        p.set("resourceAttributes",json.valueToTree(Map.of("producer.id",Map.of("stringValue","owned"),
                "service.name",Map.of("stringValue","balance-agent"),"system_key",Map.of("stringValue",SYSTEM))));
        p.set("pointAttributes",json.valueToTree(Map.of("tool_name",Map.of("stringValue","query_balance"))));return p;
    }
    private Map<String,Object> knownFact(int index) {
        var r=new LinkedHashMap<String,Object>();r.put("id",index+1L);r.put("system_key",SYSTEM);r.put("metric_id","AGT-020");
        r.put("canonical_name","ai.agent.tool.execution.count");r.put("metric_value",2d);r.put("agg_window","raw");
        r.put("instrument_type","COUNTER");r.put("temporality","CUMULATIVE");r.put("source","otlp");r.put("status","FRESH");
        r.put("tags_json","{\"tool_name\":\"query_balance\"}");r.put("bucket_counts_json","[]");r.put("explicit_bounds_json","[]");
        r.put("window_start",java.sql.Timestamp.from(Instant.parse("1970-01-01T00:00:01.000001Z")));
        r.put("window_end",java.sql.Timestamp.from(Instant.ofEpochSecond(index==0 ? 2 : 3)));r.put("observed_at",r.get("window_end"));
        r.put("source_series_key","71667d093eb1fb352006187e6903857073cd7c68015a521e63c78f321cb65895");
        r.put("fingerprint",index==0 ? "c71f83a7fd933fd96f6b30417d3535173bed2bf0a114b3e51df4c655e440d067" : "52cf73377abe271964e0ea4a9049bf24b9b618896015b6674c0dddba00f03495");return r;
    }
    @Test void factReconciliationAcceptsIndependentlyCalculatedKnownTuple() throws Exception {
        verifyFacts(List.of(knownPoint(0),knownPoint(1)),List.of(knownFact(0),knownFact(1)),6);
    }
    @ParameterizedTest @ValueSource(strings={"dropped","time","series","fingerprint","extra-resource","scope-version"})
    void factReconciliationRejectsMissingOrWrongOrigin(String mutation) {
        List<JsonNode> points=new ArrayList<>(List.of(knownPoint(0),knownPoint(1)));
        List<Map<String,Object>> rows=new ArrayList<>(List.of(knownFact(0),knownFact(1)));
        switch(mutation) {
            case "dropped" -> rows.remove(1);
            case "time" -> rows.get(0).put("window_end",java.sql.Timestamp.from(Instant.ofEpochSecond(5)));
            case "series" -> rows.get(0).put("source_series_key","0".repeat(64));
            case "fingerprint" -> rows.get(0).put("fingerprint","0".repeat(64));
            case "extra-resource" -> ((com.fasterxml.jackson.databind.node.ObjectNode)points.get(0).path("resourceAttributes"))
                    .set("extra-owner",json.createObjectNode().put("stringValue","different"));
            case "scope-version" -> ((com.fasterxml.jackson.databind.node.ObjectNode)points.get(0)).put("scopeVersion","different");
            default -> throw new AssertionError(mutation);
        }
        assertThatThrownBy(()->verifyFacts(points,rows,6)).isInstanceOf(AssertionError.class);
    }
    @ParameterizedTest @ValueSource(strings={"waiting-source","native-off","unknown-producer","auth-rejected"})
    void absenceOracleRejectsWrongPortState(String mode) {
        var q=new MetricQuery("AGT-020","ai.agent.tool.execution.count",Instant.EPOCH,Instant.EPOCH,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM));
        var correct=mode.equals("waiting-source") ? MetricDataStatus.WAITING_SOURCE : MetricDataStatus.NO_DATA;
        var wrong=correct==MetricDataStatus.NO_DATA ? MetricDataStatus.WAITING_SOURCE : MetricDataStatus.NO_DATA;
        assertThatThrownBy(()->verifyAbsence(mode,MetricQueryResult.empty(q,wrong,"sql"),MetricQueryResult.empty(q,correct,"governed")))
                .isInstanceOf(AssertionError.class);
    }
    @Test void cleanupMustOutliveAnExitedCollector() throws Exception {
        run=unitWork;Path config=run.resolve("collector.yaml"),child=run.resolve("child.properties");
        Files.writeString(config,"owned-example");Files.writeString(child,"owned-example");
        Process exited=startProcess(List.of(Path.of(System.getProperty("java.home"),"bin","java.exe").toString(),"-version"),"already-exited",Map.of());
        assertThat(exited.waitFor(10,TimeUnit.SECONDS)).isTrue();var verified=new AtomicBoolean();
        assertThatThrownBy(()->cleanupSteps(()->stopCollector(exited),()->Files.deleteIfExists(config),()->Files.deleteIfExists(child),
                ()->verified.set(true),()->write("cleanup.json",Map.of("errors",cleanupFailures))))
                .isInstanceOf(AssertionError.class);
        assertThat(config).doesNotExist();assertThat(child).doesNotExist();assertThat(verified).isTrue();assertThat(run.resolve("cleanup.json")).exists();
        assertThat(exited.isAlive()).isFalse();
        System.out.println("M5_CLEANUP_CONTROL "+json.writeValueAsString(Map.of("case","collector-exited","errors",cleanupFailures,
                "children",exits,"configRemaining",Files.exists(config),"childConfigRemaining",Files.exists(child),"laterVerificationRan",verified.get())));
    }
    @Test void cleanupMustOutliveMissingRecordedConfig() throws Exception {
        run=unitWork;Path config=run.resolve("collector.yaml"),recorded=run.resolve("absent.yaml"),child=run.resolve("child.properties");
        Files.writeString(config,"owned-example");Files.writeString(child,"owned-example");var verified=new AtomicBoolean();
        assertThatThrownBy(()->cleanupSteps(()->assertThat(sha(config)).isEqualTo(sha(recorded)),()->Files.deleteIfExists(config),
                ()->Files.deleteIfExists(child),()->verified.set(true),()->write("cleanup.json",Map.of("errors",cleanupFailures))))
                .isInstanceOf(java.nio.file.NoSuchFileException.class);
        assertThat(config).doesNotExist();assertThat(child).doesNotExist();assertThat(verified).isTrue();assertThat(run.resolve("cleanup.json")).exists();
        System.out.println("M5_CLEANUP_CONTROL "+json.writeValueAsString(Map.of("case","config-copy-absent","errors",cleanupFailures,
                "configRemaining",Files.exists(config),"childConfigRemaining",Files.exists(child),"laterVerificationRan",verified.get())));
    }

    /** Human read boundary uses real sessions/CSRF; credentials never enter evidence. */
    private void verifyHttpBoundary(ServletWebServerApplicationContext app,MetricQuery query,MetricQueryResult expected) throws Exception {
        String base="http://127.0.0.1:"+app.getWebServer().getPort();
        var cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        var client=HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(3)).build();
        String previous=app.getEnvironment().getRequiredProperty("OBS_BOOTSTRAP_ADMIN_PASSWORD");
        String replacement="Owned-change-"+UUID.randomUUID()+"!Aa9";
        login(client,base,previous);
        var changed=humanPost(client,base,"/api/v1/auth/change-password",
                json.writeValueAsString(Map.of("oldPassword",previous,"newPassword",replacement)),"application/json",null);
        assertThat(changed.statusCode()).as("owned public password change").isEqualTo(200);
        assertThat(json.readTree(changed.body()).path("data").path("changed").asBoolean()).isTrue();
        // A public password change invalidates the previous session. Re-login with a fresh jar.
        cookies.getCookieStore().removeAll();
        login(client,base,replacement);
        String request=json.writeValueAsString(Map.of("metricIds",List.of(query.metricId()),"from",query.from(),
                "to",query.to(),"step","5m","systemKey",SYSTEM));
        String before=canonicalFacts(app.getBean(JdbcTemplate.class));
        var response=humanPost(client,base,"/api/v1/metrics/query/batch",request,"application/json",null);
        assertThat(response.statusCode()).as("owned human metrics batch").isEqualTo(200);
        // Only safe query content is retained; no login headers, cookies or CSRF values.
        assertThat(response.body().contains(previous) || response.body().contains(replacement) || response.body().contains(token)).isFalse();
        JsonNode document=json.readTree(response.body());write("query-http.json",document);
        verifyHttpProjection(document,expected);
        var denied=new LinkedHashMap<String,Object>();
        var anonymous=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        var anon=humanPost(anonymous,base,"/api/v1/metrics/query/batch",request,"application/json",null);
        var machine=humanPost(anonymous,base,"/api/v1/metrics/query/batch",request,"application/json",token);
        assertThat(anon.statusCode()).as("anonymous with valid CSRF").isEqualTo(401);
        assertThat(machine.statusCode()).as("machine ingest token is not a human session").isEqualTo(401);
        String outside=json.writeValueAsString(Map.of("metricIds",List.of(query.metricId()),"from",query.from(),
                "to",query.to(),"step","5m","systemKey","unregistered-meter-system"));
        var scoped=humanPost(client,base,"/api/v1/metrics/query/batch",outside,"application/json",null);
        assertThat(scoped.statusCode()).as("unregistered scope is refused").isEqualTo(403);
        for(var entry:Map.of("anonymous",anon,"ingest-token",machine,"outside-scope",scoped).entrySet()) {
            JsonNode body=json.readTree(entry.getValue().body());assertThat(body.path("data").isMissingNode() || body.path("data").isNull()).isTrue();
            denied.put(entry.getKey(),Map.of("http",entry.getValue().statusCode(),"code",body.path("code").asInt(),
                    "responseSha256",bytesSha(entry.getValue().body().getBytes(StandardCharsets.UTF_8))));
        }
        write("query-http-boundary.json",Map.of("loginHttp",200,"changePasswordHttp",200,"queryHttp",response.statusCode(),"denials",denied));
        assertThat(canonicalFacts(app.getBean(JdbcTemplate.class))).isEqualTo(before);
    }
    private void verifyHttpProjection(JsonNode document,MetricQueryResult expected) {
        assertThat(document.path("code").isIntegralNumber()).isTrue();
        assertThat(document.path("code").asInt()).isZero();
        assertThat(document.path("data").isObject() && document.path("data").size()==1).isTrue();
        JsonNode actual=document.path("data").path(expected.metricId()),contract=json.valueToTree(expected);
        assertThat(actual.isObject()).isTrue();
        for(String field:List.of("metricId","canonicalName","window","status","source","sourceUpdatedAt","points","source_states"))
            assertThat(actual.path(field)).as("HTTP/SQL "+field).isEqualTo(contract.path(field));
        assertThat(document.path("meta").path("applied_systems")).isEqualTo(json.valueToTree(List.of(SYSTEM)));
        assertThat(document.path("meta").path("scope_kind").asText()).isEqualTo("AUTHORIZED_SET");
    }
    private MetricQueryResult emptyHttpResult() {
        return new MetricQueryResult("AGT-020","ai.agent.tool.execution.count","5m",List.of(),MetricDataStatus.NO_DATA,
                null,0,"sql",MetricThresholdStatus.UNKNOWN,Map.of(SYSTEM,MetricDataStatus.NO_DATA));
    }
    private com.fasterxml.jackson.databind.node.ObjectNode validHttpProjection() {
        return json.valueToTree(Map.of("code",0,"data",Map.of("AGT-020",emptyHttpResult()),
                "meta",Map.of("applied_systems",List.of(SYSTEM),"scope_kind","AUTHORIZED_SET")));
    }
    @Test void httpProjectionAcceptsCorrectEmptyScope() {verifyHttpProjection(validHttpProjection(),emptyHttpResult());}
    @ParameterizedTest @ValueSource(strings={"source-states","applied-systems","scope-kind"})
    void httpProjectionRejectsLostScope(String mutation) {
        var document=validHttpProjection();
        if(mutation.equals("source-states"))((com.fasterxml.jackson.databind.node.ObjectNode)document.path("data").path("AGT-020")).remove("source_states");
        else if(mutation.equals("applied-systems"))document.withObject("meta").putArray("applied_systems").add("foreign-system");
        else document.withObject("meta").put("scope_kind","GLOBAL");
        assertThatThrownBy(()->verifyHttpProjection(document,emptyHttpResult())).isInstanceOf(AssertionError.class);
    }
    private void login(HttpClient client,String base,String password) throws Exception {
        String form="username=owned-meter-admin&password="+URLEncoder.encode(password,StandardCharsets.UTF_8);
        var response=humanPost(client,base,"/api/v1/auth/login",form,"application/x-www-form-urlencoded",null);
        assertThat(response.statusCode()).as("owned human login").isEqualTo(200);
        assertThat(json.readTree(response.body()).path("code").asInt()).isZero();
    }
    private HttpResponse<String> humanPost(HttpClient client,String base,String path,String body,String type,String machine) throws Exception {
        var csrf=client.send(HttpRequest.newBuilder(URI.create(base+"/api/v1/auth/csrf")).timeout(Duration.ofSeconds(5)).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(csrf.statusCode()).isEqualTo(200);JsonNode data=json.readTree(csrf.body()).path("data");
        assertThat(data.path("headerName").asText()).isEqualTo("X-XSRF-TOKEN");
        assertThat(data.path("token").isTextual() && !data.path("token").asText().isBlank()).isTrue();
        var request=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(10))
                .header("Content-Type",type).header("X-XSRF-TOKEN",data.path("token").asText());
        if(machine!=null)request.header("Authorization","Bearer "+machine);
        return client.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
    }
    private ServletWebServerApplicationContext start(String url) {
        SessionOutboxWorkerHttpAcceptanceTest.OwnedIsolation.redisAttempts.set(0);
        return (ServletWebServerApplicationContext)new SpringApplicationBuilder(ObservabilityBackendApplication.class,SessionOutboxWorkerHttpAcceptanceTest.OwnedIsolation.class)
                .initializers(app->app.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-meter-secrets",Map.of(
                        "OBS_INGEST_TOKEN",token,"OBS_BOOTSTRAP_ADMIN_USERNAME","owned-meter-admin","OBS_BOOTSTRAP_ADMIN_PASSWORD","Owned-"+UUID.randomUUID()+"!Aa9"))))
                .run("--server.port=0","--server.address=127.0.0.1","--management.server.port=0","--spring.datasource.url="+url,
                        "--spring.jpa.hibernate.ddl-auto=none","--spring.sql.init.mode=never","--management.health.redis.enabled=false",
                        "--spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration,org.springframework.boot.autoconfigure.data.redis.RedisReactiveAutoConfiguration,org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration",
                        "--observability.demo.seed-business-events=false","--observability.alerts.scheduler-enabled=false",
                        "--observability.lifecycle.reliable-fact.retry.enabled=false","--observability.metrics.legacy-snapshot-sync.enabled=false",
                        "--observability.studio.reader.enabled=false","--observability.metrics.legacy-realtime-warmup.enabled=false",
                        "--observability.metrics.cache.enabled=false","--observability.metrics.query-source=sql","--obs.ingest.legacy-dual-write=false",
                        "--observability.retention.days=0","--observability.session.identity-migration.run-on-startup=false");
    }
    private void installWaitingSourceControl(BackendMetricCatalog catalog) {
        var documents=catalog.listCatalog().stream().map(entry->{
            var doc=MetricCatalogDocument.fromEntry(entry,json);if(!entry.metricId().equals("AGT-020"))return doc;
            var payload=new LinkedHashMap<>(doc.payload());payload.put("status","WAITING_SOURCE");payload.put("targetStatus","WAITING_SOURCE");
            return new MetricCatalogDocument(doc.metricId(),doc.dimension(),doc.subDimension(),doc.dataSource(),doc.implementationMethod(),
                    doc.collection(),doc.businessPriority(),doc.implementationPriority(),"WAITING_SOURCE",doc.displayName(),payload);
        }).toList();
        catalog.replaceSnapshot(catalog.prepareSnapshot("2026-10-31.2",catalog.sourceSha256(),"owned-waiting-source-control",documents));
    }
    record Captured(byte[] body,int status,String type,byte[] response) { }
    final class Audit implements AutoCloseable {
        final HttpServer server;final ExecutorService executor=Executors.newCachedThreadPool();
        final List<Captured> requests=new CopyOnWriteArrayList<>();final List<String> errors=new CopyOnWriteArrayList<>();
        final AtomicInteger inFlight=new AtomicInteger(),sequence=new AtomicInteger();final String name,target;
        Audit(String name,String target) throws Exception {
            this.name=name;this.target=target;server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.setExecutor(executor);server.createContext("/v1/metrics",exchange->{
                inFlight.incrementAndGet();
                try {
                    byte[] body=exchange.getRequestBody().readAllBytes();
                    var builder=HttpRequest.newBuilder(URI.create(target)).timeout(Duration.ofSeconds(15))
                            .header("Content-Type",exchange.getRequestHeaders().getFirst("Content-Type"));
                    String auth=exchange.getRequestHeaders().getFirst("Authorization");if(auth!=null)builder.header("Authorization",auth);
                    String encoding=exchange.getRequestHeaders().getFirst("Content-Encoding");if(encoding!=null)builder.header("Content-Encoding",encoding);
                    var actual=HttpClient.newHttpClient().send(builder.POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),HttpResponse.BodyHandlers.ofByteArray());
                    Files.write(run.resolve(name+"-"+sequence.incrementAndGet()+".pb"),body,StandardOpenOption.CREATE_NEW);
                    requests.add(new Captured(body,actual.statusCode(),exchange.getRequestHeaders().getFirst("Content-Type"),actual.body()));
                    exchange.getResponseHeaders().set("Content-Type",actual.headers().firstValue("Content-Type").orElse("application/x-protobuf"));
                    exchange.sendResponseHeaders(actual.statusCode(),actual.body().length==0 ? -1 : actual.body().length);
                    if(actual.body().length>0)exchange.getResponseBody().write(actual.body());
                } catch(Exception failed) {
                    errors.add(failed.getClass().getSimpleName());exchange.sendResponseHeaders(500,-1);
                } finally {exchange.close();inFlight.decrementAndGet();}
            });server.start();
        }
        int port(){return server.getAddress().getPort();}
        List<Map<String,Object>> summary(){return requests.stream().map(r->Map.<String,Object>of("bodySha256",bytesSha(r.body()),"bytes",r.body().length,"status",r.status(),"contentType",r.type(),"responseSha256",bytesSha(r.response()))).toList();}
        public void close() throws Exception {int actualPort=port();server.stop(0);executor.shutdownNow();assertThat(executor.awaitTermination(10,TimeUnit.SECONDS)).isTrue();assertThat(errors).isEmpty();assertPortClosed(actualPort);}
    }
    private List<JsonNode> points(List<Captured> requests,OtlpProtobufDecoder decoder) throws Exception {
        List<JsonNode> result=new ArrayList<>();
        for(var request:requests) {
            assertThat(request.type()).startsWith("application/x-protobuf");
            for(var resource:decoder.decode("metrics",request.body()).path("resourceMetrics")) {
                Map<String,String> attrs=new HashMap<>();var resourceAttrs=json.createObjectNode();
                assertThat(resource.path("resource").path("droppedAttributesCount").asInt()).isZero();
                for(var attr:resource.path("resource").path("attributes")) {
                    assertThat(attr.path("value").isObject() && attr.path("value").size()==1 && attr.path("value").path("stringValue").isTextual()).isTrue();
                    assertThat(attrs.put(attr.path("key").asText(),attr.path("value").path("stringValue").asText())).isNull();
                    resourceAttrs.set(attr.path("key").asText(),attr.path("value").deepCopy());
                }
                for(var scope:resource.path("scopeMetrics")) for(var metric:scope.path("metrics")) {
                    assertThat(scope.path("scope").path("attributes").size()).isZero();
                    assertThat(scope.path("scope").path("droppedAttributesCount").asInt()).isZero();
                    assertThat(metric.has("sum")).isTrue();assertThat(metric.at("/sum/isMonotonic").asBoolean()).isTrue();
                    assertThat(metric.at("/sum/aggregationTemporality").asInt()).isEqualTo(2);
                    for(var point:metric.path("sum").path("dataPoints")) {
                        assertThat(point.path("attributes").size()).isEqualTo(1);
                        assertThat(point.at("/attributes/0/key").asText()).isEqualTo("tool_name");
                        assertThat(point.has("asInt")).isTrue();assertThat(point.has("asDouble")).isFalse();
                        var row=json.createObjectNode().put("name",metric.path("name").asText()).put("scope",scope.path("scope").path("name").asText())
                                .put("scopeVersion",scope.path("scope").path("version").asText())
                                .put("unit",metric.path("unit").asText()).put("value",Long.parseLong(point.path("asInt").asText()))
                                .put("tool",point.at("/attributes/0/value/stringValue").asText()).put("producer",attrs.get("producer.id"))
                                .put("system",attrs.get("system_key")).put("service",attrs.get("service.name"))
                                .put("start",Long.parseLong(point.path("startTimeUnixNano").asText())).put("end",Long.parseLong(point.path("timeUnixNano").asText()));
                        row.set("resourceAttributes",resourceAttrs.deepCopy());
                        row.set("pointAttributes",json.createObjectNode().set("tool_name",point.at("/attributes/0/value").deepCopy()));
                        result.add(row);
                    }
                }
            }
        }
        return result;
    }
    private void awaitIdle(Audit... audits) throws Exception {
        long deadline=System.nanoTime()+Duration.ofSeconds(10).toNanos();
        while(Arrays.stream(audits).anyMatch(a->a.inFlight.get()!=0)) {assertThat(System.nanoTime()<deadline).isTrue();Thread.sleep(20);}
        for(var audit:audits)assertThat(audit.errors).isEmpty();
    }
    private void awaitHealth(Process collector,int port) throws Exception {
        long deadline=System.nanoTime()+Duration.ofSeconds(30).toNanos();
        while(System.nanoTime()<deadline) {
            assertThat(collector.isAlive()).as("owned collector start").isTrue();
            try {if(HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/")).timeout(Duration.ofSeconds(1)).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode()==200)return;}
            catch(java.io.IOException starting){ }
            Thread.sleep(50);
        }
        throw new AssertionError("COLLECTOR_HEALTH_TIMEOUT");
    }
    static String verifyModelClasspath(JsonNode classpath) throws Exception {
        assertThat(classpath.isArray() && !classpath.isEmpty()).as("explicit Model classpath").isTrue();
        List<String> paths = new ArrayList<>();
        String separator = System.getProperty("path.separator");
        for (var artifact : classpath) {
            assertThat(artifact.path("path").isTextual()).isTrue();
            Path path = Path.of(artifact.path("path").textValue());
            assertThat(path.isAbsolute()).as("absolute Model JAR: %s", path).isTrue();
            Path jar = path.toRealPath();
            assertThat(jar.getFileName().toString()).endsWith(".jar");
            assertThat(jar.toString()).doesNotContain(separator);
            verifyClosedJar(jar);
            paths.add(jar.toString());
        }
        return String.join(separator, paths);
    }

    private static void verifyClosedJar(Path path) throws Exception {
        try (var jar = new java.util.jar.JarFile(path.toFile(), false)) {
            for (var entry : Collections.list(jar.entries())) {
                if (entry.isDirectory()) continue;
                try (var input = new java.util.zip.CheckedInputStream(jar.getInputStream(entry),
                        new java.util.zip.CRC32())) {
                    long bytes = input.transferTo(java.io.OutputStream.nullOutputStream());
                    assertThat(bytes).as("%s!/%s size", path, entry.getName()).isEqualTo(entry.getSize());
                    assertThat(input.getChecksum().getValue())
                            .as("%s!/%s CRC", path, entry.getName()).isEqualTo(entry.getCrc());
                }
                if (entry.getName().equalsIgnoreCase(java.util.jar.JarFile.MANIFEST_NAME)) {
                    try (var input = jar.getInputStream(entry)) {
                        var attributes = new java.util.jar.Manifest(input).getMainAttributes();
                        assertThat(attributes.getValue(java.util.jar.Attributes.Name.CLASS_PATH))
                                .as("%s manifest Class-Path", path).isNull();
                    }
                }
                if (entry.getName().equalsIgnoreCase("META-INF/INDEX.LIST")) {
                    try (var input = jar.getInputStream(entry)) {
                        // The JDK JarIndex parser treats any line ending in .jar as a target.
                        var targets = new String(input.readAllBytes(), StandardCharsets.UTF_8).lines()
                                .filter(line -> line.endsWith(".jar")).toList();
                        assertThat(targets).as("%s JarIndex targets", path)
                                .containsExactly(path.getFileName().toString());
                    }
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"self-index", "manifest-reference", "external-index", "corrupt-crc"})
    void modelClasspathRequiresSelfContainedIntactJars(String variant) throws Exception {
        Path path = unitWork.resolve("sealed.jar");
        byte[] payload = {7, 12, 41, 88};
        var checksum = new java.util.zip.CRC32();
        checksum.update(payload);
        try (var jar = new java.util.jar.JarOutputStream(Files.newOutputStream(path))) {
            if (variant.equals("manifest-reference")) {
                jar.putNextEntry(new java.util.jar.JarEntry(java.util.jar.JarFile.MANIFEST_NAME));
                jar.write("Manifest-Version: 1.0\r\nClass-Path: hidden.jar\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
            if (variant.endsWith("index")) {
                jar.putNextEntry(new java.util.jar.JarEntry("META-INF/INDEX.LIST"));
                var index = "JarIndex-Version: 1.0\n\nsealed.jar\nexample\n";
                if (variant.equals("external-index")) index += "hidden.jar\nexternal\n";
                jar.write(index.getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
            var entry = new java.util.jar.JarEntry("example/payload");
            entry.setMethod(java.util.zip.ZipEntry.STORED);
            entry.setSize(payload.length);
            entry.setCrc(checksum.getValue());
            jar.putNextEntry(entry);
            jar.write(payload);
            jar.closeEntry();
        }
        if (variant.equals("corrupt-crc")) {
            try (var jar = new java.io.RandomAccessFile(path.toFile(), "rw")) {
                jar.seek(26);
                int nameBytes = jar.readUnsignedByte() | jar.readUnsignedByte() << 8;
                int extraBytes = jar.readUnsignedByte() | jar.readUnsignedByte() << 8;
                long dataOffset = 30L + nameBytes + extraBytes;
                jar.seek(dataOffset);
                assertThat(jar.read()).isEqualTo(payload[0]);
                jar.seek(dataOffset);
                jar.write(0);
            }
        }
        var classpath = json.createArrayNode();
        classpath.addObject().put("path", path.toString());
        if (variant.equals("self-index")) {
            assertThat(verifyModelClasspath(classpath)).isEqualTo(path.toRealPath().toString());
        } else {
            String reason = switch (variant) {
                case "manifest-reference" -> "Class-Path";
                case "external-index" -> "JarIndex targets";
                case "corrupt-crc" -> "CRC";
                default -> throw new AssertionError(variant);
            };
            assertThatThrownBy(() -> verifyModelClasspath(classpath)).hasMessageContaining(reason);
        }
    }

    private Map<String,String> verifyArtifacts() throws Exception {
        var result=new TreeMap<String,String>();
        for(var item:spec.path("classpath")) {
            Path path=Path.of(item.path("path").asText()).toRealPath();String actual=sha(path);
            assertThat(actual).isEqualTo(item.path("sha256").asText());assertThat(result.put(path.toString(),actual)).isNull();
        }
        Path collector=Path.of(spec.path("collector").path("path").asText()).toRealPath();String actual=sha(collector);
        assertThat(actual).isEqualTo(spec.path("collector").path("sha256").asText());result.put(collector.toString(),actual);
        assertThat(result).isNotEmpty();return result;
    }
    private Process startProcess(List<String> command,String label,Map<String,String> environment) throws Exception {
        var builder=new ProcessBuilder(command).directory(run.toFile()).redirectErrorStream(true).redirectOutput(run.resolve(label+".log").toFile());
        builder.environment().keySet().removeIf(k->Set.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","CLASSPATH").contains(k.toUpperCase()) || k.toUpperCase().startsWith("OTEL_"));
        builder.environment().putAll(environment);Process process=builder.start();owned.add(process);return process;
    }
    private Process runProcess(List<String> command,String label,Duration timeout,Map<String,String> environment) throws Exception {
        Process process=startProcess(command,label,environment);boolean finished=false,restoreInterrupt=false;
        try {
            finished=process.waitFor(timeout.toMillis(),TimeUnit.MILLISECONDS);
            assertThat(finished).as("owned child timeout "+label).isTrue();
            assertThat(process.exitValue()).as(label+" "+run.resolve(label+".log")).isZero();return process;
        } catch(InterruptedException interrupted) {restoreInterrupt=true;throw interrupted;}
        finally {
            restoreInterrupt |= Thread.interrupted();
            try {
                if(process.isAlive()){process.destroyForcibly();assertThat(process.waitFor(10,TimeUnit.SECONDS)).isTrue();}
                exits.add(Map.of("label",label,"pid",process.pid(),"actualExit",process.exitValue(),"natural",finished,
                        "commandSha256",bytesSha(json.writeValueAsBytes(command))));
            } finally {if(restoreInterrupt)Thread.currentThread().interrupt();}
        }
    }
    private Process tool(String name,List<String> arguments,String label,Duration timeout) throws Exception {
        Path argfile=run.resolve(label+".args");
        List<String> escaped=new ArrayList<>();for(String arg:arguments) {assertThat(arg).doesNotContain("\n","\r","\"");escaped.add("\""+arg.replace('\\','/')+"\"");}
        Files.writeString(argfile,String.join("\n",escaped),StandardOpenOption.CREATE_NEW);
        return runProcess(List.of(Path.of(System.getProperty("java.home"),"bin",name+".exe").toString(),"@"+slash(argfile)),label,timeout,Map.of());
    }
    private void stopCollector(Process process) throws Exception {
        boolean already= !process.isAlive();
        if(!already)process.destroy();
        if(!process.waitFor(10,TimeUnit.SECONDS)){process.destroyForcibly();assertThat(process.waitFor(10,TimeUnit.SECONDS)).isTrue();}
        exits.add(Map.of("label","collector","pid",process.pid(),"actualExit",process.exitValue(),"controlledOperatorStop",!already));
        assertThat(already).as("collector must stay live until owned stop").isFalse();
    }
    private static int freePort() throws Exception {try(var socket=new java.net.ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){return socket.getLocalPort();}}
    private void assertPortClosed(int port) throws Exception {try(var socket=new java.net.Socket()){boolean live=false;try{socket.connect(new InetSocketAddress("127.0.0.1",port),1000);live=true;}catch(java.io.IOException closed){}assertThat(live).isFalse();}}
    private List<Map<String,Object>> safeRows(List<Map<String,Object>> rows) throws Exception {
        List<Map<String,Object>> result=new ArrayList<>();for(var row:rows){var safe=new LinkedHashMap<String,Object>();for(var e:row.entrySet())safe.put(e.getKey(),e.getValue() instanceof java.sql.Clob ? clob(e.getValue()) : e.getValue() instanceof java.util.Date || e.getValue() instanceof java.time.temporal.TemporalAccessor ? e.getValue().toString() : e.getValue());result.add(safe);}return result;
    }
    private String canonicalFacts(JdbcTemplate jdbc) throws Exception {return json.writeValueAsString(safeRows(jdbc.queryForList("SELECT * FROM metric_fact ORDER BY id")));}
    private void write(String name,Object value) throws Exception {Files.write(run.resolve(name),json.writerWithDefaultPrettyPrinter().writeValueAsBytes(value),StandardOpenOption.CREATE_NEW);}
    private static String clob(Object value) throws Exception {return value instanceof java.sql.Clob c ? c.getSubString(1,Math.toIntExact(c.length())) : String.valueOf(value);}
    private static String bytesSha(byte[] bytes) {try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception error){throw new IllegalStateException(error);}}
    private static String sha(Path file) throws Exception {
        var digest=MessageDigest.getInstance("SHA-256");
        try(var stream=Files.newInputStream(file)){byte[] buffer=new byte[65536];int n;while((n=stream.read(buffer))!=-1)digest.update(buffer,0,n);}
        return HexFormat.of().formatHex(digest.digest());
    }
    private static String slash(Path path){return path.toAbsolutePath().normalize().toString().replace('\\','/');}
    private static Path repositoryRoot(){Path p=Path.of("").toAbsolutePath();while(p!=null && !Files.exists(p.resolve("AGENTS.md")))p=p.getParent();if(p==null)throw new IllegalStateException("REPOSITORY_ROOT_REQUIRED");return p;}
}
