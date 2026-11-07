package com.observability.metrics;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Explicit opt-in only, independently of the query cache and catalog version. */
@Component
@ConditionalOnProperty(name="observability.metrics.run005-range-summary-v1-enabled",
        havingValue="true", matchIfMissing=false)
public final class Run005RangeSummaryV1 { }
