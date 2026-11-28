package com.observability.process;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 推理过程观测（一期 A 轨）配置。
 *
 * <p>默认关闭。开启时必须同时提供有效的 {@code profile-v1}，期限固定 7 天；
 * 其它期限或缺失/非法 profile 一律拒绝启用（部署准出按失败处理）。</p>
 */
@Component
@ConfigurationProperties(prefix = "observability.trace-process")
public class TraceProcessProperties {

    /** 新采集开关，默认 false；关闭不关闭已存数据的期限检查与通用出口剥离。 */
    private boolean enabled = false;

    /** 一期固定 7；其它值拒绝启用。 */
    private int retentionDays = 7;

    /** ProcessSourceProfileV1 原始 JSON；启用时必填。 */
    private String profileV1;
    private String p0Directory;
    private String p0AcceptanceSha256;

    /** 是否强制执行 D02 合成窗/P0 目录写准入拦截；默认 true，保持既有严格准入。 */
    private boolean requireD02Window = true;

    public String getP0Directory() { return p0Directory; }
    public void setP0Directory(String p0Directory) { this.p0Directory = p0Directory; }
    public String getP0AcceptanceSha256() { return p0AcceptanceSha256; }
    public void setP0AcceptanceSha256(String p0AcceptanceSha256) { this.p0AcceptanceSha256 = p0AcceptanceSha256; }

    public boolean isRequireD02Window() { return requireD02Window; }
    public void setRequireD02Window(boolean requireD02Window) { this.requireD02Window = requireD02Window; }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public String getProfileV1() {
        return profileV1;
    }

    public void setProfileV1(String profileV1) {
        this.profileV1 = profileV1;
    }

    @PostConstruct
    void validate() {
        if (retentionDays != 7) {
            throw new IllegalStateException(
                    "observability.trace-process.retention-days must be 7 for phase 1");
        }
        if (enabled && (profileV1 == null || profileV1.isBlank())) {
            throw new IllegalStateException(
                    "observability.trace-process.enabled=true requires observability.trace-process.profile-v1");
        }
    }
}
