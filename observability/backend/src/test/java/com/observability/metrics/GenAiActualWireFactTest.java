package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.*;
import com.observability.metrics.catalog.*;
import com.observability.openjiuwen.OtlpProtobufDecoder;
import com.observability.repository.*;
import com.observability.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual A1 HTTP-model/SDK wire bytes into real H2/query; no manufactured observation or catalog activation. */
@DataJpaTest(showSql=false,properties="spring.jpa.hibernate.ddl-auto=create-drop")
@EnabledIfSystemProperty(named="bank.genai.wire.fixture",matches=".+")
class GenAiActualWireFactTest {
    static final String SYSTEM="mobile-bank-jiuwen-java", NAME="gen_ai.client.operation.duration";
    @Autowired MetricFactRepository facts;
    final ObjectMapper mapper=new ObjectMapper();
    ObjectNode wire;
    OtlpParserService parser;
    SqlMetricQueryAdapter sql;
    Instant evaluation;

    @BeforeEach void prepare() throws Exception {
        Path source=Path.of(System.getProperty("bank.genai.wire.fixture"));byte[] bytes=Files.readAllBytes(source);
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))
                .isEqualTo(System.getProperty("bank.genai.wire.sha256"));
        wire=new OtlpProtobufDecoder(mapper).decode("metrics",bytes);
        var point=genAi().path("histogram").path("dataPoints").get(0);
        long nanos=Long.parseUnsignedLong(point.path("timeUnixNano").asText());
        evaluation=Instant.ofEpochSecond(nanos/1_000_000_000L,nanos%1_000_000_000L).plusSeconds(1);
        var directory=mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(new RegisteredSystem(SYSTEM,"openjiuwen-v1",
                Set.of("balance-agent"),"owned", "ACTIVE")));
        when(directory.systemKeyForProducer("owned-genai")).thenReturn(Optional.of(SYSTEM));
        var catalog=new BackendMetricCatalog();
        sql=new SqlMetricQueryAdapter(facts,mapper,Clock.fixed(evaluation,ZoneOffset.UTC),Duration.ofMinutes(10));
        parser=new OtlpParserService(mock(RedisMetricsService.class),mock(MetricsAggRepository.class),
                mock(SpanRepository.class),mock(LogRepository.class),mapper,sql,catalog,mock(MetricCompatibilityGuard.class),false,
                new SystemResolver(directory),directory,new SemanticMappingRepository(catalog),
                MetricRejectionLedger.memoryOnly(),new IngestMaskingPolicy(),false);
    }
    ObjectNode genAi() {
        for(var resource:wire.path("resourceMetrics"))for(var scope:resource.path("scopeMetrics"))
            if("openjiuwen.gen_ai.model.v1".equals(scope.path("scope").path("name").asText()))
                for(var metric:scope.path("metrics"))if(NAME.equals(metric.path("name").asText()))return (ObjectNode)metric;
        throw new AssertionError("actual canonical wire source missing");
    }
    void ingest(){parser.parseMetrics(mapper.convertValue(wire,OtlpMetricPayload.class));}

    @Test void realSdkSecondsCountSumAndBucketsSurviveGovernanceAndDuplicateWireDoesNotDoubleCount() throws Exception {
        var original=genAi().path("histogram").path("dataPoints").get(0);
        double count=original.path("count").asDouble(), sum=original.path("sum").asDouble()*1000;
        assertThat(count).isGreaterThanOrEqualTo(2);ingest();ingest();
        var rows=facts.findAll().stream().filter(f->"RUN-005".equals(f.getMetricId())).toList();
        assertThat(rows).singleElement().satisfies(row->{
            assertThat(row.getSystemKey()).isEqualTo(SYSTEM);assertThat(row.getSampleCount()).isEqualTo(count);
            assertThat(row.getSampleSum()).isCloseTo(sum,within(1e-9));
            assertThat(row.getTagsJson()).contains("owned-model");
            try {
                var bounds=mapper.readTree(row.getExplicitBoundsJson());
                assertThat(bounds.size()).isEqualTo(original.path("explicitBounds").size());
                for(int i=0;i<bounds.size();i++)assertThat(bounds.get(i).asDouble())
                        .isCloseTo(original.path("explicitBounds").get(i).asDouble()*1000,within(1e-9));
            }catch(java.io.IOException invalid){throw new AssertionError(invalid);}
        });
        var query=new MetricQuery("RUN-005",NAME,evaluation,evaluation,"5m",Map.of()).withGrantedSystemKeys(List.of(SYSTEM));
        assertThat(sql.query(query).points()).singleElement().satisfies(point->{
            assertThat(point.count()).isEqualTo(count);assertThat(point.sum()).isCloseTo(sum,within(1e-9));
        });
        assertThat(facts.findAll()).noneMatch(f->"otel.sdk.metric_reader.collection.duration".equals(f.getCanonicalName()));
        assertThat(sql.query(query.withGrantedSystemKeys(List.of("foreign-system"))).points()).isEmpty();
    }
    @Test void diagnosticScopeCannotImpersonateCanonicalGenAiSource() {
        for(var resource:wire.path("resourceMetrics"))for(var scope:resource.path("scopeMetrics"))
            if("openjiuwen.gen_ai.model.v1".equals(scope.path("scope").path("name").asText()))
                ((ObjectNode)scope.path("scope")).put("name","bank.native-execution");
        ingest();assertThat(facts.findAll()).noneMatch(f->"RUN-005".equals(f.getMetricId()));
    }
    @Test void publicSystemKeyCannotOverrideTheRegisteredServiceOwnerOrGrantForeignReads() {
        for(var resource:wire.path("resourceMetrics"))for(var attr:resource.path("resource").path("attributes"))
            if("system_key".equals(attr.path("key").asText()))((ObjectNode)attr.path("value")).put("stringValue","foreign-system");
        ingest();assertThat(facts.findAll()).filteredOn(f->"RUN-005".equals(f.getMetricId())).singleElement()
                .satisfies(f->assertThat(f.getSystemKey()).isEqualTo(SYSTEM));
        var query=new MetricQuery("RUN-005",NAME,evaluation,evaluation,"5m",Map.of())
                .withGrantedSystemKeys(List.of("foreign-system"));
        assertThat(sql.query(query).points()).isEmpty();
    }
    @Test void unregisteredServiceIsQuarantinedAndPublicKeyDoesNotAuthorizeBankQueries() {
        for(var resource:wire.path("resourceMetrics"))for(var attr:resource.path("resource").path("attributes"))
            if("service.name".equals(attr.path("key").asText()))((ObjectNode)attr.path("value")).put("stringValue","unknown-service");
        ingest();assertThat(facts.findAll()).filteredOn(f->"RUN-005".equals(f.getMetricId())).singleElement()
                .satisfies(f->assertThat(f.getSystemKey()).isEqualTo(SystemResolution.UNKNOWN));
        var query=new MetricQuery("RUN-005",NAME,evaluation,evaluation,"5m",Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM));
        assertThat(sql.query(query).points()).isEmpty();
    }
}
