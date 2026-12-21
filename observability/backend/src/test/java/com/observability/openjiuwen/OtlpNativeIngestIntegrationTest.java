package com.observability.openjiuwen;

import org.springframework.core.io.ClassPathResource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.ByteString;
import com.google.rpc.Status;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.MetricRejectionLedger;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceResponse;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import io.opentelemetry.proto.trace.v1.Span;
import io.opentelemetry.proto.logs.v1.ResourceLogs;
import io.opentelemetry.proto.logs.v1.ScopeLogs;
import io.opentelemetry.proto.logs.v1.LogRecord;
import io.opentelemetry.proto.metrics.v1.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.*;

/** Real loopback Tomcat, real authentication/normalization/persistence, disposable H2 and no shared Redis. */
@SpringBootTest(classes=ObservabilityBackendApplication.class, webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 properties={"observability.demo.seed-systems=true","spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never",
 "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
 "observability.metrics.cache.enabled=false", "spring.task.scheduling.enabled=false",
 "management.server.port=0", "server.address=127.0.0.1", "spring.data.redis.port=1",
 "spring.data.redis.connect-timeout=50ms", "spring.data.redis.timeout=50ms",
 "observability.rejection.flush-interval=PT24H",
 "logging.level.com.observability.openjiuwen.OtlpBodyLimitFilter=DEBUG"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class OtlpNativeIngestIntegrationTest {
    static final String RUN = UUID.randomUUID().toString();
    static final String INGEST = UUID.randomUUID().toString();
    static final String SYSTEM = "mobile-bank-jiuwen-java";
    // Deliberately fake PII canaries, never customer input or usable credentials.
    static final String PHONE = "13800138000";
    static final String ID = "110101199001011234";
    static final String CARD = "6222021234567890";
    static final String SECRET = "sk-FAKE000000000000000000000000";
    static final String ORDER = "2026101712345678901";
    static final String TEXT = "phone="+PHONE+" identity="+ID+" card="+CARD+" secret="+SECRET+" normal-label order="+ORDER;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:otlp-native-"+RUN+";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "otlp-native-admin");
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "P-"+RUN+"!9a");
        registry.add("OBS_INGEST_TOKEN", () -> INGEST);
    }
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired MetricRejectionLedger ledger;
    @Autowired OtlpBodyLimitFilter bodyFilter;
    final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .proxy(new ProxySelector() {
                public List<Proxy> select(URI uri) { return List.of(Proxy.NO_PROXY); }
                public void connectFailed(URI uri, SocketAddress address, IOException error) { }
            }).build();

    @BeforeAll void registerCarrier() throws Exception {
        jdbc.execute(new ClassPathResource("fixtures/mobile-bank-jiuwen-java-systems.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        jdbc.update("INSERT INTO obs_system (system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) "
                +"VALUES ('java-jiuwen','Protocol isolated peer','ACTIVE','openjiuwen-v1','[\"native-protocol-peer\"]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        // Owned test admin only. Exercise the real authenticated query chain without a first-login barrier.
        jdbc.update("UPDATE auth_user SET must_change_password=false WHERE username='otlp-native-admin'");
    }
    URI uri(String path) { return URI.create("http://127.0.0.1:"+port+path); }
    HttpResponse<byte[]> post(String path, String type, byte[] body, boolean gzip) throws Exception {
        return post(path, type, body, gzip, Duration.ofSeconds(12));
    }
    HttpResponse<byte[]> post(String path, String type, byte[] body, boolean gzip, Duration timeout) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).timeout(timeout)
                .header("Authorization", "Bearer "+INGEST).header("Content-Type", type);
        if (gzip) request.header("Content-Encoding", "gzip");
        return client.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(gzip ? gzip(body) : body)).build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }
    static byte[] gzip(byte[] raw) throws IOException {
        var output = new ByteArrayOutputStream();
        try (var stream = new GZIPOutputStream(output)) { stream.write(raw); }
        return output.toByteArray();
    }
    static KeyValue attr(String key, String value) { return KeyValue.newBuilder().setKey(key)
            .setValue(AnyValue.newBuilder().setStringValue(value)).build(); }
    static io.opentelemetry.proto.resource.v1.Resource resource() {
        return io.opentelemetry.proto.resource.v1.Resource.newBuilder().addAttributes(attr("service.name", "balance-agent")).build();
    }
    static String id() { return UUID.randomUUID().toString().replace("-", ""); }
    static ByteString hex(String text) { return ByteString.copyFrom(HexFormat.of().parseHex(text)); }
    static long nano() { return System.currentTimeMillis()*1_000_000L; }
    void ok(HttpResponse<byte[]> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("content-type").orElse("")).isEqualTo("application/x-protobuf");
    }

    @Test void realSdkExporterCanSendGzipAndConsumeTheNativeAck() throws Exception {
        String operation = "native-sdk-"+id();
        try (var provider = SdkTracerProvider.builder()
                .setResource(Resource.create(Attributes.of(AttributeKey.stringKey("service.name"), "balance-agent")))
                .addSpanProcessor(SimpleSpanProcessor.create(OtlpHttpSpanExporter.builder()
                        .setEndpoint(uri("/v1/traces").toString()).setCompression("gzip")
                        .addHeader("Authorization", "Bearer "+INGEST).setTimeout(Duration.ofSeconds(5)).build())).build()) {
            var span = provider.get("native-sdk").spanBuilder(operation).startSpan();
            span.setAttribute("session.id", "native-"+id()); span.end();
            assertThat(provider.forceFlush().join(8, TimeUnit.SECONDS).isSuccess()).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spans WHERE operation_name=? AND system_key=?",
                    Long.class, operation, SYSTEM)).isEqualTo(1L);
        }
    }

    @Test void everyBinaryAliasReturnsAnOfficialAckThroughTheRealAuthenticationAndAsyncChain() throws Exception {
        for(String prefix:List.of("/v1","/api/v1")) for(String signal:List.of("traces","logs","metrics")) {
            var response=post(prefix+"/"+signal,"application/x-protobuf",new byte[0],false); ok(response);
            switch(signal) {
                case "traces" -> assertThat(ExportTraceServiceResponse.parseFrom(response.body()).hasPartialSuccess()).isFalse();
                case "logs" -> assertThat(ExportLogsServiceResponse.parseFrom(response.body()).hasPartialSuccess()).isFalse();
                default -> assertThat(ExportMetricsServiceResponse.parseFrom(response.body()).hasPartialSuccess()).isFalse();
            }
        }
    }

    @Test void everyBinaryAliasPersistsNonemptyDataRatherThanOnlyAcknowledgingAnEmptyEnvelope() throws Exception {
        for(String prefix:List.of("/v1","/api/v1")) {
            String trace=id(); long time=nano();
            var traces=traceRequest(trace,1);
            ok(post(prefix+"/traces","application/x-protobuf",traces.toByteArray(),false));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spans WHERE trace_id=? AND system_key=?",
                    Long.class,trace,SYSTEM)).isEqualTo(1L);
            var logs=ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder()
                    .setResource(resource()).addScopeLogs(ScopeLogs.newBuilder().addLogRecords(LogRecord.newBuilder()
                            .setTraceId(hex(trace)).setTimeUnixNano(time).setBody(AnyValue.newBuilder().setStringValue("alias-control"))))).build();
            ok(post(prefix+"/logs","application/x-protobuf",logs.toByteArray(),false));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM logs WHERE trace_id=? AND system_key=?",
                    Long.class,trace,SYSTEM)).isEqualTo(1L);
            var point=HistogramDataPoint.newBuilder().setStartTimeUnixNano(time-1_000_000_000L).setTimeUnixNano(time)
                    .setCount(2).setSum(600).addAllBucketCounts(List.of(0L,1L,1L)).addAllExplicitBounds(List.of(100d,500d))
                    .addAttributes(attr("model","alias-"+trace)).addAttributes(attr("ai.metric.id","RUN-005"));
            var metrics=ExportMetricsServiceRequest.newBuilder().addResourceMetrics(ResourceMetrics.newBuilder()
                    .setResource(resource()).addScopeMetrics(ScopeMetrics.newBuilder().addMetrics(Metric.newBuilder()
                            .setName("gen_ai.client.operation.duration").setUnit("ms").setHistogram(Histogram.newBuilder()
                                    .setAggregationTemporality(AggregationTemporality.AGGREGATION_TEMPORALITY_CUMULATIVE)
                                    .addDataPoints(point))))).build();
            long before=jdbc.queryForObject("SELECT count(*) FROM metric_fact WHERE system_key=?",Long.class,SYSTEM);
            ok(post(prefix+"/metrics","application/x-protobuf",metrics.toByteArray(),false));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM metric_fact WHERE system_key=?",Long.class,SYSTEM)).isEqualTo(before+1);
        }
    }

    @Test void twoSystemsKeepTheirOwnEncodingEquivalentRowsAndNeverLeakTheOtherTrace() throws Exception {
        long time=nano(); var traceIds=new ArrayList<String>();
        for(String service:List.of("balance-agent","native-protocol-peer")) {
            String trace=id(); traceIds.add(trace);
            String system=service.equals("balance-agent")?SYSTEM:"java-jiuwen";
            var span=Span.newBuilder().setTraceId(hex(trace)).setSpanId(hex("1122334455667788"))
                    .setName("chain."+service).setKind(Span.SpanKind.SPAN_KIND_SERVER)
                    .setStartTimeUnixNano(time).setEndTimeUnixNano(time+2_000_000L)
                    .addAttributes(attr("control",service)).addAttributes(attr("ai.io.prompt",TEXT)).build();
            byte[] wire=ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder()
                    .setResource(io.opentelemetry.proto.resource.v1.Resource.newBuilder().addAttributes(attr("service.name",service)))
                    .addScopeSpans(ScopeSpans.newBuilder().addSpans(span))).build().toByteArray();
            String json="""
                    {"resourceSpans":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"%s"}}]},
                    "scopeSpans":[{"spans":[{"traceId":"%s","spanId":"1122334455667788","name":"chain.%s","kind":2,
                    "startTimeUnixNano":"%s","endTimeUnixNano":"%s","attributes":[
                    {"key":"control","value":{"stringValue":"%s"}},{"key":"ai.io.prompt","value":{"stringValue":%s}}]}]}]}]}
                    """.formatted(service,trace,service,time,time+2_000_000L,service,mapper.writeValueAsString(TEXT));
            assertThat(post("/v1/traces","application/json",json.getBytes(StandardCharsets.UTF_8),false).statusCode()).isEqualTo(200);
            String before=persistedSpan(trace,system);
            // Remove only this test's row from its random in-memory database. Otherwise
            // the second encoding could be skipped by dedup and "equivalence" would be vacuous.
            assertThat(jdbc.update("DELETE FROM spans WHERE trace_id=? AND system_key=?",trace,system)).isEqualTo(1);
            ok(post("/api/v1/traces","application/x-protobuf",wire,false));
            assertThat(persistedSpan(trace,system)).isEqualTo(before);
            assertThat(post("/v1/traces","application/json",json.getBytes(StandardCharsets.UTF_8),false).statusCode()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spans WHERE trace_id=? AND system_key=?",Long.class,trace,system)).isEqualTo(1L);
            assertThat(before).contains(service); assertMasked(before);
            String scoped=authenticatedQuery("/api/v1/traces/"+trace+"?systemKey="+system);
            assertThat(scoped).contains("chain."+service).doesNotContain("chain."+(service.equals("balance-agent")?"native-protocol-peer":"balance-agent"));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM spans WHERE trace_id IN (?,?)",Long.class,traceIds.get(0),traceIds.get(1))).isEqualTo(2L);
    }

    String persistedSpan(String trace,String system) {
        return jdbc.queryForObject("SELECT * FROM spans WHERE trace_id=? AND system_key=?",(row,index)-> {
            var values=new TreeMap<String,String>(); var metadata=row.getMetaData();
            for(int column=1;column<=metadata.getColumnCount();column++) {
                String name=metadata.getColumnLabel(column);
                String value=row.getString(column);
                // OTLP proto3 bytes default: omitted and empty parent mean the same root.
                if(name.equals("parent_span_id") && value==null) value="";
                if(!Set.of("id","created_at","updated_at","ingested_at").contains(name)) values.put(name,value);
            }
            return values.toString();
        },trace,system);
    }

    @Test void unauthenticatedOversizeRequestIsRejectedBeforeBodyAcquisition() throws Exception {
        long before=rejectionCount("OTLP_BODY_LIMIT");
        for(String path:List.of("/v1/traces","/api/v1/traces")) try(Socket socket=new Socket(InetAddress.getLoopbackAddress(),port)) {
            socket.setSoTimeout(3000);
            String headers="POST "+path+" HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/x-protobuf\r\n"
                    +"Content-Length: 9000000\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII)); socket.getOutputStream().flush();
            assertThat(new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.ISO_8859_1)).readLine())
                    .contains("401");
        }
        assertThat(rejectionCount("OTLP_BODY_LIMIT")).isEqualTo(before);
    }

    @Test void traceJsonAndProtobufShareIdentityAndDeduplicationWithLosslessKnownValues() throws Exception {
        String trace = id(), sid = "native-"+id(); long start = nano();
        var span = Span.newBuilder().setTraceId(hex(trace)).setSpanId(hex("1122334455667788"))
                .setName("chain.native-equivalence").setKind(Span.SpanKind.SPAN_KIND_SERVER)
                .setStartTimeUnixNano(start).setEndTimeUnixNano(start+2_000_000)
                .addAttributes(attr("session.id", sid)).addAttributes(attr("ai.io.prompt", TEXT)).build();
        byte[] wire = ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder()
                .setResource(resource()).addScopeSpans(ScopeSpans.newBuilder().addSpans(span))).build().toByteArray();
        var first = post("/v1/traces", "application/x-protobuf", wire, true); ok(first);
        assertThat(ExportTraceServiceResponse.parseFrom(first.body()).hasPartialSuccess()).isFalse();
        String json = """
                {"resourceSpans":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"balance-agent"}}]},
                "scopeSpans":[{"spans":[{"traceId":"%s","spanId":"1122334455667788","name":"chain.native-equivalence",
                "kind":2,"startTimeUnixNano":"%s","endTimeUnixNano":"%s","attributes":[
                {"key":"session.id","value":{"stringValue":"%s"}},{"key":"ai.io.prompt","value":{"stringValue":%s}}]}]}]}]}
                """.formatted(trace, start, start+2_000_000, sid, mapper.writeValueAsString(TEXT));
        assertThat(post("/api/v1/traces", "application/json", json.getBytes(StandardCharsets.UTF_8), false).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM spans WHERE trace_id=? AND system_key=?", Long.class, trace, SYSTEM)).isEqualTo(1L);
        String prompt = jdbc.queryForObject("SELECT io_prompt_masked FROM spans WHERE trace_id=?", String.class, trace);
        assertMasked(prompt);
        assertMasked(authenticatedQuery("/api/v1/traces/"+trace+"?systemKey="+SYSTEM));
    }

    @Test void logsBothEncodingsReachRealSqlWithTheSameMaskedMessageAndScope() throws Exception {
        String trace = id(); long time = nano();
        var record = LogRecord.newBuilder().setTraceId(hex(trace)).setSpanId(hex("1122334455667788"))
                .setTimeUnixNano(time).setObservedTimeUnixNano(time).setSeverityText("INFO")
                .setBody(AnyValue.newBuilder().setStringValue(TEXT)).build();
        byte[] wire = ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder()
                .setResource(resource()).addScopeLogs(ScopeLogs.newBuilder().addLogRecords(record))).build().toByteArray();
        for (String prefix : List.of("/v1", "/api/v1")) {
            var response = post(prefix+"/logs", "application/x-protobuf", wire, true); ok(response);
            assertThat(ExportLogsServiceResponse.parseFrom(response.body()).hasPartialSuccess()).isFalse();
        }
        String json = """
                {"resourceLogs":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"balance-agent"}}]},
                "scopeLogs":[{"logRecords":[{"traceId":"%s","spanId":"1122334455667788","timeUnixNano":"%s",
                "observedTimeUnixNano":"%s","severityText":"INFO","body":{"stringValue":%s}}]}]}]}
                """.formatted(trace, time, time, mapper.writeValueAsString(TEXT));
        assertThat(post("/v1/logs", "application/json", json.getBytes(StandardCharsets.UTF_8), false).statusCode()).isEqualTo(200);
        var messages = jdbc.queryForList("SELECT message FROM logs WHERE trace_id=? AND system_key=?", String.class, trace, SYSTEM);
        assertThat(messages).hasSize(3).containsOnly(messages.get(0)); assertMasked(messages.get(0));
        var values=jdbc.query("SELECT * FROM logs WHERE trace_id=? AND system_key=?",(row,index)-> {
            var value=new TreeMap<String,String>(); var metadata=row.getMetaData();
            for(int column=1;column<=metadata.getColumnCount();column++) {
                String name=metadata.getColumnLabel(column);
                if(!Set.of("id","created_at","updated_at","ingested_at").contains(name)) value.put(name,row.getString(column));
            }
            return value;
        },trace,SYSTEM);
        assertThat(values).hasSize(3).containsOnly(values.get(0));
        assertMasked(authenticatedQuery("/api/v1/logs?systemKey="+SYSTEM+"&traceId="+trace));
    }

    @Test void metricsTwoEncodingsHaveOneFingerprintAndNoDoubleCounting() throws Exception {
        long end = nano(), start = end-5_000_000_000L;
        var point = HistogramDataPoint.newBuilder().setStartTimeUnixNano(start).setTimeUnixNano(end)
                .setCount(2).setSum(600).addAllBucketCounts(List.of(0L, 1L, 1L)).addAllExplicitBounds(List.of(100d, 500d))
                .addAttributes(attr("model", "native-model")).addAttributes(attr("ai.metric.id", "RUN-005"));
        var metric = Metric.newBuilder().setName("gen_ai.client.operation.duration").setUnit("ms")
                .setHistogram(Histogram.newBuilder().setAggregationTemporality(AggregationTemporality.AGGREGATION_TEMPORALITY_CUMULATIVE)
                        .addDataPoints(point));
        byte[] wire = ExportMetricsServiceRequest.newBuilder().addResourceMetrics(ResourceMetrics.newBuilder()
                .setResource(resource()).addScopeMetrics(ScopeMetrics.newBuilder().addMetrics(metric))).build().toByteArray();
        Long before = jdbc.queryForObject("SELECT count(*) FROM metric_fact WHERE system_key=? AND metric_id='RUN-005'", Long.class, SYSTEM);
        var response = post("/api/v1/metrics", "application/x-protobuf", wire, true); ok(response);
        assertThat(ExportMetricsServiceResponse.parseFrom(response.body()).hasPartialSuccess()).isFalse();
        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"balance-agent"}}]},
                "scopeMetrics":[{"metrics":[{"name":"gen_ai.client.operation.duration","unit":"ms",
                "histogram":{"aggregationTemporality":2,"dataPoints":[{"startTimeUnixNano":"%s","timeUnixNano":"%s",
                "count":"2","sum":600,"bucketCounts":[0,1,1],"explicitBounds":[100,500],"attributes":[
                {"key":"model","value":{"stringValue":"native-model"}},{"key":"ai.metric.id","value":{"stringValue":"RUN-005"}}]}]}}]}]}]}
                """.formatted(start, end);
        assertThat(post("/v1/metrics", "application/json", json.getBytes(StandardCharsets.UTF_8), false).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM metric_fact WHERE system_key=? AND metric_id='RUN-005'", Long.class, SYSTEM))
                .isEqualTo(before+1);
        var fact = jdbc.queryForMap("SELECT fingerprint,metric_value,sample_count,sample_sum FROM metric_fact WHERE system_key=? AND metric_id='RUN-005' AND tags_json LIKE '%native-model%'", SYSTEM);
        assertThat(fact.get("fingerprint").toString()).hasSize(64);
        assertThat(((Number)fact.get("metric_value")).doubleValue()).isEqualTo(300d);
        assertThat(((Number)fact.get("sample_count")).doubleValue()).isEqualTo(2d);
    }

    @Test void malformedBodiesAreRejectedWithNativeStatusLedgerAndZeroSqlDelta() throws Exception {
        long before = jdbc.queryForObject("SELECT count(*) FROM spans", Long.class);
        for (byte[] wire : List.of(new ClassPathResource("fixtures/otlp-dual/bad-truncated.bin").getContentAsByteArray(),
                HexFormat.of().parseHex(new ClassPathResource("fixtures/otlp-dual/bad-invalid-wire.hex").getContentAsString(java.nio.charset.StandardCharsets.UTF_8).trim()),
                HexFormat.of().parseHex(new ClassPathResource("fixtures/otlp-dual/bad-invalid-length.hex").getContentAsString(java.nio.charset.StandardCharsets.UTF_8).trim()))) {
            long ledgerBefore = rejectionCount("INVALID_OTLP_PROTOBUF");
            var response = post("/v1/traces", "application/x-protobuf", wire, false);
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(Status.parseFrom(response.body()).getMessage()).isEqualTo("INVALID_OTLP_PROTOBUF");
            assertThat(rejectionCount("INVALID_OTLP_PROTOBUF")).isEqualTo(ledgerBefore+1);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM spans", Long.class)).isEqualTo(before);
    }

    @Test void reliableEventProjectionIsMaskedBeforeFactAndReplayMaterialization() throws Exception {
        String sid = "native-event-"+id(), eventId = id();
        var envelope = mapper.createObjectNode().put("schema_version", "1.0").put("event_id", eventId)
                .put("event_type", "TURN_COMPLETED").put("occurred_at", Instant.now().toString())
                .put("producer", "mobile-bank-jiuwen-java-e2e").put("session_id", sid)
                .put("turn_id", "turn-1").put("sequence", 1).put("trace_id", id()).put("status", "COMPLETED");
        envelope.putObject("safe_projection").put("input_summary", TEXT).put("output_summary", "normal-label "+ORDER)
                .put("tokens", 42).put("rerouted", false);
        var response = post("/api/v1/sessions/events", "application/json", mapper.writeValueAsBytes(envelope), false);
        assertThat(response.statusCode()).isEqualTo(202);
        String projection = jdbc.queryForObject("SELECT safe_projection_json FROM session_fact_events WHERE event_id=? AND system_key=?",
                String.class, eventId, SYSTEM);
        assertMasked(projection);
        assertThat(mapper.readTree(projection).path("tokens").intValue()).isEqualTo(42);
        assertThat(mapper.readTree(projection).path("rerouted").isBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM session_event_inbox WHERE event_id=? AND status='PROCESSED'",
                Long.class, eventId)).isEqualTo(1L);
        assertThat(post("/api/v1/sessions/events", "application/json", mapper.writeValueAsBytes(envelope), false).statusCode())
                .isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM session_fact_events WHERE event_id=?", Long.class, eventId)).isEqualTo(1L);
        assertMasked(authenticatedQuery("/api/v1/sessions/"+sid+"?systemKey="+SYSTEM+"&producer=mobile-bank-jiuwen-java-e2e"));
    }

    @Test void realIdleReadReleasesAndRecordsTimeoutRatherThanContainerOnly400() throws Exception {
        long before = rejectionCount("OTLP_BODY_TIMEOUT");
        long started = System.nanoTime();
        String status = slowRequest(false);
        assertThat(status).contains("408");
        assertThat(Duration.ofNanos(System.nanoTime()-started)).isLessThan(Duration.ofSeconds(15));
        assertThat(rejectionCount("OTLP_BODY_TIMEOUT")).as("durable timeout ledger; rows=%s",
                jdbc.queryForList("SELECT source_metric_name,reason,count_value FROM obs_metric_rejection"))
                .isEqualTo(before+1);
        ok(post("/v1/traces", "application/x-protobuf", new byte[0], false));
    }

    @Test void continuousDripHitsTotalThirtySecondBudgetWhileHealthyIngestStillWorks() throws Exception {
        var executor = Executors.newFixedThreadPool(3);
        try {
            long before = rejectionCount("OTLP_BODY_TIMEOUT");
            var one = executor.submit(() -> slowRequest(true));
            var two = executor.submit(() -> slowRequest(true));
            var three = executor.submit(() -> slowRequest(true));
            ok(post("/v1/traces", "application/x-protobuf", new byte[0], false));
            for (var future : List.of(one,two,three)) assertThat(future.get(38, TimeUnit.SECONDS)).contains("408");
            assertThat(rejectionCount("OTLP_BODY_TIMEOUT")).isEqualTo(before+3);
            ok(post("/api/v1/traces", "application/x-protobuf", new byte[0], false));
            long releaseDeadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while (bodyFilter.activeReads() > 0 && System.nanoTime()<releaseDeadline) Thread.sleep(10);
            assertThat(bodyFilter.activeReads()).as("no abandoned socket readers after clients close; stacks=%s",
                    bodyReaderStacks()).isZero();
            assertThat(bodyFilter.queuedReads()).isZero();
            assertThat(bodyReaderStacks()).as("no off-container blocking body-reader threads").isEmpty();
        } finally { executor.shutdownNow(); }
    }

    static ExportTraceServiceRequest traceRequest(String trace, int count) {
        long start = nano(); var scope = ScopeSpans.newBuilder();
        for (int i=0; i<count; i++) scope.addSpans(Span.newBuilder().setTraceId(hex(trace))
                .setSpanId(hex("%016x".formatted(i+1))).setName("chain.native-limit")
                .setStartTimeUnixNano(start).setEndTimeUnixNano(start+1_000_000));
        return ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder()
                .setResource(resource()).addScopeSpans(scope)).build();
    }

    @Test void legalUnknownWireFieldKeepsKnownValuesAndDoesNotBecomeAnEmptySuccess() throws Exception {
        String trace = id(); var request = traceRequest(trace, 1);
        var field = com.google.protobuf.UnknownFieldSet.Field.newBuilder().addVarint(123).build();
        byte[] unknown = request.toBuilder().setUnknownFields(com.google.protobuf.UnknownFieldSet.newBuilder()
                .addField(99,field).build()).build().toByteArray();
        var response = post("/v1/traces", "application/x-protobuf", unknown, false); ok(response);
        assertThat(ExportTraceServiceResponse.parseFrom(response.body()).hasPartialSuccess()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM spans WHERE trace_id=? AND system_key=? AND operation_name='chain.native-limit'",
                Long.class,trace,SYSTEM)).isEqualTo(1L);
        ok(post("/api/v1/traces", "application/x-protobuf", request.toByteArray(), false));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM spans WHERE trace_id=?", Long.class,trace)).isEqualTo(1L);
    }

    @Test void requestByteBoundaryIsExactForJsonAndProtobufAndOversizeWritesNothing() throws Exception {
        int limit=OtlpProtobufDecoder.MAX_BODY_BYTES;
        for (String type : List.of("application/json", "application/x-protobuf")) {
            for (int target : new int[]{limit-1,limit,limit+1}) {
                String trace=id(); var request=traceRequest(trace,1); byte[] bytes;
                if (type.endsWith("x-protobuf")) {
                    // A length-delimited unknown field provides exact legal padding, not invalid trailing zeroes.
                    int padding=target-request.getSerializedSize()-6;
                    var field=com.google.protobuf.UnknownFieldSet.Field.newBuilder()
                            .addLengthDelimited(ByteString.copyFrom(new byte[padding])).build();
                    bytes=request.toBuilder().setUnknownFields(com.google.protobuf.UnknownFieldSet.newBuilder()
                            .addField(99,field).build()).build().toByteArray();
                } else {
                    String json="{\"resourceSpans\":[{\"resource\":{\"attributes\":[{\"key\":\"service.name\",\"value\":{\"stringValue\":\"balance-agent\"}}]},"
                            +"\"scopeSpans\":[{\"spans\":[{\"traceId\":\""+trace+"\",\"spanId\":\"1122334455667788\",\"name\":\"chain.native-byte-limit\"}]}]}],\"padding\":\"\"}";
                    bytes=(json.substring(0,json.length()-2)+"x".repeat(target-json.length())+"\"}").getBytes(StandardCharsets.UTF_8);
                }
                assertThat(bytes.length).isEqualTo(target);
                long before=rejectionCount("OTLP_BODY_LIMIT");
                var response=post("/v1/traces",type,bytes,false,Duration.ofSeconds(30));
                assertThat(response.statusCode()).as(type+" bytes="+target).isEqualTo(target>limit?413:200);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM spans WHERE trace_id=?",Long.class,trace))
                        .isEqualTo(target>limit?0L:1L);
                assertThat(rejectionCount("OTLP_BODY_LIMIT")).isEqualTo(before+(target>limit?1:0));
            }
        }
    }

    @Test void bothEncodingsAcceptTwoThousandAndRejectTwoThousandAndOneBeforeWriting() throws Exception {
        for (String type:List.of("application/json","application/x-protobuf")) {
            for(int count:new int[]{2000,2001}) {
                String trace=id(); var request=traceRequest(trace,count); byte[] bytes;
                if(type.endsWith("x-protobuf")) bytes=request.toByteArray();
                else {
                    var tree=mapper.createObjectNode(); var block=tree.putArray("resourceSpans").addObject();
                    block.putObject("resource").putArray("attributes").addObject().put("key","service.name")
                            .putObject("value").put("stringValue","balance-agent");
                    var spans=block.putArray("scopeSpans").addObject().putArray("spans");
                    for(int i=0;i<count;i++) spans.addObject().put("traceId",trace).put("spanId","%016x".formatted(i+1))
                            .put("name","chain.native-count-limit");
                    bytes=mapper.writeValueAsBytes(tree);
                }
                assertThat(bytes.length).isLessThan(OtlpProtobufDecoder.MAX_BODY_BYTES);
                long before=rejectionCount("OTLP_SPAN_LIMIT");
                var response=post("/api/v1/traces",type,bytes,false,Duration.ofSeconds(120));
                assertThat(response.statusCode()).isEqualTo(count>2000?413:200);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM spans WHERE trace_id=?",Long.class,trace))
                        .isEqualTo(count>2000?0L:2000L);
                assertThat(rejectionCount("OTLP_SPAN_LIMIT")).isEqualTo(before+(count>2000?1:0));
            }
        }
    }

    @Test void structuredAttributesAndEventAttributesSurviveBothEncodingsWithoutPii() throws Exception {
        String previous=null;
        for(String type:List.of("application/json","application/x-protobuf")) {
            String trace=id(); byte[] bytes;
            if(type.endsWith("x-protobuf")) {
                var array=AnyValue.newBuilder().setArrayValue(io.opentelemetry.proto.common.v1.ArrayValue.newBuilder()
                        .addValues(AnyValue.newBuilder().setStringValue(TEXT)).addValues(AnyValue.newBuilder().setBoolValue(false)));
                var nested=AnyValue.newBuilder().setKvlistValue(io.opentelemetry.proto.common.v1.KeyValueList.newBuilder()
                        .addValues(attr("nested",TEXT)));
                var span=traceRequest(trace,1).getResourceSpans(0).getScopeSpans(0).getSpans(0).toBuilder()
                        .addAttributes(KeyValue.newBuilder().setKey("array").setValue(array))
                        .addAttributes(KeyValue.newBuilder().setKey("object").setValue(nested))
                        .addEvents(Span.Event.newBuilder().setName("native-event").addAttributes(attr("detail",TEXT)));
                bytes=ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder().setResource(resource())
                        .addScopeSpans(ScopeSpans.newBuilder().addSpans(span))).build().toByteArray();
            }else {
                String text=mapper.writeValueAsString(TEXT);
                bytes=("{\"resourceSpans\":[{\"resource\":{\"attributes\":[{\"key\":\"service.name\",\"value\":{\"stringValue\":\"balance-agent\"}}]},"
                        +"\"scopeSpans\":[{\"spans\":[{\"traceId\":\""+trace+"\",\"spanId\":\"0000000000000001\",\"name\":\"chain.native-limit\","
                        +"\"attributes\":[{\"key\":\"array\",\"value\":{\"arrayValue\":{\"values\":[{\"stringValue\":"+text+"},{\"boolValue\":false}]}}},"
                        +"{\"key\":\"object\",\"value\":{\"kvlistValue\":{\"values\":[{\"key\":\"nested\",\"value\":{\"stringValue\":"+text+"}}]}}}],"
                        +"\"events\":[{\"name\":\"native-event\",\"attributes\":[{\"key\":\"detail\",\"value\":{\"stringValue\":"+text+"}}]}]}]}]}]}")
                        .getBytes(StandardCharsets.UTF_8);
            }
            assertThat(post("/v1/traces",type,bytes,false).statusCode()).isEqualTo(200);
            String attributes=jdbc.queryForObject("SELECT attributes FROM spans WHERE trace_id=?",String.class,trace);
            assertMasked(attributes); var stored=mapper.readTree(attributes);
            assertThat(stored.path("array").isArray()).isTrue();
            assertThat(stored.path("array").path(1).isBoolean()).isTrue();
            assertMasked(stored.path("object").path("nested").asText());
            assertMasked(stored.path("otel.events").path(0).path("attributes").path("detail").asText());
            // Proto3 omitted event timestamps are equivalent to an explicit zero, not current time.
            for(var event:stored.path("otel.events")) if(!event.has("timeUnixNano"))
                ((com.fasterxml.jackson.databind.node.ObjectNode)event).put("timeUnixNano","0");
            if(previous!=null) assertThat(stored).isEqualTo(mapper.readTree(previous));
            previous=stored.toString();
        }
    }

    static String bodyReaderStacks() {
        return Thread.getAllStackTraces().entrySet().stream()
                .filter(entry -> entry.getKey().getName().equals("otlp-body-reader"))
                .map(entry -> entry.getKey().getState()+" "+Arrays.toString(entry.getValue()))
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    String slowRequest(boolean drip) throws Exception {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(36000);
            String headers = "POST /v1/traces HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/x-protobuf\r\n"
                    +"Authorization: Bearer "+INGEST+"\r\nContent-Length: 1000\r\nConnection: close\r\n\r\n";
            var output = socket.getOutputStream(); output.write(headers.getBytes(StandardCharsets.US_ASCII));
            output.write(0x0a); output.flush();
            var writer = Executors.newSingleThreadScheduledExecutor();
            try {
                if (drip) writer.scheduleAtFixedRate(() -> {
                    try { output.write(1); output.flush(); } catch (IOException ignored) { }
                }, 1, 1, TimeUnit.SECONDS);
                return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1)).readLine();
            } finally { writer.shutdownNow(); }
        }
    }

    void assertMasked(String stored) {
        assertThat(stored).doesNotContain(PHONE, ID, CARD, SECRET).contains("normal-label", ORDER);
    }

    String sessionCookie;
    String authenticatedQuery(String path) throws Exception {
        if(sessionCookie==null) {
            var csrf=client.send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertThat(csrf.statusCode()).isEqualTo(200);
            String token=mapper.readTree(csrf.body()).path("data").path("token").asText();
            String csrfCookie=cookie(csrf,"XSRF-TOKEN");
            var login=client.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                    .header("Cookie",csrfCookie).header("X-XSRF-TOKEN",token)
                    .header("Content-Type","application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("username=otlp-native-admin&password="+
                            URLEncoder.encode("P-"+RUN+"!9a",StandardCharsets.UTF_8))).build(),HttpResponse.BodyHandlers.ofString());
            assertThat(login.statusCode()).isEqualTo(200); sessionCookie=cookie(login,"OBSSESSION");
        }
        var response=client.send(HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(12))
                .header("Cookie",sessionCookie).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("authenticated query "+path).isEqualTo(200);
        return response.body();
    }
    static String cookie(HttpResponse<?> response,String name) {
        return response.headers().allValues("set-cookie").stream().map(value->value.split(";",2)[0])
                .filter(value->value.startsWith(name+"=")).findFirst().orElseThrow();
    }

    long rejectionCount(String reason) {
        ledger.flush();
        return jdbc.queryForObject("SELECT coalesce(sum(count_value),0) FROM obs_metric_rejection "
                +"WHERE system_key='UNKNOWN' AND source_metric_name='otlp.traces' AND reason=?", Long.class, reason);
    }
}
