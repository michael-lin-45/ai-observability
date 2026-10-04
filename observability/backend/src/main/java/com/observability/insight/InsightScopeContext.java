package com.observability.insight;

import java.util.List;

import com.observability.security.CurrentUserPrincipal;
import com.observability.security.ScopedReadResponse;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeService;

/**
 * 服务端计算的洞察范围上下文（B1-R03）。
 *
 * <p>三个来源全部是服务端真值，客户端参数只能收窄（{@link SystemQueryScope}）：</p>
 * <ul>
 *   <li>{@code appliedSystems} —— 本次查询实际触达的系统（排序去重）；</li>
 *   <li>{@code scopeFingerprint} —— applied 集合 canonical JSON 的 SHA-256，进缓存键；</li>
 *   <li>{@code authorizationVersion} —— 授权全集（未收窄）的修订号，授权一变（撤销/扩授）
 *       旧快照与旧缓存即结构性失效，不靠人工清理。</li>
 * </ul>
 *
 * <p>该上下文随快照信封返回、写入 insight_finding_audit，并参与缓存键；
 * 任何客户端 body 字段都不得覆盖它。</p>
 */
public record InsightScopeContext(
        List<String> appliedSystems,
        String scopeKind,
        String scopeFingerprint,
        String authorizationVersion) {

    public static final String KIND_AUTHORIZED_SET = "AUTHORIZED_SET";
    public static final String KIND_SYSTEM = "SYSTEM";

    public InsightScopeContext {
        appliedSystems = List.copyOf(appliedSystems == null ? List.of() : appliedSystems);
    }

    /** 从收窄后的可读集合 + 授权修订号构建；指纹与修订号由服务端计算。 */
    public static InsightScopeContext of(List<String> readableSystems, String authorizationRevision) {
        List<String> applied = readableSystems == null
                ? List.of()
                : readableSystems.stream().sorted().distinct().toList();
        String kind = applied.size() == 1 ? KIND_SYSTEM : KIND_AUTHORIZED_SET;
        if (applied.isEmpty()) {
            kind = KIND_AUTHORIZED_SET;
        }
        return new InsightScopeContext(
                applied,
                kind,
                com.observability.security.SystemScopeService.revisionOf(applied),
                authorizationRevision == null ? "" : authorizationRevision);
    }

    /** 缓存键/缓存诊断使用的范围段：指纹 + 授权版本。 */
    public String scopeSegment() {
        return scopeFingerprint + "@" + authorizationVersion;
    }

    /** 快照/缓存条目是否属于同一范围（同指纹且同授权版本）。 */
    public boolean matches(String otherFingerprint, String otherAuthorizationVersion) {
        return scopeFingerprint != null
                && scopeFingerprint.equals(otherFingerprint)
                && authorizationVersion != null
                && authorizationVersion.equals(otherAuthorizationVersion == null ? "" : otherAuthorizationVersion);
    }

    /** 单域场景下的系统键；集合场景必须为 null，不得冒充单域身份。 */
    public String singleSystemKey() {
        return appliedSystems.size() == 1 ? appliedSystems.get(0) : null;
    }

    /**
     * 控制器统一入口：从认证主体解析收窄范围 + 授权全集修订号（B1-R03）。
     *
     * <p>零 scope 由 {@link ScopedReadResponse#scope} 抛 {@code AccessDeniedException}
     * （穿透到 filter 链 → 403 + 安全审计）；调用方不得在 try 块内吞掉它。</p>
     */
    public static InsightScopeContext resolve(
            SystemScopeService systemScopeService,
            String systemKey,
            CurrentUserPrincipal principal) {
        SystemQueryScope scope = ScopedReadResponse.scope(systemScopeService, systemKey, principal);
        String revision = systemScopeService.snapshot(principal).systemScopeRevision();
        return InsightScopeContext.of(scope.readableSystemKeys(), revision);
    }
}
