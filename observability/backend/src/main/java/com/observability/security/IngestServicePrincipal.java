package com.observability.security;

/** Marker principal for the non-human telemetry ingestion security domain. */
public record IngestServicePrincipal(String name) {
}
