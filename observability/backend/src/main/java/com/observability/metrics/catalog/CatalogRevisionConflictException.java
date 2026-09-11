package com.observability.metrics.catalog;

public class CatalogRevisionConflictException extends RuntimeException {
    public CatalogRevisionConflictException(long expected, long actual) {
        super("metric catalog draft revision conflict: expected " + expected + ", actual " + actual);
    }
}
