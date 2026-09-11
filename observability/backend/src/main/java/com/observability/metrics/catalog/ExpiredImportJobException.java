package com.observability.metrics.catalog;

public class ExpiredImportJobException extends RuntimeException {
    public ExpiredImportJobException(String jobId) {
        super("metric dictionary import job expired: " + jobId);
    }
}
