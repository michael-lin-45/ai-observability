package com.observability.alert;

import com.observability.ingest.SystemDirectory;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricQueryPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Alert evaluation over governed Prometheus recording-rule output. */
@Component
public class PrometheusRuleEvaluationAdapter implements RuleEvaluationPort {

    private final BackendMetricCatalog catalog;
    private final MetricQueryPort queryPort;

    /**
     * Optional because unit tests drive the port with a stub. Without a directory the machine range
     * resolves to empty and the governed port reads nothing, so a mis-wired deployment fails closed
     * rather than evaluating every system (R-41, I-14).
     */
    @Autowired(required = false)
    private SystemDirectory systemDirectory;

    public PrometheusRuleEvaluationAdapter(
            BackendMetricCatalog catalog,
            @Qualifier("prometheusMetricQueryAdapter") MetricQueryPort queryPort) {
        this.catalog = catalog;
        this.queryPort = queryPort;
    }

    @Override
    public RuleEvaluationResult evaluate(AlertRuleDefinition rule, Instant at) {
        return MetricRuleEvaluationSupport.evaluate(
                catalog, queryPort, rule, at, "prometheus", systemDirectory);
    }

    @Override
    public RuleEvaluationResult evaluate(AlertRuleDefinition rule, String systemKey, Instant at) {
        return MetricRuleEvaluationSupport.evaluateForSystem(
                catalog, queryPort, rule, systemKey, at, "prometheus");
    }
}
