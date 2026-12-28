package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.SpanNodeVO;
import com.observability.dto.TraceDetailVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TraceForestPreservationTest {
    private final SpanRepository spans = mock(SpanRepository.class);
    private final TraceQueryService service = new TraceQueryService(spans,
            mock(SessionRepository.class), mock(SessionTurnRepository.class), mock(RedisMetricsService.class), new ObjectMapper());

    private SpanEntity span(String id, String parent) {
        SpanEntity s = new SpanEntity(); s.setSpanId(id); s.setParentSpanId(parent);
        s.setOperationName("opaque " + id); s.setAttributes("{}"); s.setDurationMs(17L);
        s.setStartTime(Instant.parse("2026-11-10T00:00:00Z"));
        s.setEndTime(s.getStartTime().plusMillis(17));
        return s;
    }
    private TraceDetailVO detail(SpanEntity... input) {
        when(spans.findByTraceIdOrderByStartTimeAsc("trace-forest")).thenReturn(List.of(input));
        return service.getTraceDetail("trace-forest");
    }
    private List<SpanNodeVO> forest(SpanEntity... input) {
        return detail(input).getSpanTree();
    }
    private List<String> ids(List<SpanNodeVO> nodes) {
        List<String> result = new ArrayList<>();
        for (SpanNodeVO node : nodes) { result.add(node.getSpanId()); result.addAll(ids(node.getChildren())); }
        return result;
    }
    @Test void allMissingParentSiblingsRemainIndependentRootsWithRawParentIntact() throws Exception {
        var tree = forest(span("a", "absent"), span("b", "absent"));
        assertThat(tree).extracting(SpanNodeVO::getSpanId).containsExactly("a", "b");
        assertThat(tree).allSatisfy(n -> { assertThat(n.getParentSpanId()).isEqualTo("absent");
            assertThat(n.getOrphanReason()).isEqualTo("PARENT_SPAN_MISSING");
            assertThat(n.getDurationMs()).isEqualTo(17L); assertThat(n.getChildren()).isEmpty(); });
    }
    @Test void normalTreeDoesNotHideAnOrphanOrItsRealDescendant() throws Exception {
        var tree = forest(span("root", null), span("child", "root"), span("orphan", "missing"), span("leaf", "orphan"));
        assertThat(tree).extracting(SpanNodeVO::getSpanId).containsExactly("root", "orphan");
        assertThat(ids(tree)).containsExactly("root", "child", "orphan", "leaf");
        assertThat(tree.get(1).getChildren()).extracting(SpanNodeVO::getSpanId).containsExactly("leaf");
    }
    @Test void allZeroParentIsARootEvenAlongsideAnExplicitRoot() throws Exception {
        var tree = forest(span("explicit", null), span("zero", "0000000000000000"), span("child", "zero"));
        assertThat(tree).extracting(SpanNodeVO::getSpanId).containsExactly("explicit", "zero");
        assertThat(ids(tree)).containsExactly("explicit", "zero", "child");
        assertThat(tree.get(1).getParentSpanId()).isEqualTo("0000000000000000");
        assertThat(tree.get(1).getOrphanReason()).isNull();
    }
    @Test void disconnectedCyclesAndSelfCycleTerminateWithoutDroppingOrDuplicatingSpans() throws Exception {
        var tree = forest(span("root", null), span("a", "b"), span("b", "a"), span("self", "self"));
        assertThat(ids(tree)).containsExactly("root", "a", "b", "self");
        assertThat(tree.get(1).getParentSpanId()).isEqualTo("b");
        assertThat(tree.get(1).getChildren().get(0).getParentSpanId()).isEqualTo("a");
        assertThat(tree.get(2).getParentSpanId()).isEqualTo("self");
        assertThat(tree).extracting(SpanNodeVO::getOrphanReason).containsOnlyNulls();
    }

    @Test void projectedOutParentIsDistinctFromMissingObservedParent() {
        var http = span("http", null);
        http.setKind("SERVER");
        var filtered = span("filtered", "http");
        var l0 = span("l0", "http");
        l0.setOperationName("L0:model");
        var presentParent = span("present-parent", "filtered");
        presentParent.setOperationName("tool.lookup");
        var missingParent = span("missing-parent", "unobserved");
        missingParent.setOperationName("tool.search");
        var detail = detail(http, filtered, l0, presentParent, missingParent);

        assertThat(ids(detail.getSpanTree())).doesNotContain("filtered").contains("present-parent", "missing-parent");
        assertThat(detail.getMissingParentCount()).isEqualTo(1);
        assertThat(detail.getTelemetryCompleteness()).isEqualTo("PARTIAL");
        assertThat(detail.getCollectedSpans()).filteredOn(node -> node.getOrphanReason() != null)
                .extracting(SpanNodeVO::getSpanId).containsExactly("missing-parent");
        assertThat(detail.getWaterfallSpans()).anySatisfy(row -> {
            var fields = (java.util.Map<?, ?>) row;
            assertThat(fields.get("spanId")).isEqualTo("present-parent");
            assertThat(fields.get("parentSpanId")).isEqualTo("filtered");
            assertThat(fields.get("orphanReason")).isNull();
        }).anySatisfy(row -> {
            var fields = (java.util.Map<?, ?>) row;
            assertThat(fields.get("spanId")).isEqualTo("missing-parent");
            assertThat(fields.get("parentSpanId")).isEqualTo("unobserved");
            assertThat(fields.get("orphanReason")).isEqualTo("PARENT_SPAN_MISSING");
        });
    }
}
