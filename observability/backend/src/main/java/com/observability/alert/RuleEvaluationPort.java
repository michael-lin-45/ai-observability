package com.observability.alert;

import java.time.Instant;

/** Replaceable evaluation boundary for Prometheus hot-query and SQL authoritative-query paths. */
@FunctionalInterface
public interface RuleEvaluationPort {
    RuleEvaluationResult evaluate(AlertRuleDefinition rule, Instant at);
}
