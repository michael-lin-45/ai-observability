package com.observability.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceDetailVO;
import com.observability.dto.TraceListVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class TraceDetailStatusConsistencyTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final TraceQueryService service = new TraceQueryService(mock(SpanRepository.class),
            mock(SessionRepository.class), mock(SessionTurnRepository.class), mock(RedisMetricsService.class), mapper);

    private SpanEntity span(String id, String parent, String kind, String status, long start, long duration, String attrs) {
        var span = new SpanEntity();
        span.setTraceId("status-case"); span.setSpanId(id); span.setParentSpanId(parent);
        span.setKind(kind); span.setOperationName(id); span.setStatusCode(status);
        span.setStartTime(Instant.ofEpochMilli(start)); span.setEndTime(Instant.ofEpochMilli(start + duration));
        span.setDurationMs(duration); span.setAttributes(attrs == null ? "{}" : attrs);
        return span;
    }

    private TraceDetailVO assertStatus(List<SpanEntity> spans, String expected) throws Exception {
        // List projection intentionally excludes non-business traces. Give the
        // synthetic policy cases a router without changing the actual capture.
        if (spans.stream().noneMatch(s -> "L0-DomainRouter".equals(s.getOperationName()))) {
            var root = spans.stream().filter(s -> s.getParentSpanId() == null).findFirst().orElseThrow();
            var routed = new ArrayList<>(spans);
            routed.add(span("L0-DomainRouter", root.getSpanId(), "INTERNAL", "UNSET",
                    root.getStartTime().toEpochMilli() + 1, 1, "{\"intent\":\"BILL\"}"));
            spans = routed;
        }
        Method detailMethod = TraceQueryService.class.getDeclaredMethod("assembleTraceDetail", String.class, List.class);
        detailMethod.setAccessible(true);
        var detail = (TraceDetailVO) detailMethod.invoke(service, "status-case", spans);
        Method listMethod = TraceQueryService.class.getDeclaredMethod("buildTraceListVOFromSpans", List.class);
        listMethod.setAccessible(true);
        var list = (TraceListVO) listMethod.invoke(service, spans);
        assertEquals(expected, detail.getStatusCode());
        assertEquals(list.getStatusCode(), detail.getStatusCode(), "list and detail share the existing policy");
        assertEquals(switch (expected) {
            case "ERROR" -> "🔴异常";
            case "OK" -> "🟢正常";
            case "UNSET" -> "未知";
            default -> throw new AssertionError(expected);
        }, detail.getStatus());
        return detail;
    }

    @Test void actualRootErrorMustNotBecomeOkFromFirstUnsetRouterOrRagHttp200() throws Exception {
        JsonNode source;
        try (var in = getClass().getResourceAsStream("/trace-failed-status/actual-failed-routing-status.json")) {
            assertNotNull(in); source = mapper.readTree(in);
        }
        assertEquals("8ed643d07f2ba0028d5abf72cf0b6d0c", source.path("traceId").asText());
        assertEquals("OK", source.path("originalHeader").path("statusCode").asText(), "preserve original failed projection");
        var spans = new ArrayList<SpanEntity>();
        int order = 0;
        for (var row : source.path("spans")) {
            var item = span(row.path("spanId").asText(), row.path("parentSpanId").isNull() ? null : row.path("parentSpanId").asText(),
                    row.path("spanKind").asText(), row.path("statusCode").asText(), 1_000_000L + order++, row.path("durationMs").asLong(), mapper.writeValueAsString(row.path("attributes")));
            item.setOperationName(row.path("operationName").asText()); spans.add(item);
        }
        assertEquals("L0-DomainRouter", spans.get(0).getOperationName());
        assertEquals("UNSET", spans.get(0).getStatusCode());
        var root = spans.stream().filter(s -> s.getParentSpanId() == null).findFirst().orElseThrow();
        assertEquals("workflow.input", root.getOperationName()); assertEquals("ERROR", root.getStatusCode());
        assertEquals(61742L, root.getDurationMs());
        var detail = assertStatus(spans, "ERROR");
        String output = System.getProperty("trace.status.replay.output");
        if (output != null) {
            mapper.writerWithDefaultPrettyPrinter().writeValue(java.nio.file.Path.of(output).toFile(), java.util.Map.of(
                    "scope", "EXISTING_FILTERED_STATUS_FIXTURE_PRODUCTION_PROJECTION_NOT_RUNTIME_HTTP_OR_PAGE",
                    "traceId", source.path("traceId").asText(), "originalStatusCode", source.path("originalHeader").path("statusCode").asText(),
                    "projectedStatusCode", detail.getStatusCode(), "projectedStatus", detail.getStatus(),
                    "rootSpanId", root.getSpanId(), "rootStatusCode", root.getStatusCode(),
                    "firstSpanStatusCode", spans.get(0).getStatusCode()));
        }
        assertEquals("UNSET", spans.get(0).getStatusCode(), "projection does not rewrite raw spans");
        assertEquals("ERROR", root.getStatusCode());
    }

    @Test void rootErrorWinsEvenWhenLaterClientAttemptSucceeds() throws Exception {
        var root = span("root", null, "SERVER", "ERROR", 1000, 1000, "{\"http.response.status_code\":\"200\"}");
        var failed = span("request", "root", "CLIENT", "ERROR", 1010, 50, null);
        var retry = span("request", "root", "CLIENT", "UNSET", 1100, 50, "{\"http.response.status_code\":\"200\"}");
        retry.setSpanId("retry");
        assertStatus(List.of(failed, root, retry), "ERROR");
    }

    @Test void recoveredClientAttemptDoesNotMakeSuccessfulTraceFail() throws Exception {
        var root = span("root", null, "SERVER", "UNSET", 1000, 1000, "{\"http.response.status_code\":\"200\"}");
        var failed = span("request", "root", "CLIENT", "ERROR", 1010, 50, null);
        var retry = span("request", "root", "CLIENT", "UNSET", 1100, 50, "{\"http.response.status_code\":\"200\"}");
        retry.setSpanId("retry");
        assertStatus(List.of(failed, root, retry), "OK");
        assertEquals("ERROR", failed.getStatusCode());
    }

    @Test void businessFailureAttributeAloneDoesNotAssertTechnicalError() throws Exception {
        assertStatus(List.of(span("root", null, "SERVER", "UNSET", 1000, 1000,
                "{\"http.response.status_code\":\"200\",\"workflow.status\":\"FAILED\"}")), "OK");
    }

    @Test void graphFailureWithoutTechnicalEvidenceRemainsUnknown() throws Exception {
        assertStatus(List.of(span("root", null, "SERVER", "UNSET", 1000, 1000, null),
                span("graph.run", "root", "INTERNAL", "UNSET", 1010, 500, "{\"graph.outcome\":\"FAILED\"}")), "UNSET");
    }

    @Test void graphFailureDoesNotOverrideConfirmedHttpSuccess() throws Exception {
        assertStatus(List.of(span("root", null, "SERVER", "UNSET", 1000, 1000,
                "{\"http.response.status_code\":\"200\"}"),
                span("graph.run", "root", "INTERNAL", "UNSET", 1010, 500, "{\"graph.outcome\":\"FAILED\"}")), "OK");
    }

    @Test void rootHttpFailureStillWinsOverSuccessfulFirstRouter() throws Exception {
        assertStatus(List.of(span("L0-DomainRouter", "root", "INTERNAL", "OK", 1010, 20, null),
                span("root", null, "SERVER", "UNSET", 1000, 1000, "{\"http.response.status_code\":\"503\"}")), "ERROR");
    }

    @Test void unrecoveredTechnicalErrorRetainsExistingListPolicy() throws Exception {
        assertStatus(List.of(span("root", null, "SERVER", "UNSET", 1000, 1000, "{\"http.response.status_code\":\"200\"}"),
                span("model", "root", "INTERNAL", "ERROR", 1010, 500, null)), "ERROR");
    }
}
