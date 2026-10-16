package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.SpanNodeVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TraceForestPreservationTest {
    private final TraceQueryService service = new TraceQueryService(mock(SpanRepository.class),
            mock(SessionRepository.class), mock(SessionTurnRepository.class), mock(RedisMetricsService.class), new ObjectMapper());

    private SpanEntity span(String id, String parent) {
        SpanEntity s = new SpanEntity(); s.setSpanId(id); s.setParentSpanId(parent);
        s.setOperationName("opaque " + id); s.setAttributes("{}"); s.setDurationMs(17L);
        return s;
    }
    @SuppressWarnings("unchecked")
    private List<SpanNodeVO> forest(SpanEntity... input) throws Exception {
        Method method = TraceQueryService.class.getDeclaredMethod("buildSpanTree", List.class);
        method.setAccessible(true);
        return (List<SpanNodeVO>) method.invoke(service, List.of(input));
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
    }
    @Test void disconnectedCyclesAndSelfCycleTerminateWithoutDroppingOrDuplicatingSpans() throws Exception {
        var tree = forest(span("root", null), span("a", "b"), span("b", "a"), span("self", "self"));
        assertThat(ids(tree)).containsExactly("root", "a", "b", "self");
        assertThat(tree.get(1).getParentSpanId()).isEqualTo("b");
        assertThat(tree.get(1).getChildren().get(0).getParentSpanId()).isEqualTo("a");
        assertThat(tree.get(2).getParentSpanId()).isEqualTo("self");
    }
}
