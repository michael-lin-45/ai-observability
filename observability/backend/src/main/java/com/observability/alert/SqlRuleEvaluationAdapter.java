package com.observability.alert;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricQueryPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Alert evaluation over SQL/信创 authoritative metric facts. */
@Component
public class SqlRuleEvaluationAdapter implements RuleEvaluationPort {

    private final BackendMetricCatalog catalog;
    private final MetricQueryPort queryPort;

    public SqlRuleEvaluationAdapter(
            BackendMetricCatalog catalog,
            @Qualifier("sqlMetricQueryAdapter") MetricQueryPort queryPort) {
        this.catalog = catalog;
        this.queryPort = queryPort;
    }

    @Override
    public RuleEvaluationResult evaluate(AlertRuleDefinition rule, Instant at) {
        return MetricRuleEvaluationSupport.evaluate(catalog, queryPort, rule, at, "sql");
    }
}
