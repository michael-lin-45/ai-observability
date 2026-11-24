package com.observability.controller;

import com.observability.openjiuwen.NormalizedOtlpIngest;
import com.observability.openjiuwen.OtlpProtobufDecoder;
import com.observability.openjiuwen.OtlpProtobufIngest;
import com.observability.metrics.MetricRejectionLedger;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.rpc.Status;
import com.observability.security.IngestTokenFilter;
import com.observability.security.JsonSecurityResponseWriter;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceResponse;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** HTTP codec boundary; downstream persistence is covered separately against owned SQL. */
class OtlpProtobufReceiverTest {
    MockMvc mvc;
    NormalizedOtlpIngest ingest;

    @BeforeEach void setup() {
        ingest = mock(NormalizedOtlpIngest.class);
        when(ingest.ingest(anyString(), any(), isNull())).thenAnswer(call -> Map.of("parsed",
                switch ((String) call.getArgument(0)) { case "logs" -> 1; case "metrics" -> 4; default -> 2; },
                "accepted", switch ((String) call.getArgument(0)) { case "logs" -> 1; case "metrics" -> 4; default -> 2; },
                "quarantined", 0));
        var protobuf = new OtlpProtobufIngest(new OtlpProtobufDecoder(new ObjectMapper()), ingest,
                MetricRejectionLedger.memoryOnly());
        mvc = MockMvcBuilders.standaloneSetup(new OtlpV1Receiver(ingest, protobuf),
                new OTLPReceiverController(ingest, protobuf)).build();
    }

    @ParameterizedTest
    @CsvSource({"/v1,traces", "/api/v1,traces", "/v1,logs", "/api/v1,logs", "/v1,metrics", "/api/v1,metrics"})
    void sixAliasesReturnAnOfficialExporterDecodableResponse(String prefix, String signal) throws Exception {
        byte[] input = Files.readAllBytes(Path.of("../../test/observability/fixtures/otlp-dual/" + signal + ".otlp.pb"));
        byte[] response = mvc.perform(post(prefix + "/" + signal)
                .contentType("application/x-protobuf").content(input))
                .andExpect(status().isOk()).andExpect(content().contentType("application/x-protobuf"))
                .andReturn().getResponse().getContentAsByteArray();
        switch (signal) {
            case "traces" -> assertThat(ExportTraceServiceResponse.parseFrom(response).hasPartialSuccess()).isFalse();
            case "logs" -> assertThat(ExportLogsServiceResponse.parseFrom(response).hasPartialSuccess()).isFalse();
            case "metrics" -> assertThat(ExportMetricsServiceResponse.parseFrom(response).hasPartialSuccess()).isFalse();
        }
    }

    @Test void malformedWireReturns400BeforeAnyBusinessWrite() throws Exception {
        byte[] error = mvc.perform(post("/v1/traces").contentType("application/x-protobuf")
                .content(new byte[]{0x0a, 0x7f, 0x01})).andExpect(status().isBadRequest())
                .andExpect(content().contentType("application/x-protobuf"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(Status.parseFrom(error).getMessage()).isEqualTo("INVALID_OTLP_PROTOBUF");
        verifyNoInteractions(ingest);
    }

    @Test void unexpectedPipelineFailureIsNotAFalseSuccessfulExportOrJsonWrapper() throws Exception {
        when(ingest.ingest(anyString(), any(), isNull())).thenThrow(new IllegalStateException("must not expose source details"));
        byte[] input = Files.readAllBytes(Path.of("../../test/observability/fixtures/otlp-dual/traces.otlp.pb"));
        byte[] error = mvc.perform(post("/v1/traces").contentType("application/x-protobuf").content(input))
                .andExpect(status().isInternalServerError()).andExpect(content().contentType("application/x-protobuf"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(Status.parseFrom(error).getMessage()).isEqualTo("OTLP_INGEST_FAILED");
    }

    @Test void binaryUnauthorizedRequestStillRequiresMachineIdentityAndReturnsProtocolStatus() throws Exception {
        var transport = new OtlpProtobufIngest(new OtlpProtobufDecoder(new ObjectMapper()), ingest,
                MetricRejectionLedger.memoryOnly());
        var secured = MockMvcBuilders.standaloneSetup(new OtlpV1Receiver(ingest, transport))
                .addFilters(new IngestTokenFilter(java.util.UUID.randomUUID().toString(),
                        new JsonSecurityResponseWriter(new ObjectMapper()))).build();
        byte[] error = secured.perform(post("/v1/traces").contentType("application/x-protobuf")
                .content(new byte[0])).andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/x-protobuf"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(Status.parseFrom(error).getMessage()).isEqualTo("AUTH_REQUIRED");
        verifyNoInteractions(ingest);
    }

    @Test void jsonCompatibilityStillReturnsTheExistingWrapper() throws Exception {
        mvc.perform(post("/v1/traces").contentType("application/json").content("{\"resourceSpans\":[]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.parsed").value(2));
    }

    @Test void binaryUnauthorizedWithContextPathStillReturnsProtocolStatus() throws Exception {
        var secured = MockMvcBuilders.standaloneSetup(new OtlpV1Receiver(ingest,
                new OtlpProtobufIngest(new OtlpProtobufDecoder(new ObjectMapper()), ingest, MetricRejectionLedger.memoryOnly())))
                .addFilters(new IngestTokenFilter(java.util.UUID.randomUUID().toString(),
                        new JsonSecurityResponseWriter(new ObjectMapper()))).build();
        byte[] error = secured.perform(post("/obs/v1/traces").contextPath("/obs")
                .contentType("application/x-protobuf").content(new byte[0])).andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/x-protobuf"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(Status.parseFrom(error).getMessage()).isEqualTo("AUTH_REQUIRED");
    }

    @ParameterizedTest @CsvSource({"traces,2", "logs,1", "metrics,4"})
    void rejectedItemsReturnOfficialPartialSuccessInsteadOfAnEmptySuccess(String signal, long expected) throws Exception {
        when(ingest.ingest(anyString(), any(), isNull())).thenReturn(Map.of("parsed", 0, "accepted", 0, "quarantined", expected));
        byte[] input = Files.readAllBytes(Path.of("../../test/observability/fixtures/otlp-dual/"+signal+".otlp.pb"));
        byte[] response = mvc.perform(post("/v1/"+signal).contentType("application/x-protobuf").content(input))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        long rejected = switch (signal) {
            case "traces" -> ExportTraceServiceResponse.parseFrom(response).getPartialSuccess().getRejectedSpans();
            case "logs" -> ExportLogsServiceResponse.parseFrom(response).getPartialSuccess().getRejectedLogRecords();
            default -> ExportMetricsServiceResponse.parseFrom(response).getPartialSuccess().getRejectedDataPoints();
        };
        assertThat(rejected).isEqualTo(expected);
    }
}
