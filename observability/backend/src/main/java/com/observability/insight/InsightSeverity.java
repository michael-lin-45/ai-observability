package com.observability.insight;

/**
 * 洞察严重度。确定性规则或空源一律不得升级到 {@link #HIGH}：
 * 小样本（AIINS-SNP-15）与 STALE（§4.2）都必须显式降级。
 */
public enum InsightSeverity {

    HIGH(3),
    MEDIUM(2),
    LOW(1);

    private final int rank;

    InsightSeverity(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    /** 取更轻的一档：用于「小样本 / 仅历史参考」的降级。 */
    public InsightSeverity cappedBy(InsightSeverity cap) {
        if (cap == null) {
            return this;
        }
        return rank <= cap.rank ? this : cap;
    }

    public static InsightSeverity fromThreshold(String thresholdStatus) {
        if (thresholdStatus == null) {
            return LOW;
        }
        return switch (thresholdStatus) {
            case "RISK" -> HIGH;
            case "WARN" -> MEDIUM;
            default -> LOW;
        };
    }
}
