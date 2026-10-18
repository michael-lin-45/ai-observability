package com.observability.openjiuwen;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.service.OtlpParserService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** JSON must share the protobuf count boundary, before normalization or persistence. */
class NormalizedOtlpIngestBoundaryTest {
    final ObjectMapper mapper = new ObjectMapper();
    final OpenJiuwenEnvelopeNormalizer normalizer = mock(OpenJiuwenEnvelopeNormalizer.class);
    final OtlpParserService parser = mock(OtlpParserService.class);
    final NormalizedOtlpIngest ingest = new NormalizedOtlpIngest(normalizer, mapper, parser);

    @Test void twoThousandAndOneJsonSpansRejectTheWholeRequestBeforeAnyPipelineWork() {
        var root = mapper.createObjectNode();
        var spans = root.putArray("resourceSpans").addObject().putArray("scopeSpans")
                .addObject().putArray("spans");
        for (int i=0; i<2001; i++) spans.addObject();
        assertThatThrownBy(() -> ingest.ingest("traces", root)).isInstanceOfSatisfying(
                ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode().value()).isEqualTo(413);
                    assertThat(error.getReason()).isEqualTo("OTLP_SPAN_LIMIT");
                });
        verifyNoInteractions(normalizer, parser);
    }
}
