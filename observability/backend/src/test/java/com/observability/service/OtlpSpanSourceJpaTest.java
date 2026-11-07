package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpTracePayload;
import com.observability.ingest.*;
import com.observability.metrics.*;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.model.SpanEntity;
import com.observability.openjiuwen.OtlpProtobufDecoder;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual Spring property binding, repository transactions and production schema; synthetic OTLP only. */
@DataJpaTest(showSql=false,properties={"spring.jpa.hibernate.ddl-auto=none",
        "spring.sql.init.mode=always","spring.sql.init.schema-locations=classpath:schema.sql",
        "spring.sql.init.continue-on-error=false","spring.jpa.show-sql=false","logging.level.org.hibernate.SQL=OFF",
        "spring.datasource.url=jdbc:h2:mem:span-source-${random.uuid};MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.username=sa","spring.datasource.password="})
@AutoConfigureTestDatabase(replace=AutoConfigureTestDatabase.Replace.NONE)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional(propagation=Propagation.NOT_SUPPORTED)
@Import({SpanSourceJpaSupport.Config.class,OtlpParserService.class})
abstract class SpanSourceJpaSupport {
    static final String TRACE="2234567890abcdef1234567890abcdef",SPAN="2234567890abcdef";
    static final String START="1794040000123456789",END="1794040000123456799";
    @Autowired SpanRepository repository;
    @Autowired OtlpParserService parser;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @TestConfiguration static class Config {
        @Bean ObjectMapper json(){return new ObjectMapper();}
        @Bean RedisMetricsService redis(){return mock(RedisMetricsService.class);}
        @Bean MetricIngestPort metricPort(){return mock(MetricIngestPort.class);}
        @Bean BackendMetricCatalog catalog(){return new BackendMetricCatalog();}
        @Bean MetricCompatibilityGuard compatibility(){return mock(MetricCompatibilityGuard.class);}
        @Bean SystemDirectory directory(){
            var result=mock(SystemDirectory.class);
            when(result.systems()).thenReturn(List.of(new RegisteredSystem("jpa-source-system","legacy-default-v1",Set.of("jpa-source-agent"),"test","ACTIVE")));
            when(result.systemKeyForProducer(anyString())).thenReturn(Optional.empty());return result;
        }
        @Bean SystemResolver resolver(SystemDirectory directory){return new SystemResolver(directory);}
        @Bean SemanticMappingRepository mapping(BackendMetricCatalog catalog){return new SemanticMappingRepository(catalog);}
        @Bean MetricRejectionLedger ledger(){return MetricRejectionLedger.memoryOnly();}
        @Bean IngestMaskingPolicy masking(){return new IngestMaskingPolicy();}
    }
    @BeforeEach void clearAndCheckRealSchema() throws Exception {
        try(var connection=jdbc.getDataSource().getConnection()){
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:");
        }
        repository.deleteAll();
        assertThat(jdbc.queryForObject("SELECT SETTING_VALUE FROM INFORMATION_SCHEMA.SETTINGS WHERE SETTING_NAME='MODE'",String.class))
                .isEqualTo("MySQL");
        assertThat(jdbc.queryForObject("SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS WHERE UPPER(TABLE_NAME)='SPANS' AND UPPER(COLUMN_NAME)='ATTRIBUTES'",String.class))
                .isEqualToIgnoringCase("CHARACTER LARGE OBJECT");
    }
    ObjectNode wire() throws Exception {
        return (ObjectNode)json.readTree("""
            {"resourceSpans":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"jpa-source-agent"}}]},
            "scopeSpans":[{"scope":{"name":"sdk.jpa.scope","version":"1.2"},"spans":[{
            "traceId":"%s","spanId":"%s","name":"source-test","startTimeUnixNano":"%s","endTimeUnixNano":"%s",
            "status":{"code":1},"attributes":[{"key":"execution.id","value":{"stringValue":"jpa-request-1"}},
            {"key":"execution.attempt","value":{"intValue":"1"}},{"key":"execution.phase","value":{"stringValue":"server"}},
            {"key":"obs.otlp.source.v1","value":{"stringValue":"forged"}}]}]}]}]}
            """.formatted(TRACE,SPAN,START,END));
    }
    ObjectNode span(ObjectNode wire){return (ObjectNode)wire.path("resourceSpans").get(0).path("scopeSpans").get(0).path("spans").get(0);}
    void ingest(ObjectNode wire){assertThat(parser.parseTraces(json.convertValue(wire,OtlpTracePayload.class))).isEqualTo(1);repository.flush();}
    String persisted(){
        var saved=repository.findAll();assertThat(saved).hasSize(1);
        String sql=jdbc.queryForObject("SELECT attributes FROM spans WHERE trace_id=? AND span_id=?",String.class,TRACE,SPAN);
        assertThat(saved.get(0).getAttributes()).isEqualTo(sql);return sql;
    }
}

