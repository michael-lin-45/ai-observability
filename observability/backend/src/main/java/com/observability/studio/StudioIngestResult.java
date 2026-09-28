package com.observability.studio;

public record StudioIngestResult(int projected, int filteredByMode, int quarantined,
                                 boolean schemaDrift, String reason, long highWatermark) { }
