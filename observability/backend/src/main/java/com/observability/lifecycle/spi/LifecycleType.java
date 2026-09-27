package com.observability.lifecycle.spi;

/** Framework-neutral operation kind emitted by an adapter. */
public enum LifecycleType {
    RUN,
    MODEL,
    TOOL,
    AGENT_HANDOFF,
    RETRY
}
