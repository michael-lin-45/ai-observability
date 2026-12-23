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

    @Test void oversizedUnsignedBucketsDoNotDiscardOtherPointsDuringEitherShapeCheck() throws Exception {
        var root = mapper.createObjectNode();
        var points = root.putArray("resourceMetrics").addObject().putArray("scopeMetrics")
                .addObject().putArray("metrics").addObject().putObject("histogram").putArray("dataPoints");
        points.addObject().putArray("bucketCounts").add("1").add(0);
        points.addObject().putArray("bucketCounts").add("18446744073709551615").add(0);
        points.addObject().putArray("bucketCounts").add(1.5).add("0");
        NormalizedOtlpIngest.isolateInvalidBucketCounts(root);
        var decoded = mapper.treeToValue(root, com.observability.dto.OtlpMetricPayload.class)
                .getResourceMetrics().get(0).getScopeMetrics().get(0).getMetrics().get(0).getHistogram().getDataPoints();
        org.assertj.core.api.Assertions.assertThat(decoded).hasSize(3);
        org.assertj.core.api.Assertions.assertThat(decoded.get(0).getBucketCounts()).containsExactly(1L, 0L);
        for (int i : new int[]{1, 2}) {
            org.assertj.core.api.Assertions.assertThat(decoded.get(i).getBucketCounts()).containsExactly(-1L, 0L);
        }
    }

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
