package com.observability.lifecycle.spi;

/** Lifecycle phase; recovery is distinct from terminal success. */
public enum LifecyclePhase {
    STARTED,
    COMPLETED,
    FAILED,
    RECOVERED,
    EXHAUSTED
}
