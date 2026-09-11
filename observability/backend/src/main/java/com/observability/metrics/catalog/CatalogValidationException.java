package com.observability.metrics.catalog;

public class CatalogValidationException extends RuntimeException {
    private final MetricCatalogValidator.CatalogValidationReport report;

    public CatalogValidationException(String message) {
        super(message);
        this.report = MetricCatalogValidator.CatalogValidationReport.single(message);
    }

    public CatalogValidationException(MetricCatalogValidator.CatalogValidationReport report) {
        super(report.errors().isEmpty() ? "metric catalog validation failed"
                : report.errors().get(0).message());
        this.report = report;
    }

    public MetricCatalogValidator.CatalogValidationReport report() {
        return report;
    }
}
