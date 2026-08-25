package com.observability.metrics;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Narrow Prometheus HTTP API client used by the replaceable adapter. */
@FunctionalInterface
public interface PrometheusRangeClient {

    List<PrometheusSeries> queryRange(String promql, Instant from, Instant to, String step);

    record PrometheusSeries(Map<String, String> labels, List<PrometheusSample> samples) {
        public PrometheusSeries {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
            samples = samples == null ? List.of() : List.copyOf(samples);
        }
    }

    record PrometheusSample(Instant timestamp, double value) {
    }
}
