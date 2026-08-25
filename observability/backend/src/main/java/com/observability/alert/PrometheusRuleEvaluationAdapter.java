package com.observability.alert;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricQueryPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Alert evaluation over governed Prometheus recording-rule output. */
@Component
public class PrometheusRuleEvaluationAdapter implements RuleEvaluationPort {

    private final BackendMetricCatalog catalog;
    private final MetricQueryPort queryPort;

    public PrometheusRuleEvaluationAdapter(
            BackendMetricCatalog catalog,
            @Qualifier("prometheusMetricQueryAdapter") MetricQueryPort queryPort) {
        this.catalog = catalog;
        this.queryPort = queryPort;
    }

    @Override
    public RuleEvaluationResult evaluate(AlertRuleDefinition rule, Instant at) {
        return MetricRuleEvaluationSupport.evaluate(catalog, queryPort, rule, at, "prometheus");
    }
}
