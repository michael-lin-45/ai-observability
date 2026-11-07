package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpTracePayload;
import com.observability.ingest.*;
import com.observability.metrics.*;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.model.SpanEntity;
import com.observability.openjiuwen.OtlpProtobufDecoder;
import com.observability.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Synthetic OTLP through the real parser and schema into H2/JDBC; not a native SDK run. */
class OtlpSpanSourceEnvelopeTest {
    static final String TRACE="1234567890abcdef1234567890abcdef", SPAN="1234567890abcdef";
    static final String START="1794040000123456789", END="1794040000123456799";
    final ObjectMapper json=new ObjectMapper();
    Connection db;
    OtlpParserService parser;

    @BeforeEach void open() throws Exception {
        db=DriverManager.getConnection("jdbc:h2:mem:source-"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        ScriptUtils.executeSqlScript(db,new ClassPathResource("schema.sql"));
        SpanRepository repository=mock(SpanRepository.class);
        when(repository.existsByTraceIdAndSpanId(anyString(),anyString())).thenAnswer(call->{
            try(var statement=db.prepareStatement("SELECT COUNT(*) FROM spans WHERE trace_id=? AND span_id=?")){
                statement.setString(1,call.getArgument(0));statement.setString(2,call.getArgument(1));
                try(var rows=statement.executeQuery()){rows.next();return rows.getInt(1)>0;}
            }
        });
        when(repository.save(any(SpanEntity.class))).thenAnswer(call->{
            SpanEntity value=call.getArgument(0);
            try(var statement=db.prepareStatement("INSERT INTO spans(trace_id,span_id,parent_span_id,service_name,system_key,start_time,end_time,status_code,attributes) VALUES(?,?,?,?,?,?,?,?,?)")){
                statement.setString(1,value.getTraceId());statement.setString(2,value.getSpanId());
                statement.setString(3,value.getParentSpanId());statement.setString(4,value.getServiceName());
                statement.setString(5,value.getSystemKey());statement.setTimestamp(6,Timestamp.from(value.getStartTime()));
                statement.setTimestamp(7,Timestamp.from(value.getEndTime()));statement.setString(8,value.getStatusCode());
                statement.setString(9,value.getAttributes());statement.executeUpdate();
            }return value;
        });
        var directory=mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(new RegisteredSystem("source-system","legacy-default-v1",Set.of("source-agent"),"test","ACTIVE")));
        when(directory.systemKeyForProducer(anyString())).thenReturn(Optional.empty());
        var catalog=new BackendMetricCatalog();
        parser=new OtlpParserService(mock(RedisMetricsService.class),mock(MetricsAggRepository.class),repository,
                mock(LogRepository.class),json,mock(MetricIngestPort.class),catalog,mock(MetricCompatibilityGuard.class),false,
                new SystemResolver(directory),directory,new SemanticMappingRepository(catalog),MetricRejectionLedger.memoryOnly(),
                new IngestMaskingPolicy(),false);
        ReflectionTestUtils.setField(parser,"spanSourceV1Enabled",true);
    }
    @AfterEach void close() throws Exception {if(db!=null)db.close();}

    ObjectNode wire() throws Exception {
        return (ObjectNode)json.readTree("""
            {"resourceSpans":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"source-agent"}}]},
            "scopeSpans":[{"scope":{"name":"sdk.scope","version":"1.2"},"spans":[{
            "traceId":"%s","spanId":"%s","name":"source-test","startTimeUnixNano":"%s","endTimeUnixNano":"%s",
            "status":{"code":1},"attributes":[{"key":"execution.id","value":{"stringValue":"request-1"}},
            {"key":"execution.attempt","value":{"intValue":"1"}},{"key":"execution.phase","value":{"stringValue":"server"}},
            {"key":"obs.otlp.source.v1","value":{"stringValue":"forged"}}]}]}]}]}
            """.formatted(TRACE,SPAN,START,END));
    }
    ObjectNode span(ObjectNode wire){return (ObjectNode)wire.path("resourceSpans").get(0).path("scopeSpans").get(0).path("spans").get(0);}
    ObjectNode scope(ObjectNode wire){return (ObjectNode)wire.path("resourceSpans").get(0).path("scopeSpans").get(0);}
    void ingest(ObjectNode wire){assertThat(parser.parseTraces(json.convertValue(wire,OtlpTracePayload.class))).isEqualTo(1);}
    String stored() throws Exception {
        try(var statement=db.createStatement();var rows=statement.executeQuery("SELECT attributes FROM spans")){
            assertThat(rows.next()).isTrue();return rows.getString(1);
        }
    }

