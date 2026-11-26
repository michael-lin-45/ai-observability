package com.observability.metrics;

import com.observability.ingest.SystemDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeToolSourcePreviewTest {
    private static final Instant END = Instant.parse("2026-11-26T17:18:15Z");
    private final SystemDirectory directory = mock(SystemDirectory.class);

    private NativeToolSourcePreview port(PrometheusRangeClient client) {
        when(directory.systemKeyForProducer(NativeToolSourcePreview.PRODUCER)).thenReturn(Optional.of(NativeToolSourcePreview.SYSTEM));
        return new NativeToolSourcePreview(client, directory, Clock.fixed(END, ZoneOffset.UTC), Duration.ofMinutes(10));
    }

    private MetricQuery request() {
        return NativeToolSourcePreview.request(END.minusSeconds(105), END, "execute_transfer", List.of(NativeToolSourcePreview.SYSTEM));
    }

    private Map<String,String> labels() {
        return Map.of("__name__", NativeToolSourcePreview.RAW_NAME, "system_key", NativeToolSourcePreview.SYSTEM,
                "producer_id", NativeToolSourcePreview.PRODUCER, "otel_scope_name", NativeToolSourcePreview.SCOPE,
                "tool_name", "execute_transfer", "instance", "127.0.0.1:9464");
    }

    private PrometheusRangeClient.PrometheusSeries series(double... values) {
        var samples = new java.util.ArrayList<PrometheusRangeClient.PrometheusSample>();
        for (int i=0;i<values.length;i++) samples.add(new PrometheusRangeClient.PrometheusSample(END.minusSeconds((values.length-1-i)*15L), values[i]));
        return new PrometheusRangeClient.PrometheusSeries(labels(), samples);
    }

    @Test void fixedSelectorKeepsCumulativeSamplesAndDoesNotClaimTurnAttribution() {
        var source = port((selector,from,to,step) -> {
            assertThat(selector).isEqualTo("workbuddy_bank_jiuwen_tool_execution_count_total{system_key=\"mobile-bank-jiuwen-java\",producer_id=\"mobile-bank-jiuwen-java-workflow\",otel_scope_name=\"bank.native-execution\",tool_name=\"execute_transfer\"}");
            assertThat(step).isEqualTo("15s");
            return List.of(series(1,1,2));
        }).preview(request());
        assertThat(source.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(source.includedInFormalAggregation()).isFalse();
        assertThat(source.series().get(0).samples()).extracting(NativeToolSourcePreview.Sample::value).containsExactly(1d,1d,2d);
        assertThat(source.series().get(0).observedResets()).isZero();
        assertThat(source.series().get(0).ownerBoundary()).isEqualTo("SHARED_OWNER_NOT_ISOLATED");
    }

    @Test void observedResetDoesNotBecomeAnIncreaseOrPerTurnCount() {
        var source = port((a,b,c,d) -> List.of(series(2,0,1))).preview(request());
        assertThat(source.series().get(0).observedResets()).isEqualTo(1);
        assertThat(source.series().get(0).samples()).extracting(NativeToolSourcePreview.Sample::value).containsExactly(2d,0d,1d);
    }

    @Test void frozenActualPrometheusWindowKeepsItsSevenRawSamplesAndSharedOwnerBoundary() throws Exception {
        var resource = getClass().getResourceAsStream("/native-tool-source/shared-transfer-window.json");
        assertThat(resource).isNotNull();
        var captured = new com.fasterxml.jackson.databind.ObjectMapper().readTree(resource);
        var actual = new java.util.ArrayList<PrometheusRangeClient.PrometheusSeries>();
        for (var item : captured.path("data").path("result")) {
            Map<String,String> labels = new java.util.LinkedHashMap<>();
            item.path("metric").fields().forEachRemaining(entry -> labels.put(entry.getKey(), entry.getValue().asText()));
            var samples = new java.util.ArrayList<PrometheusRangeClient.PrometheusSample>();
            for (var pair : item.path("values")) samples.add(new PrometheusRangeClient.PrometheusSample(
                    Instant.ofEpochSecond(pair.get(0).asLong()), Double.parseDouble(pair.get(1).asText())));
            actual.add(new PrometheusRangeClient.PrometheusSeries(labels, samples));
        }
        var source = port((selector, from, to, step) -> actual).preview(request());
        assertThat(source.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(source.series()).hasSize(1);
        assertThat(source.series().get(0).samples()).extracting(NativeToolSourcePreview.Sample::value)
                .containsExactly(1d, 1d, 1d, 1d, 1d, 2d, 2d);
        assertThat(source.series().get(0).observedResets()).isZero();
        assertThat(source.series().get(0).ownerBoundary()).isEqualTo("SHARED_OWNER_NOT_ISOLATED");
        assertThat(source.includedInFormalAggregation()).isFalse();
    }

    @Test void unresolvedOrForeignScopeIsRefusedBeforeSourceRead() {
        AtomicInteger calls = new AtomicInteger();
        var source = port((a,b,c,d) -> {calls.incrementAndGet();return List.of();});
        assertThatThrownBy(() -> source.query(NativeToolSourcePreview.request(END.minusSeconds(60),END,"execute_transfer",null))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> source.query(request().withGrantedSystemKeys(List.of("other")))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> source.query(request().withSystemKey(null))).isInstanceOf(AccessDeniedException.class);
        assertThat(calls).hasValue(0);
    }

    @Test void queryCannotSmugglePromqlRunSessionOrDifferentWindows() {
        AtomicInteger calls = new AtomicInteger();
        var source = port((a,b,c,d) -> {calls.incrementAndGet();return List.of();});
        for (var tags : List.of(Map.of("tool_name","execute_transfer\"} or up"), Map.of("tool_name","execute_transfer","runId","x"), Map.of("tool_name","execute_transfer","sessionId","x"))) {
            var q = new MetricQuery(NativeToolSourcePreview.SOURCE_ID, NativeToolSourcePreview.RAW_NAME, END.minusSeconds(60),END,"15s",tags,NativeToolSourcePreview.SYSTEM,List.of(NativeToolSourcePreview.SYSTEM));
            assertThatThrownBy(() -> source.query(q)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> source.query(NativeToolSourcePreview.request(END.minusSeconds(86401),END,"execute_transfer",List.of(NativeToolSourcePreview.SYSTEM)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> source.query(NativeToolSourcePreview.request(END,END.plusSeconds(1),"execute_transfer",List.of(NativeToolSourcePreview.SYSTEM)))).isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).hasValue(0);
    }

    @Test void emptySourceStaysNoDataRatherThanZero() {
        var source=port((a,b,c,d)->List.of()).preview(request());
        assertThat(source.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(source.series()).isEmpty();
    }

    @Test void sourceErrorStaysUnavailable() {
        assertThat(port((a,b,c,d)->{throw new MetricSourceUnavailableException("offline");}).preview(request()).status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
    }

    @Test void foreignResponseIsRejectedWithoutPartialNumericLeak() {
        var foreign=new java.util.HashMap<>(labels());foreign.put("producer_id","foreign");
        var bad=new PrometheusRangeClient.PrometheusSeries(foreign,series(2).samples());
        var result=port((a,b,c,d)->List.of(series(1),bad)).preview(request());
        assertThat(result.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(result.series()).isEmpty();
    }

    @Test void malformedCounterOrTimestampNeverBecomesAValidSample() {
        for(double v:new double[]{-1,0.5,Double.NaN,Double.POSITIVE_INFINITY,9_007_199_254_740_992d}) {
            assertThat(port((a,b,c,d)->List.of(series(v))).preview(request()).status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        }
        var future = new PrometheusRangeClient.PrometheusSeries(labels(),List.of(new PrometheusRangeClient.PrometheusSample(END.plusSeconds(1),1)));
        assertThat(port((a,b,c,d)->List.of(future)).preview(request()).status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
    }

    @Test void unknownLabelsDuplicateSeriesAndSamplesAreRejected() {
        var labels=new java.util.HashMap<>(labels());labels.put("session_id","private");
        assertThat(port((a,b,c,d)->List.of(new PrometheusRangeClient.PrometheusSeries(labels,series(1).samples()))).preview(request()).series()).isEmpty();
        assertThat(port((a,b,c,d)->List.of(series(1),series(1))).preview(request()).status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        var duplicate=new PrometheusRangeClient.PrometheusSeries(labels(),List.of(new PrometheusRangeClient.PrometheusSample(END,1),new PrometheusRangeClient.PrometheusSample(END,2)));
        assertThat(port((a,b,c,d)->List.of(duplicate)).preview(request()).status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
    }

    @Test void deregisteredProducerReadsNothingAndKeepsUnavailable() {
        AtomicInteger calls=new AtomicInteger();
        var source=port((a,b,c,d)->{calls.incrementAndGet();return List.of();});
        when(directory.systemKeyForProducer(NativeToolSourcePreview.PRODUCER)).thenReturn(Optional.empty());
        assertThat(source.preview(request()).status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(calls).hasValue(0);
    }
}
