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
    @ValueSource(strings={"available","waiting-source","native-off","unknown-producer","auth-rejected"})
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
                var catalog=app.getBean(BackendMetricCatalog.class);
                assertThat(catalog.describe("AGT-020").status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);
                if(!mode.equals("waiting-source")) candidate(catalog);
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
                    child.setProperty("expectExport",String.valueOf(mode.equals("available")));
                    child.setProperty("nonce",nonce);child.setProperty("producer",mode.equals("unknown-producer") ? "unknown-"+producer : producer);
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
                        if(mode.equals("available"))assertThat(receipt.path("exportingBeforeClose").asBoolean()).isTrue();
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
                        if(mode.equals("available")) {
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
                            assertThat(record.status()).isEqualTo(mode.equals("auth-rejected") ? 401 : 200);
                            if(mode.equals("auth-rejected")) assertThat(com.google.rpc.Status.parseFrom(record.response()).getMessage()).isEqualTo("AUTH_REQUIRED");
                            else {
                                var actual=io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse.parseFrom(record.response());
                                if(mode.equals("unknown-producer") || mode.equals("waiting-source"))assertThat(actual.getPartialSuccess().getRejectedDataPoints()).isPositive();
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
                            "artifactsStable",cleanupFailures.isEmpty(),"cleanupFailures",cleanupFailures,"catalogSourceStatus","WAITING_SOURCE"))
                );
            } catch(Throwable cleanupFailure) {
                if(primaryFailure!=null)primaryFailure.addSuppressed(cleanupFailure);else throw cleanupFailure;
            } finally {if(interrupted)Thread.currentThread().interrupt();}
        }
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
        String request=json.writeValueAsString(Map.of("metricIds",List.of("AGT-020"),"from",query.from(),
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
        String outside=json.writeValueAsString(Map.of("metricIds",List.of("AGT-020"),"from",query.from(),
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
        JsonNode actual=document.path("data").path("AGT-020"),contract=json.valueToTree(expected);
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
    private void candidate(BackendMetricCatalog catalog) {
        var documents=catalog.listCatalog().stream().map(entry->{
            var doc=MetricCatalogDocument.fromEntry(entry,json);if(!entry.metricId().equals("AGT-020"))return doc;
            var payload=new LinkedHashMap<>(doc.payload());payload.put("status","AVAILABLE");payload.put("targetStatus","ACTIVE");
            return new MetricCatalogDocument(doc.metricId(),doc.dimension(),doc.subDimension(),doc.dataSource(),doc.implementationMethod(),
                    doc.collection(),doc.businessPriority(),doc.implementationPriority(),"AVAILABLE",doc.displayName(),payload);
        }).toList();
        catalog.replaceSnapshot(catalog.prepareSnapshot("2026-10-31.2",catalog.sourceSha256(),"owned-pipeline-candidate",documents));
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
