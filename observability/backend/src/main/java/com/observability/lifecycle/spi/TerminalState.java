package com.observability.lifecycle.spi;

public enum TerminalState {
    ACCEPTED,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    TIMEOUT,
    UNKNOWN_TERMINAL
}
