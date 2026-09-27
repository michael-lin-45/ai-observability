package com.observability.lifecycle.spi;

/** Domain-owned interpretation of terminal evidence for one exact schema version. */
public interface OutcomeProfile {
    String businessDomain();

    String sourceSchemaVersion();

    TerminalOutcome toOutcome(TerminalSignal signal);
}
