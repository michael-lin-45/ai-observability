package com.observability.lifecycle.spi;

import java.util.Optional;

/** Parses a transport payload into safe terminal evidence; it does not decide business success. */
@FunctionalInterface
public interface TerminalOutcomeAdapter<P> {
    Optional<TerminalSignal> adapt(P transportPayload);
}
