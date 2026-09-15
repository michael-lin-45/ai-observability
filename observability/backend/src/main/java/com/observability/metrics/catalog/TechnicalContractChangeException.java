package com.observability.metrics.catalog;

public class TechnicalContractChangeException extends RuntimeException {

    private final MetricCatalogReleaseGate.ReleaseCheck releaseCheck;

    public TechnicalContractChangeException(MetricCatalogReleaseGate.ReleaseCheck releaseCheck) {
        super("TECHNICAL_CONTRACT_REQUIRES_DEPLOYMENT: " + releaseCheck.message());
        this.releaseCheck = releaseCheck;
    }

    public MetricCatalogReleaseGate.ReleaseCheck releaseCheck() {
        return releaseCheck;
    }
}
