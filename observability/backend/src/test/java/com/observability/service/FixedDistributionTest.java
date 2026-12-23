package com.observability.service;

import com.observability.dto.OtlpMetricPayload.HistogramDataPoint;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class FixedDistributionTest {
    @Test void rejectsBrokenDistributionsBeforeProjection() {
        var p = new HistogramDataPoint();
        p.setCount("1");
        p.setSum(1000);
        p.setExplicitBounds(List.of(1000d));
        p.setBucketCounts(List.of(1L,0L));
        OtlpParserService.validateDistribution(p,1);
        for (var counts : List.of(List.of(5L,0L),List.of(-1L,2L),List.of(0L,0L),List.of(1L))) {
            p.setBucketCounts(counts);
            assertThatThrownBy(() -> OtlpParserService.validateDistribution(p,1))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("INVALID_BUCKET");
        }
        p.setBucketCounts(List.of(1L,0L,0L));
        for (double bound : new double[]{1,0,Double.NaN,Double.POSITIVE_INFINITY}) {
            p.setExplicitBounds(List.of(1d,bound));
            assertThatThrownBy(() -> OtlpParserService.validateDistribution(p,1)).hasMessage("INVALID_BUCKET_BOUND");
        }
        p.setExplicitBounds(List.of(1d,2d));
        p.setSum(Double.NaN);
        assertThatThrownBy(() -> OtlpParserService.validateDistribution(p,1)).hasMessage("INVALID_HISTOGRAM_VALUE");
    }
}
