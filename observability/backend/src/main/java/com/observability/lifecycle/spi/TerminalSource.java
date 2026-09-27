package com.observability.lifecycle.spi;

/** Transport used to obtain a terminal signal, not a success classification. */
public enum TerminalSource {
    SSE,
    WEBSOCKET,
    MQ,
    RECEIPT,
    POLLING
}