    @Test void jsonSourcePersistsNineDigitsInRealSchemaWithoutChangingDisplayTimestamp() throws Exception {
        ingest(wire());var attrs=json.readTree(stored());var original=attrs.path(OtlpSpanSourceEnvelope.KEY);
        assertThat(original.path("start_time_unix_nano").asText()).isEqualTo(START);
        assertThat(original.path("end_time_unix_nano").asText()).isEqualTo(END);
        assertThat(original.path("instrumentation_scope").asText()).isEqualTo("sdk.scope");
        assertThat(original.path("scope_version").asText()).isEqualTo("1.2");
        assertThat(original.path("status_code").asText()).isEqualTo("OK");
        assertThat(attrs.path("execution.id").asText()).isEqualTo("request-1");
        try(var statement=db.createStatement();var rows=statement.executeQuery("SELECT start_time FROM spans")){
            rows.next();assertThat(rows.getTimestamp(1).toInstant().getNano()).isEqualTo(123000000);
        }
        String output=System.getProperty("span.source.csv.output");
        if(output!=null){
            String csv="TRACE_ID,SPAN_ID,PARENT_SPAN_ID,SERVICE_NAME,STATUS_CODE,ATTRIBUTES\n"+TRACE+","+SPAN+",,source-agent,OK,\""+stored().replace("\"","\"\"")+"\"\n";
            Files.writeString(Path.of(output),csv,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        }
    }
    @Test void protobufSourceTraversesTheProductionDecoderAndParser() throws Exception {
        var sdkSpan=io.opentelemetry.proto.trace.v1.Span.newBuilder()
                .setTraceId(com.google.protobuf.ByteString.copyFrom(HexFormat.of().parseHex(TRACE)))
                .setSpanId(com.google.protobuf.ByteString.copyFrom(HexFormat.of().parseHex(SPAN)))
                .setName("protobuf-source").setStartTimeUnixNano(Long.parseLong(START)).setEndTimeUnixNano(Long.parseLong(END)).build();
        var scoped=io.opentelemetry.proto.trace.v1.ScopeSpans.newBuilder()
                .setScope(io.opentelemetry.proto.common.v1.InstrumentationScope.newBuilder().setName("sdk.protobuf")).addSpans(sdkSpan);
        var resource=io.opentelemetry.proto.resource.v1.Resource.newBuilder().addAttributes(
                io.opentelemetry.proto.common.v1.KeyValue.newBuilder().setKey("service.name")
                .setValue(io.opentelemetry.proto.common.v1.AnyValue.newBuilder().setStringValue("source-agent")));
        var bytes=io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest.newBuilder().addResourceSpans(
                io.opentelemetry.proto.trace.v1.ResourceSpans.newBuilder().setResource(resource).addScopeSpans(scoped)).build().toByteArray();
        ingest(new OtlpProtobufDecoder(json).decode("traces",bytes));
        var original=json.readTree(stored()).path(OtlpSpanSourceEnvelope.KEY);
        assertThat(original.path("instrumentation_scope").asText()).isEqualTo("sdk.protobuf");
        assertThat(original.path("start_time_unix_nano").asText()).isEqualTo(START);
        assertThat(original.path("status_code").asText()).isEqualTo("UNSET");
    }
    @Test void disabledModeStripsPublicForgedEnvelope() throws Exception {
        ReflectionTestUtils.setField(parser,"spanSourceV1Enabled",false);ingest(wire());
        assertThat(json.readTree(stored()).has(OtlpSpanSourceEnvelope.KEY)).isFalse();
    }
    @Test void publicScopeCannotReplaceMissingTypedScope() throws Exception {
        var wire=wire();scope(wire).remove("scope");
        ((com.fasterxml.jackson.databind.node.ArrayNode)span(wire).path("attributes")).addObject()
                .put("key","otel.scope.name").putObject("value").put("stringValue","sdk.scope");
        ingest(wire);
        assertThat(json.readTree(stored()).has(OtlpSpanSourceEnvelope.KEY)).isFalse();
    }
    @Test void invalidRawTimeDoesNotProduceAnInventedSourceEnvelope() throws Exception {
        var wire=wire();span(wire).put("startTimeUnixNano","not-nanos");ingest(wire);
        assertThat(json.readTree(stored()).has(OtlpSpanSourceEnvelope.KEY)).isFalse();
    }
    @Test void maskedScopeDoesNotClaimExactUnredactedProvenance() throws Exception {
        var wire=wire();((ObjectNode)scope(wire).path("scope")).put("name","13812345678");ingest(wire);
        assertThat(json.readTree(stored()).has(OtlpSpanSourceEnvelope.KEY)).isFalse();
        assertThat(stored()).doesNotContain("13812345678");
    }
    @Test void unknownStatusDoesNotBecomeAnInventedUnsetSource() throws Exception {
        var wire=wire();((ObjectNode)span(wire).path("status")).put("code",99);ingest(wire);
        assertThat(json.readTree(stored()).has(OtlpSpanSourceEnvelope.KEY)).isFalse();
    }
    @Test void duplicateIdentityDoesNotOverwriteFirstPersistedSource() throws Exception {
        var wire=wire();ingest(wire());String first=stored();span(wire).put("startTimeUnixNano","1794040000123456790");
        assertThat(parser.parseTraces(json.convertValue(wire,OtlpTracePayload.class))).isZero();assertThat(stored()).isEqualTo(first);
    }
    @Test void durationNormalizationLeavesRawSourceUntouched() throws Exception {
        var wire=wire();span(wire).put("endTimeUnixNano","1794043600123456799");
        var child=span(wire).deepCopy();child.put("spanId","abcdef1234567890").put("parentSpanId",SPAN)
                .put("startTimeUnixNano","1794040000133456789").put("endTimeUnixNano","1794040000143456789");
        ((com.fasterxml.jackson.databind.node.ArrayNode)scope(wire).path("spans")).add(child);
        assertThat(parser.parseTraces(json.convertValue(wire,OtlpTracePayload.class))).isEqualTo(2);
        assertThat(json.readTree(stored()).path(OtlpSpanSourceEnvelope.KEY).path("end_time_unix_nano").asText())
                .isEqualTo("1794043600123456799");
        try(var statement=db.createStatement();var rows=statement.executeQuery("SELECT end_time FROM spans WHERE span_id='"+SPAN+"'")){
            rows.next();assertThat(rows.getTimestamp(1).toInstant()).isBefore(java.time.Instant.ofEpochSecond(1794043600L));
        }
    }
}