@TestPropertySource(properties="observability.ingest.span-source-v1-enabled=true")
class OtlpSpanSourceJpaTest extends SpanSourceJpaSupport {
    @Test void enabledPropertyAndJpaCommitsPreserveExactTypedSource() throws Exception {
        ingest(wire());String stored=persisted();var source=json.readTree(stored).path(OtlpSpanSourceEnvelope.KEY);
        assertThat(source.path("start_time_unix_nano").asText()).isEqualTo(START);
        assertThat(source.path("end_time_unix_nano").asText()).isEqualTo(END);
        assertThat(source.path("instrumentation_scope").asText()).isEqualTo("sdk.jpa.scope");
        assertThat(source.path("scope_version").asText()).isEqualTo("1.2");
        String output=System.getProperty("span.source.jpa.csv.output");
        if(output!=null){
            String[] values=jdbc.queryForObject("SELECT trace_id,span_id,parent_span_id,service_name,status_code,attributes FROM spans WHERE trace_id=? AND span_id=?",
                    (rs,row)->new String[]{rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6)},TRACE,SPAN);
            assertThat(values).isNotNull();
            String csv="TRACE_ID,SPAN_ID,PARENT_SPAN_ID,SERVICE_NAME,STATUS_CODE,ATTRIBUTES\n"+Arrays.stream(values)
                    .map(value->"\""+(value==null?"":value.replace("\"","\"\""))+"\"").collect(java.util.stream.Collectors.joining(","))+"\n";
            Files.writeString(Path.of(output),csv,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        }
    }
    @Test void protobufDecoderAlsoPersistsTypedScopeThroughJpa() throws Exception {
        var original=io.opentelemetry.proto.trace.v1.Span.newBuilder()
                .setTraceId(com.google.protobuf.ByteString.copyFrom(HexFormat.of().parseHex(TRACE)))
                .setSpanId(com.google.protobuf.ByteString.copyFrom(HexFormat.of().parseHex(SPAN)))
                .setName("jpa-protobuf").setStartTimeUnixNano(Long.parseLong(START)).setEndTimeUnixNano(Long.parseLong(END));
        var scoped=io.opentelemetry.proto.trace.v1.ScopeSpans.newBuilder().setScope(
                io.opentelemetry.proto.common.v1.InstrumentationScope.newBuilder().setName("sdk.jpa.protobuf")).addSpans(original);
        var bytes=io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest.newBuilder().addResourceSpans(
                io.opentelemetry.proto.trace.v1.ResourceSpans.newBuilder().addScopeSpans(scoped).setResource(
                io.opentelemetry.proto.resource.v1.Resource.newBuilder().addAttributes(
                io.opentelemetry.proto.common.v1.KeyValue.newBuilder().setKey("service.name").setValue(
                io.opentelemetry.proto.common.v1.AnyValue.newBuilder().setStringValue("jpa-source-agent"))))).build().toByteArray();
        ingest(new OtlpProtobufDecoder(json).decode("traces",bytes));
        var source=json.readTree(persisted()).path(OtlpSpanSourceEnvelope.KEY);
        assertThat(source.path("instrumentation_scope").asText()).isEqualTo("sdk.jpa.protobuf");
        assertThat(source.path("start_time_unix_nano").asText()).isEqualTo(START);
        assertThat(source.path("status_code").asText()).isEqualTo("UNSET");
    }
    @Test void duplicateInputDoesNotReplaceFirstCommittedSource() throws Exception {
        var wire=wire();ingest(wire);String first=persisted();span(wire).put("startTimeUnixNano","1794040000123456790");
        assertThat(parser.parseTraces(json.convertValue(wire,OtlpTracePayload.class))).isZero();assertThat(persisted()).isEqualTo(first);
    }
    @Test void legacyRowIsNotBackfilledOnDuplicateIngest() throws Exception {
        var row=new SpanEntity();row.setTraceId(TRACE);row.setSpanId(SPAN);row.setServiceName("jpa-source-agent");
        row.setSystemKey("jpa-source-system");
        row.setStartTime(Instant.ofEpochSecond(1794040000));row.setEndTime(row.getStartTime().plusSeconds(1));
        row.setAttributes("{\"otel.scope.name\":\"public-scope-only\"}");repository.saveAndFlush(row);
        assertThat(parser.parseTraces(json.convertValue(wire(),OtlpTracePayload.class))).isZero();
        assertThat(json.readTree(persisted()).has(OtlpSpanSourceEnvelope.KEY)).isFalse();
    }
    @Test void publicAttributeDoesNotSupplyMissingTypedScope() throws Exception {
        var wire=wire();((ObjectNode)wire.path("resourceSpans").get(0).path("scopeSpans").get(0)).remove("scope");
        ingest(wire);assertThat(json.readTree(persisted()).has(OtlpSpanSourceEnvelope.KEY)).isFalse();
    }
}

class OtlpSpanSourceJpaDefaultTest extends SpanSourceJpaSupport {
    @Test void absentPropertyKeepsFeatureOffThroughActualSpringInjection() throws Exception {
        ingest(wire());assertThat(json.readTree(persisted()).has(OtlpSpanSourceEnvelope.KEY)).isFalse();
    }
}
