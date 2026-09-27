package com.observability.lifecycle.spi;

public enum PublishResult {
    ACCEPTED,
    DUPLICATE,
    RETRYABLE_REJECTION,
    PERMANENT_REJECTION
}
