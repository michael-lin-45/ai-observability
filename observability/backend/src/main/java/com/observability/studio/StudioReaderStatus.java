package com.observability.studio;

import java.time.Instant;

/** Operational state of the opt-in Studio reader. Never contains JDBC errors or credentials. */
public record StudioReaderStatus(String state, String reason, int projected, int filteredByMode,
                                 int quarantined, long highWatermark, Instant checkedAt) {
    static StudioReaderStatus notPolled() {
        return new StudioReaderStatus("NOT_POLLED", null, 0, 0, 0, 0, null);
    }
}
