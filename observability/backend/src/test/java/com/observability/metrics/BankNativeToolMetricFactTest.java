package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.*;
import com.observability.metrics.catalog.*;
import com.observability.repository.*;
import com.observability.service.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Candidate-only availability through existing snapshot API; generated/active catalog is unchanged. */
@DataJpaTest(showSql=false, properties="spring.jpa.hibernate.ddl-auto=create-drop")
class BankNativeToolMetricFactTest {
    private static final String SYSTEM = "mobile-bank-jiuwen-java";
    private static final Instant NOW = Instant.parse("2026-10-31T00:00:00Z");
    @Autowired MetricFactRepository facts;
    final ObjectMapper mapper = new ObjectMapper();
    BackendMetricCatalog catalog;
    SystemDirectory directory;
    OtlpParserService parser;
    SqlMetricQueryAdapter sql;

    @BeforeEach void init() {
        catalog = new BackendMetricCatalog();
        directory = mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(new RegisteredSystem(SYSTEM,"openjiuwen-v1",Set.of("transfer-agent"),null,"ACTIVE")));
        when(directory.systemKeyForProducer("bank-owned-producer")).thenReturn(Optional.of(SYSTEM));
        sql = new SqlMetricQueryAdapter(facts,mapper,Clock.fixed(NOW,ZoneOffset.UTC),Duration.ofMinutes(10));
        parser = new OtlpParserService(mock(RedisMetricsService.class),mock(MetricsAggRepository.class),
                mock(SpanRepository.class),mock(LogRepository.class),mapper,sql,catalog,mock(MetricCompatibilityGuard.class),false,
                new SystemResolver(directory),directory,new SemanticMappingRepository(catalog),
                MetricRejectionLedger.memoryOnly(),new IngestMaskingPolicy(),false);
    }

    private void candidateAvailable() {
        var documents = catalog.listCatalog().stream().map(entry -> {
            var document = MetricCatalogDocument.fromEntry(entry, mapper);
            if (!entry.metricId().equals("AGT-020")) return document;
            var payload = new LinkedHashMap<>(document.payload()); payload.put("status","AVAILABLE"); payload.put("targetStatus","ACTIVE");
            return new MetricCatalogDocument(document.metricId(),document.dimension(),document.subDimension(),document.dataSource(),
                    document.implementationMethod(),document.collection(),document.businessPriority(),document.implementationPriority(),
                    "AVAILABLE",document.displayName(),payload);
        }).toList();
        catalog.replaceSnapshot(catalog.prepareSnapshot("2026-10-31.2",catalog.sourceSha256(),"candidate-only",documents));
    }

    @Test void exactA1CumulativeSourcePersistsOnceAndQueriesOnlyToolName() {
        candidateAvailable();
        var one = point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,"{call}",1,true,Map.of("tool_name","execute_transfer"),60);
        parser.parseMetrics(one); parser.parseMetrics(one);
        assertThat(facts.count()).isEqualTo(1);
        parser.parseMetrics(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,"{call}",1,true,Map.of("tool_name","execute_transfer"),30));
        parser.parseMetrics(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,"{call}",2,true,Map.of("tool_name","execute_transfer"),10));
        var result = sql.query(new MetricQuery("AGT-020","ai.agent.tool.execution.count",NOW,NOW,"5m",Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM)));
        assertThat(result.points()).singleElement().satisfies(value -> {
            assertThat(value.value()).isEqualTo(2d); assertThat(value.tags()).containsOnlyKeys("tool_name");
        });
        assertThat(new BackendMetricCatalog().describe("AGT-020").status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);
    }

    @Test void explicitCanonicalIdCannotBypassScopeProducerOrSystemOwner() {
        candidateAvailable();
        for (String bad : List.of("scope","producer","system","profile")) {
            facts.deleteAll();
            if (bad.equals("profile")) when(directory.systems()).thenReturn(List.of(new RegisteredSystem(SYSTEM,"legacy-v1",Set.of("transfer-agent"),null,"ACTIVE")));
            parser.parseMetrics(point("ai.agent.tool.execution.count",bad.equals("scope") ? "core.tracerotel" : "bank.native-execution",
                    bad.equals("producer") ? "unknown-producer" : "bank-owned-producer",bad.equals("system") ? "other-system" : SYSTEM,
                    "{call}",1,true,Map.of("tool_name","execute_transfer","ai.metric.id","AGT-020"),10));
            assertThat(facts.count()).as(bad).isZero();
        }
    }

    @Test void nativeInstrumentRequiresRegisteredScopeProducerSystemAndActiveOwner() {
        candidateAvailable();
        for (String bad : List.of("scope", "producer", "system", "inactive", "producer-system", "gauge")) {
            facts.deleteAll();
            when(directory.systems()).thenReturn(List.of(new RegisteredSystem(SYSTEM,"openjiuwen-v1",Set.of("transfer-agent"),null,
                    bad.equals("inactive") ? "INACTIVE" : "ACTIVE")));
            when(directory.systemKeyForProducer("bank-owned-producer")).thenReturn(Optional.of(bad.equals("producer-system") ? "other-system" : SYSTEM));
            var payload = point("bank.jiuwen.tool.execution.count",bad.equals("scope") ? "core.tracerotel" : "bank.native-execution",
                    bad.equals("producer") ? "unknown-producer" : "bank-owned-producer",bad.equals("system") ? "other-system" : SYSTEM,
                    "{call}",1,true,Map.of("tool_name","execute_transfer"),10);
            if (bad.equals("gauge")) {
                var tree = mapper.valueToTree(payload);
                var metric = (com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/resourceMetrics/0/scopeMetrics/0/metrics/0");
                var points = metric.get("sum").get("dataPoints"); metric.remove("sum");
                metric.set("gauge", mapper.createObjectNode().set("dataPoints", points));
                payload = mapper.convertValue(tree,OtlpMetricPayload.class);
            }
            parser.parseMetrics(payload);
            assertThat(facts.count()).as("raw native source %s",bad).isZero();
        }
    }

    @Test void malformedCounterShapesAndExtraDimensionsNeverReachFacts() {
        candidateAvailable();
        for (String bad : List.of("fraction","negative","nonmonotonic","unit","missing-name","extra-dimension")) {
            facts.deleteAll();
            Map<String,String> tags = bad.equals("missing-name") ? Map.of() : bad.equals("extra-dimension")
                    ? Map.of("tool_name","execute_transfer","outcome","success") : Map.of("tool_name","execute_transfer");
            parser.parseMetrics(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,
                    bad.equals("unit") ? "ms" : "{call}",bad.equals("fraction") ? 1.5 : bad.equals("negative") ? -1 : 1,
                    !bad.equals("nonmonotonic"),tags,10));
            assertThat(facts.count()).as(bad).isZero();
        }
    }

    @Test void generatedWaitingSourceCatalogStillRejectsAnOtherwiseValidA1Point() {
        parser.parseMetrics(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,"{call}",1,true,Map.of("tool_name","execute_transfer"),10));
        assertThat(facts.count()).isZero();
        assertThat(catalog.describe("AGT-020").status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"missing","malformed","fraction-string","boolean","both","double","floating-int"})
    void rawCounterOneofNeverConvertsBadInputToZeroOrRoundsIt(String mode) {
        candidateAvailable();
        var tree = mapper.valueToTree(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,
                "{call}",1,true,Map.of("tool_name","execute_transfer"),10));
        var data = (com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0");
        data.remove("asInt"); data.remove("asDouble");
        switch(mode) {
            case "malformed" -> data.put("asInt","not-a-number");
            case "fraction-string" -> data.put("asInt","1.0000000000000001");
            case "boolean" -> data.put("asInt",true);
            case "both" -> { data.put("asInt","1"); data.put("asDouble",1); }
            case "double" -> data.put("asDouble",1);
            case "floating-int" -> data.put("asInt",1.0);
            default -> { }
        }
        parser.parseMetrics(mapper.convertValue(tree,OtlpMetricPayload.class));
        assertThat(facts.count()).as("raw numeric %s",mode).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"hidden-empty","bool-tool","wrong-string-type"})
    void rawDimensionsCannotHideAnExtraSeriesOrCoerceBooleanToolName(String mode) {
        candidateAvailable();
        var tree = mapper.valueToTree(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,
                "{call}",1,true,Map.of("tool_name","execute_transfer"),10));
        var attrs = (com.fasterxml.jackson.databind.node.ArrayNode)tree.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0/attributes");
        if (mode.equals("hidden-empty")) attrs.add(mapper.createObjectNode().put("key","hidden").set("value",mapper.createObjectNode()));
        else ((com.fasterxml.jackson.databind.node.ObjectNode)attrs.get(0)).set("value",mapper.createObjectNode()
                .put(mode.equals("bool-tool") ? "boolValue" : "stringValue",true));
        parser.parseMetrics(mapper.convertValue(tree,OtlpMetricPayload.class));
        assertThat(facts.count()).as("raw dimensions %s",mode).isZero();
    }

    @Test void validExplicitIntegerZeroIsNotConfusedWithMissingNumericData() {
        candidateAvailable();
        parser.parseMetrics(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,
                "{call}",0,true,Map.of("tool_name","execute_transfer"),10));
        assertThat(facts.count()).isEqualTo(1);
        var result=sql.query(new MetricQuery("AGT-020","ai.agent.tool.execution.count",NOW,NOW,"5m",Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM)));
        assertThat(result.points()).singleElement().satisfies(point -> assertThat(point.value()).isZero());
    }

    @Test void malformedNativePointDoesNotSuppressHealthyIntegerSiblingOrDuplicateItOnRetry() {
        candidateAvailable();
        var tree = mapper.valueToTree(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,
                "{call}",1,true,Map.of("tool_name","execute_transfer"),10));
        var points = (com.fasterxml.jackson.databind.node.ArrayNode)tree.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints");
        var bad = (com.fasterxml.jackson.databind.node.ObjectNode)points.get(0).deepCopy();
        ((com.fasterxml.jackson.databind.node.ArrayNode)bad.get("attributes")).add(
                mapper.createObjectNode().put("key","hidden").set("value",mapper.createObjectNode()));
        var good = (com.fasterxml.jackson.databind.node.ObjectNode)points.get(0).deepCopy();
        good.put("asInt",1L); // actual numeric long is valid alongside the standard OTLP integer string.
        points.removeAll(); points.add(bad); points.add(good);
        var payload = mapper.convertValue(tree,OtlpMetricPayload.class);
        parser.parseMetrics(payload); parser.parseMetrics(payload);
        assertThat(facts.count()).isEqualTo(1);
        var result=sql.query(new MetricQuery("AGT-020","ai.agent.tool.execution.count",NOW,NOW,"5m",Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM)));
        assertThat(result.points()).singleElement().satisfies(point -> assertThat(point.value()).isEqualTo(1));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"missing-start","missing-end","bad-end","zero-end","negative-end","reversed",
            "overflow-start","overflow-end","leading-zero","whitespace"})
    void nativeCounterTimestampsCannotBeInventedOrRepaired(String mode) {
        candidateAvailable();
        var tree = mapper.valueToTree(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,
                "{call}",1,true,Map.of("tool_name","execute_transfer"),10));
        var data = (com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0");
        switch(mode) {
            case "missing-start" -> data.remove("startTimeUnixNano");
            case "missing-end" -> data.remove("timeUnixNano");
            case "bad-end" -> data.put("timeUnixNano","not-a-time");
            case "zero-end" -> data.put("timeUnixNano","0");
            case "negative-end" -> data.put("timeUnixNano","-1");
            case "overflow-start" -> data.put("startTimeUnixNano","9223372036854775808");
            case "overflow-end" -> data.put("timeUnixNano","9223372036854775808");
            case "leading-zero" -> data.put("timeUnixNano","0"+nano(NOW.minusSeconds(10)));
            case "whitespace" -> data.put("timeUnixNano"," "+nano(NOW.minusSeconds(10)));
            default -> data.put("startTimeUnixNano",nano(NOW));
        }
        parser.parseMetrics(mapper.convertValue(tree,OtlpMetricPayload.class));
        assertThat(facts.count()).as("raw timestamp %s",mode).isZero();
    }

    @Test void equalNativeTimesRemainValidAndMalformedTimeDoesNotSuppressHealthySibling() {
        candidateAvailable();
        var tree = mapper.valueToTree(point("bank.jiuwen.tool.execution.count","bank.native-execution","bank-owned-producer",SYSTEM,
                "{call}",1,true,Map.of("tool_name","execute_transfer"),10));
        var points = (com.fasterxml.jackson.databind.node.ArrayNode)tree.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints");
        var good = (com.fasterxml.jackson.databind.node.ObjectNode)points.get(0);
        good.set("startTimeUnixNano",good.get("timeUnixNano"));
        var bad = good.deepCopy(); bad.remove("timeUnixNano");
        points.insert(0,bad);
        var payload=mapper.convertValue(tree,OtlpMetricPayload.class);
        parser.parseMetrics(payload); parser.parseMetrics(payload);
        assertThat(facts.count()).isEqualTo(1);
    }

    private OtlpMetricPayload point(String name,String scope,String producer,String system,String unit,double count,
                                    boolean monotonic,Map<String,String> tags,int seconds) {
        var attrs = tags.entrySet().stream().map(entry -> attr(entry.getKey(),entry.getValue())).toList();
        var data = Map.of("attributes",attrs,"startTimeUnixNano",nano(NOW.minusSeconds(200)),"timeUnixNano",nano(NOW.minusSeconds(seconds)),"asInt",count==Math.rint(count) ? Long.toString((long)count) : Double.toString(count));
        return mapper.convertValue(Map.of("resourceMetrics",List.of(Map.of("resource",Map.of("attributes",List.of(
                attr("service.name","transfer-agent"),attr("system_key",system),attr("producer.id",producer))),
                "scopeMetrics",List.of(Map.of("scope",Map.of("name",scope),"metrics",List.of(Map.of("name",name,"unit",unit,
                        "sum",Map.of("aggregationTemporality",2,"isMonotonic",monotonic,"dataPoints",List.of(data))))))))),OtlpMetricPayload.class);
    }
    private static Map<String,Object> attr(String key,String value) { return Map.of("key",key,"value",Map.of("stringValue",value)); }
    private static String nano(Instant time) { return Long.toString(time.getEpochSecond()*1000000000L); }
}
