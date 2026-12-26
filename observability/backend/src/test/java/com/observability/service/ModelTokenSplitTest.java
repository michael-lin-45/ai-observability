package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.SpanEntity;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModelTokenSplitTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void requiresOneRootAndCompleteMatchingReceipt() throws Exception {
        var root = mock(SpanEntity.class);
        var child = mock(SpanEntity.class);
        when(child.getParentSpanId()).thenReturn("a");
        when(root.getAttributes()).thenReturn("{}");
        assertNull(ModelTokenSplit.read(List.of(root), mapper));
        var values = new java.util.HashMap<>(Map.of("ai.turn.control", "320", "ai.turn.business", "604",
                "ai.turn.total", "924", "ai.turn.control_calls", "1"));
        when(root.getAttributes()).thenReturn(mapper.writeValueAsString(values));
        assertEquals(320L, ModelTokenSplit.read(List.of(child, root), mapper).get("control"));
        assertNull(ModelTokenSplit.read(List.of(root, root), mapper));
        values.put("ai.turn.total","604");
        when(root.getAttributes()).thenReturn(mapper.writeValueAsString(values));
        assertNull(ModelTokenSplit.read(List.of(root), mapper));
        values.remove("ai.turn.control_calls");
        when(root.getAttributes()).thenReturn(mapper.writeValueAsString(values));
        assertNull(ModelTokenSplit.read(List.of(root), mapper));
    }
}
