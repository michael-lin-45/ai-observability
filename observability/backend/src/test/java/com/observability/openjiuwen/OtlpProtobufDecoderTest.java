package com.observability.openjiuwen;

import org.springframework.core.io.ClassPathResource;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;

import static org.assertj.core.api.Assertions.*;

class OtlpProtobufDecoderTest {
    final OtlpProtobufDecoder decoder = new OtlpProtobufDecoder(new ObjectMapper());

    @Test void preservesTraceIdsEnumsNanoPrecisionStructuredValuesAndFalseDefaults() throws Exception {
        var root = decoder.decode("traces", new ClassPathResource("fixtures/otlp-dual/traces.otlp.pb").getContentAsByteArray());
        var span = root.at("/resourceSpans/0/scopeSpans/0/spans/0");
        assertThat(span.path("traceId").asText()).isEqualTo("5eed000000000000000000000000abcd");
        assertThat(span.path("spanId").asText()).isEqualTo("0af5fc9f11aa22bb");
        assertThat(span.path("kind").isIntegralNumber()).isTrue();
        assertThat(span.path("kind").asInt()).isEqualTo(2);
        assertThat(span.path("startTimeUnixNano").asText()).isEqualTo("1760000000123456789");
        assertThat(span.at("/status/code").asInt()).isEqualTo(2);
        assertThat(span.at("/attributes/3/value/intValue").asText()).isEqualTo("-7");
        assertThat(span.at("/attributes/6/value/boolValue").isBoolean()).isTrue();
        assertThat(span.at("/attributes/6/value/boolValue").asBoolean()).isFalse();
        assertThat(span.at("/attributes/7/value/arrayValue/values/0/stringValue").asText()).isEqualTo("balance");
        assertThat(span.at("/attributes/8/value/bytesValue").asText()).isEqualTo("CP6j");
        assertThat(span.at("/links/0/traceId").asText()).isEqualTo("5eed0000000000000000000000001234");
        assertThat(span.at("/events/0/name").asText()).isEqualTo("delegate.failed");
    }

    @Test void mapsPackedHistogramAndOneofIntegersWithoutPrecisionLoss() throws Exception {
        var root = decoder.decode("metrics", new ClassPathResource("fixtures/otlp-dual/metrics.otlp.pb").getContentAsByteArray());
        var metrics = root.at("/resourceMetrics/0/scopeMetrics/0/metrics");
        var histogram = metrics.get(0).path("histogram");
        assertThat(histogram.at("/dataPoints/0/count").asText()).isEqualTo("3");
        assertThat(histogram.at("/dataPoints/0/bucketCounts").toString()).isEqualTo("[\"0\",\"1\",\"2\",\"0\"]");
        assertThat(histogram.at("/dataPoints/0/explicitBounds").toString()).isEqualTo("[100.0,500.0,1000.0]");
        assertThat(histogram.path("aggregationTemporality").asInt()).isEqualTo(1);
        assertThat(metrics.get(1).at("/sum/isMonotonic").asBoolean()).isTrue();
        assertThat(metrics.get(1).at("/sum/dataPoints/0/asInt").asText()).isEqualTo("11");
        assertThat(metrics.get(1).at("/sum/dataPoints/1/asDouble").asDouble()).isEqualTo(0.5);
        assertThat(metrics.get(1).at("/sum/dataPoints/0").has("asDouble")).isFalse();
    }

    @Test void mapsLogsSeverityIdsEventNameAndObservedTime() throws Exception {
        var root = decoder.decode("logs", new ClassPathResource("fixtures/otlp-dual/logs.otlp.pb").getContentAsByteArray());
        var log = root.at("/resourceLogs/0/scopeLogs/0/logRecords/0");
        assertThat(log.path("severityNumber").asInt()).isEqualTo(9);
        assertThat(log.path("traceId").asText()).isEqualTo("5eed000000000000000000000000abcd");
        assertThat(log.path("observedTimeUnixNano").asText()).isEqualTo("1760000000123457789");
        assertThat(log.path("eventName").asText()).isEqualTo("tool.result");
    }

    @Test void validUnknownFieldsDoNotEraseOrRejectKnownBusinessData() throws Exception {
        assertThat(decoder.decode("traces", new ClassPathResource("fixtures/otlp-dual/bad-unknown-field.bin").getContentAsByteArray()))
                .isEqualTo(decoder.decode("traces", new ClassPathResource("fixtures/otlp-dual/traces.otlp.pb").getContentAsByteArray()));
    }

    @Test void malformedLengthTruncationAndInvalidWireAllRejectWithoutPartialResult() throws Exception {
        for (byte[] bytes : new byte[][]{new ClassPathResource("fixtures/otlp-dual/bad-truncated.bin").getContentAsByteArray(),
                new byte[]{0x0a, 0x7f, 0x01}, new byte[]{0x0f}}) {
            assertThatThrownBy(() -> decoder.decode("traces", bytes)).isInstanceOf(ResponseStatusException.class)
                    .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode().value()).isEqualTo(400));
        }
    }

    @Test void rejectsByteLimitBeforeTryingToParse() {
        assertThatThrownBy(() -> decoder.decode("traces", new byte[8 * 1024 * 1024 + 1]))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode().value()).isEqualTo(413));
    }

    @Test void twoThousandSpansAcceptedButTwoThousandOneRejectsAsAWhole() throws Exception {
        var fixture = ExportTraceServiceRequest.parseFrom(new ClassPathResource("fixtures/otlp-dual/traces.otlp.pb").getContentAsByteArray());
        var span = fixture.getResourceSpans(0).getScopeSpans(0).getSpans(0);
        for (int count : new int[]{2000, 2001}) {
            byte[] body = ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder()
                    .addScopeSpans(ScopeSpans.newBuilder().addAllSpans(Collections.nCopies(count, span))))
                    .build().toByteArray();
            if (count == 2000) assertThat(decoder.decode("traces", body)
                    .at("/resourceSpans/0/scopeSpans/0/spans").size()).isEqualTo(2000);
            else assertThatThrownBy(() -> decoder.decode("traces", body))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode().value()).isEqualTo(413));
        }
    }
}
