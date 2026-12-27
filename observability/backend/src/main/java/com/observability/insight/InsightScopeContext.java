package com.observability.insight;

import java.util.List;

import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.ScopedReadResponse;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeRequestParser;
import com.observability.security.SystemScopeService;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 服务端计算的洞察范围上下文（B1-R03 + Topic 87 §4.2/§4.3）。
 *
 * <p>包含操作码、范围选择类型、实际触达系统集合、集合指纹、授权版本、
 * 单调递增的 accessRevision/rollupRevision、scopeRevision 与 queryRevision。
 * 任何权限撤销、汇总变更或范围切换都会结构性隔离缓存与快照（B15）。</p>
 */
public record InsightScopeContext(
        List<String> appliedSystems,
        String scopeKind,
        String scopeFingerprint,
        String authorizationVersion,
        String operation,
        long accessRevision,
        long rollupRevision,
        String scopeRevision,
        String queryRevision) {

    public static final String KIND_AUTHORIZED_SET = "AUTHORIZED_SET";
    public static final String KIND_SYSTEM = "SYSTEM";
    public static final String KIND_SUBSET = "SUBSET";

    /** Backwards-compatible 4-arg constructor retained for pre-87 unit tests. */
    public InsightScopeContext(
            List<String> appliedSystems,
            String scopeKind,
            String scopeFingerprint,
            String authorizationVersion) {
        this(
                appliedSystems,
                scopeKind,
                scopeFingerprint,
                authorizationVersion,
                PermissionCodes.OBS_INSIGHT_READ,
                1L,
                1L,
                scopeFingerprint,
                "a1:r1");
    }

    public InsightScopeContext {
        appliedSystems = List.copyOf(appliedSystems == null ? List.of() : appliedSystems);
        operation = operation == null ? "" : operation;
        if (scopeRevision == null || scopeRevision.isBlank()) {
            scopeRevision = scopeFingerprint == null ? "" : scopeFingerprint;
        }
        if (queryRevision == null || queryRevision.isBlank()) {
            queryRevision = "a" + accessRevision + ":r" + rollupRevision;
        }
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
        String fingerprint = SystemScopeService.revisionOf(applied);
        return new InsightScopeContext(
                applied,
                kind,
                fingerprint,
                authorizationRevision == null ? "" : authorizationRevision,
                PermissionCodes.OBS_INSIGHT_READ,
                1L,
                1L,
                fingerprint,
                "a1:r1");
    }

    public static InsightScopeContext fromQueryScope(SystemQueryScope scope, String authorizationRevision) {
        List<String> applied = scope.readableSystemKeys();
        String fingerprint = SystemScopeService.revisionOf(applied);
        return new InsightScopeContext(
                applied,
                scope.scopeKind(),
                fingerprint,
                authorizationRevision == null ? "" : authorizationRevision,
                scope.operation(),
                scope.accessRevision(),
                scope.rollupRevision(),
                scope.effectiveScopeRevision(),
                scope.queryRevision());
    }

    /** 缓存键/缓存诊断使用的范围段：包含操作、范围类型、集合指纹、授权版本及修订号。 */
    public String scopeSegment() {
        return operation + "|" + scopeKind + "|" + scopeFingerprint + "@" + authorizationVersion
                + "|a" + accessRevision + ":r" + rollupRevision;
    }

    /** 供 InsightSnapshotCache 精确按范围失效与过滤诊断的键尾后缀。 */
    public String cacheScopeSuffix() {
        return cacheScopeSuffix(operation);
    }

    /** A refresh evicts a matching read entry without ever sharing the action snapshot with readers. */
    List<String> refreshCacheSuffixes() {
        return PermissionCodes.OBS_INSIGHT_ACTION.equals(operation)
                ? List.of(cacheScopeSuffix(), cacheScopeSuffix(PermissionCodes.OBS_INSIGHT_READ))
                : List.of(cacheScopeSuffix());
    }

    private String cacheScopeSuffix(String cacheOperation) {
        return "|" + cacheOperation + "|" + scopeKind + "|" + scopeFingerprint + "|"
                + (authorizationVersion == null ? "" : authorizationVersion)
                + "|a" + accessRevision + ":r" + rollupRevision;
    }

    /** 快照/缓存条目是否属于同一范围（同指纹且同授权版本）。 */
    public boolean matches(String otherFingerprint, String otherAuthorizationVersion) {
        return scopeFingerprint != null
                && scopeFingerprint.equals(otherFingerprint)
                && authorizationVersion != null
                && authorizationVersion.equals(otherAuthorizationVersion == null ? "" : otherAuthorizationVersion);
    }

    /** 完整范围校验：核对指纹、授权版本、accessRevision、rollupRevision 与 scopeKind。 */
    public boolean matches(InsightSnapshot snapshot) {
        if (snapshot == null) {
            return false;
        }
        return matches(snapshot.scopeFingerprint(), snapshot.authorizationVersion())
                && accessRevision == snapshot.accessRevision()
                && rollupRevision == snapshot.rollupRevision()
                && (scopeKind == null || scopeKind.equals(snapshot.scopeKind()));
    }

    /** 单域场景下的系统键；集合场景必须为 null，不得冒充单域身份。 */
    public String singleSystemKey() {
        return appliedSystems.size() == 1 ? appliedSystems.get(0) : null;
    }

    /**
     * Legacy controller entry retained for direct Java callers without HttpServletRequest.
     */
    public static InsightScopeContext resolve(
            SystemScopeService systemScopeService,
            String systemKey,
            CurrentUserPrincipal principal) {
        return resolve(systemScopeService, systemKey, PermissionCodes.OBS_INSIGHT_READ, principal, null);
    }

    /**
     * Multi-system operation-aware controller entry (Topic 87 §4.1/§4.2, B15).
     */
    public static InsightScopeContext resolve(
            SystemScopeService systemScopeService,
            HttpServletRequest httpRequest,
            String permissionCode,
            CurrentUserPrincipal principal) {
        SystemScopeRequestParser.ParsedScopeRequest parsed = SystemScopeRequestParser.parseGetRequest(httpRequest);
        SystemQueryScope scope = ScopedReadResponse.scope(
                systemScopeService, parsed, permissionCode, principal, httpRequest);
        String revision = systemScopeService.snapshot(principal).systemScopeRevision();
        return fromQueryScope(scope, revision);
    }

    public static InsightScopeContext resolve(
            SystemScopeService systemScopeService,
            String systemKey,
            String permissionCode,
            CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        SystemScopeRequestParser.ParsedScopeRequest parsed = httpRequest != null
                ? SystemScopeRequestParser.parseGetRequest(httpRequest)
                : SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        SystemQueryScope scope = ScopedReadResponse.scope(
                systemScopeService, parsed, permissionCode, principal, httpRequest);
        String revision = systemScopeService.snapshot(principal).systemScopeRevision();
        return fromQueryScope(scope, revision);
    }
}
