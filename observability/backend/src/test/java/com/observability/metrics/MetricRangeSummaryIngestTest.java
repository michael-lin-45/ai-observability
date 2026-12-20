package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.*;
import com.observability.metrics.catalog.*;
import com.observability.repository.*;
import com.observability.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** New isolated H2 only; retained SDK seconds are ingested through the real normalization path. */
@DataJpaTest(showSql=false,properties="spring.jpa.hibernate.ddl-auto=create-drop")
class MetricRangeSummaryIngestTest {
    static final String SYSTEM="mobile-bank-jiuwen-java";
    @Autowired MetricFactRepository facts;
    @Test void realSecondsNormalizeToPersistedMsWhileSummaryAndRefusedBucketsStayIndependent() throws Exception {
        var mapper=new ObjectMapper();var directory=mock(SystemDirectory.class);
        when(directory.systemKeyForProducer("d57a-balance")).thenReturn(Optional.of(SYSTEM));
        when(directory.systemKeyForProducer("d57a-intent")).thenReturn(Optional.of(SYSTEM));
        when(directory.systems()).thenReturn(List.of(new RegisteredSystem(SYSTEM,"openjiuwen-v1",
                Set.of("intent-bank-router","balance-agent"),"owned","ACTIVE")));
        var catalog=new BackendMetricCatalog();var sql=new SqlMetricQueryAdapter(facts,mapper,
                Clock.fixed(MetricRangeSummaryTest.TO,ZoneOffset.UTC),Duration.ofDays(1));sql.configureRangeSummary(true);
        var parser=new OtlpParserService(mock(RedisMetricsService.class),mock(MetricsAggRepository.class),
                mock(SpanRepository.class),mock(LogRepository.class),mapper,sql,catalog,mock(MetricCompatibilityGuard.class),false,
                new SystemResolver(directory),directory,new SemanticMappingRepository(catalog),
                MetricRejectionLedger.memoryOnly(),new IngestMaskingPolicy(),false);
        var fixture=mapper.readTree(Objects.requireNonNull(getClass().getResourceAsStream("/metrics/d60-retained-sdk-seconds.json")));
        for(var payload:fixture.path("payloads")) {
            parser.parseMetrics(mapper.treeToValue(payload,OtlpMetricPayload.class));
            parser.parseMetrics(mapper.treeToValue(payload,OtlpMetricPayload.class));
        }
        var rows=facts.findAll().stream().filter(f->"RUN-005".equals(f.getMetricId())).toList();
        assertThat(rows).hasSize(29).allSatisfy(f->{var proof=MetricRangeSourceMetadata.read(f.getTagsJson());assertThat(proof.unit()).isEqualTo("ms");assertThat(proof.sourceStartVerified()).isTrue();});
        for(var row:rows) {
            var raw=fixture.path("payloads").findValues("dataPoints").stream().flatMap(n->{var list=new ArrayList<com.fasterxml.jackson.databind.JsonNode>();n.forEach(list::add);return list.stream();})
                    .filter(n->Instant.ofEpochSecond(Long.parseLong(n.path("timeUnixNano").asText())/1_000_000_000L,Long.parseLong(n.path("timeUnixNano").asText())%1_000_000_000L).equals(row.getWindowEnd())).findFirst().orElseThrow();
            assertThat(row.getSampleSum()).isCloseTo(raw.path("sum").asDouble()*1000,within(1e-6));
            var bounds=mapper.readTree(row.getExplicitBoundsJson());
            for(int i=0;i<bounds.size();i++)assertThat(bounds.get(i).asDouble()).isEqualTo(raw.path("explicitBounds").get(i).asDouble()*1000);
        }
        var result=sql.query(MetricRangeSummaryTest.query());
        assertThat(result.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);assertThat(result.points()).isEmpty();
        assertThat(result.rangeSummary().count()).isEqualTo(4d);assertThat(result.rangeSummary().sum()).isCloseTo(8945.9751,within(1e-6));
        assertThat(result.rangeSummary().aggregation()).isEqualTo("RANGE_MEAN_OVER_RECEIVED_SAMPLES");assertThat(result.rangeSummary().satisfiesCatalogAggregation()).isFalse();
        var pointQuery=new MetricQuery("RUN-005",MetricRangeSummaryTest.query().canonicalName(),
                Instant.parse("2026-11-07T17:05:30Z"),Instant.parse("2026-11-07T17:05:30Z"),"5m",Map.of(),SYSTEM,List.of(SYSTEM));
        assertThat(sql.query(pointQuery).points()).isNotEmpty().allSatisfy(p->assertThat(p.tags()).doesNotContainKey(MetricRangeSourceMetadata.KEY));
        // Same key, wrong persisted unit: no scaling guess and no partial result.
        var changed=rows.get(0);MetricRangeSummaryTest.setProof(changed,"s",true);facts.saveAndFlush(changed);
        assertThat(sql.query(MetricRangeSummaryTest.query()).rangeSummary().reason()).isEqualTo("UNIT_NOT_VERIFIED");
        facts.deleteAll();facts.flush();
        var forged=fixture.path("payloads").get(0).deepCopy();
        var dp=(com.fasterxml.jackson.databind.node.ObjectNode)forged.path("resourceMetrics").get(0).path("scopeMetrics").get(0).path("metrics").get(0).path("histogram").path("dataPoints").get(0);
        dp.remove("startTimeUnixNano");
        var marker=mapper.createObjectNode().put("key",MetricRangeSourceMetadata.KEY);
        marker.set("value",mapper.createObjectNode().put("stringValue","{\"schemaVersion\":1,\"unit\":\"ms\",\"sourceStartVerified\":true}"));
        ((com.fasterxml.jackson.databind.node.ArrayNode)dp.path("attributes")).add(marker);
        parser.parseMetrics(mapper.treeToValue(forged,OtlpMetricPayload.class));
        assertThat(facts.findAll()).singleElement().satisfies(f->assertThat(MetricRangeSourceMetadata.read(f.getTagsJson()).sourceStartVerified()).isFalse());
        assertThat(sql.query(MetricRangeSummaryTest.query()).rangeSummary().reason()).isEqualTo("UNKNOWN_PREFIX");
    }
}
