package com.observability.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.observability.metrics.MetricDataStatus;

import java.time.Instant;

public record AlertRuleSystemStateView(@JsonIgnore Long ruleId, String systemKey, Double currentValue,
                                       MetricDataStatus dataSourceStatus, Instant lastEvaluatedAt,
                                       String activeEventStatus) {
}
