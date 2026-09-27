package com.observability.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Prints the deployment gaps that code alone cannot close.
 *
 * <p>These are release preconditions from 总体方案 §8/§9.4 and 详细设计 §10 (TLS, ingest credential,
 * operations credential, trusted proxy). They are warnings rather than a startup abort because the
 * approved baseline (AUTH-006) still runs on plain HTTP behind a same-host proxy: refusing to boot
 * would break the demo stack without making anything safer. Nothing here logs a value.
 */
@Component
public class SecurityDeploymentGuard {

    private static final Logger log = LoggerFactory.getLogger(SecurityDeploymentGuard.class);

    private final boolean sessionCookieSecure;
    private final String ingestToken;
    private final String operationsUsername;
    private final String operationsPassword;
    private final String trustedProxies;

    public SecurityDeploymentGuard(
            @Value("${server.servlet.session.cookie.secure:false}") boolean sessionCookieSecure,
            @Value("${OBS_INGEST_TOKEN:}") String ingestToken,
            @Value("${management.security.username:}") String operationsUsername,
            @Value("${management.security.password:}") String operationsPassword,
            @Value("${app.security.trusted-proxies:}") String trustedProxies) {
        this.sessionCookieSecure = sessionCookieSecure;
        this.ingestToken = ingestToken == null ? "" : ingestToken;
        this.operationsUsername = operationsUsername == null ? "" : operationsUsername;
        this.operationsPassword = operationsPassword == null ? "" : operationsPassword;
        this.trustedProxies = trustedProxies == null ? "" : trustedProxies;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void reportReadiness() {
        List<String> gaps = new ArrayList<>();
        if (!sessionCookieSecure) {
            gaps.add("会话 Cookie 未设 Secure（OBS_SESSION_COOKIE_SECURE=false）：仅可在 HTTPS 反代后上线");
        }
        if (ingestToken.isBlank()) {
            gaps.add("OBS_INGEST_TOKEN 未配置：OTLP / session 事件采集已失败关闭，遥测会静默断流");
        }
        if (operationsUsername.isBlank() || operationsPassword.isBlank()) {
            gaps.add("OBS_ACTUATOR_USERNAME/PASSWORD 未配置：9092 上除总体 health 外的端点全部不可用");
        }
        if (trustedProxies.isBlank()) {
            gaps.add("app.security.trusted-proxies 为空：审计 client_ip 与限流身份将退化为代理地址");
        }
        if (gaps.isEmpty()) {
            log.info("[security] 部署前置检查通过：TLS/Cookie Secure、采集凭据、运维凭据、可信代理均已就位");
            return;
        }
        log.warn("[security] 公网上线前置项未闭环（{} 项），逐项见下方；这些项不由代码判定，需部署方确认：", gaps.size());
        gaps.forEach(gap -> log.warn("[security]   - {}", gap));
    }
}
