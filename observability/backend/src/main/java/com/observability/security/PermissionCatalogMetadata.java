package com.observability.security;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bilingual metadata and governance flags for the fixed permission catalog (Topic 87 §7).
 * Technical codes remain immutable keys; labels and descriptions are served for UI rendering.
 */
public final class PermissionCatalogMetadata {

    public static final String GROUP_MONITOR = "MONITOR";
    public static final String GROUP_GOVERNANCE = "GOVERNANCE";
    public static final String GROUP_CONFIGURATION = "CONFIGURATION";
    public static final String GROUP_SECURITY = "SECURITY";
    public static final String GROUP_SYSTEM = "SYSTEM";

    public record Entry(
            String code,
            String group,
            String groupNameZh,
            String groupNameEn,
            String nameZh,
            String nameEn,
            String descriptionZh,
            String descriptionEn,
            boolean sensitive,
            boolean explicitOnly) {
    }

    private static final Map<String, String[]> GROUP_NAMES = Map.of(
            GROUP_MONITOR, new String[]{"监控与分析", "Monitoring"},
            GROUP_GOVERNANCE, new String[]{"监控治理", "Governance"},
            GROUP_CONFIGURATION, new String[]{"系统配置", "Configuration"},
            GROUP_SECURITY, new String[]{"账号安全", "Security"},
            GROUP_SYSTEM, new String[]{"系统管理", "System"});

    private static final Map<String, Entry> ENTRIES;

    static {
        Map<String, Entry> map = new LinkedHashMap<>();
        register(map, PermissionCodes.OBS_DASHBOARD_READ, GROUP_MONITOR,
                "查看总览大屏", "View dashboard",
                "仅已发布布局", "Published layouts only", false, false);
        register(map, PermissionCodes.OBS_METRICS_READ, GROUP_MONITOR,
                "查询指标全景", "View metrics",
                "仅授权指标数据", "Authorized data only", false, false);
        register(map, PermissionCodes.OBS_SESSION_READ, GROUP_MONITOR,
                "查看会话回放", "Replay sessions",
                "按会话归属", "Session scope", false, false);
        register(map, PermissionCodes.OBS_TRACE_READ, GROUP_MONITOR,
                "查看链路追踪", "View traces",
                "完整归属校验", "All owners required", false, false);
        register(map, PermissionCodes.OBS_LOG_READ, GROUP_MONITOR,
                "查询应用日志", "Search logs",
                "仅授权来源", "Authorized sources", false, false);
        register(map, PermissionCodes.OBS_INSIGHT_READ, GROUP_MONITOR,
                "查看分析洞察", "View insights",
                "无执行权限", "No actions", false, false);
        register(map, PermissionCodes.OBS_INSIGHT_ACTION, GROUP_MONITOR,
                "执行洞察操作", "Run insight actions",
                "再验目标", "Recheck target scope", false, false);
        register(map, PermissionCodes.OBS_ALERT_READ, GROUP_GOVERNANCE,
                "查看告警规则", "View alerts",
                "事件另验归属", "Check event scope", false, false);
        register(map, PermissionCodes.OBS_ALERT_WRITE, GROUP_GOVERNANCE,
                "管理告警规则", "Manage alerts",
                "全局规则变更需提示", "Warn on global changes", false, false);
        register(map, PermissionCodes.OBS_DISPLAY_CONFIG_READ, GROUP_GOVERNANCE,
                "查看指标展示配置", "View display settings",
                "配置不授予数据", "No data grant", false, false);
        register(map, PermissionCodes.OBS_DISPLAY_CONFIG_WRITE, GROUP_GOVERNANCE,
                "编辑指标展示配置", "Edit display settings",
                "仅限兼容默认与全景配置", "Legacy default and monitor config only", false, false);
        register(map, PermissionCodes.OBS_METRIC_DICT_READ, GROUP_GOVERNANCE,
                "查看指标字典", "View metric dictionary",
                "定义及版本", "Definitions and versions", false, false);
        register(map, PermissionCodes.OBS_METRIC_DICT_WRITE, GROUP_GOVERNANCE,
                "编辑指标字典", "Edit metric dictionary",
                "草稿", "Drafts", false, false);
        register(map, PermissionCodes.OBS_METRIC_DICT_PUBLISH, GROUP_GOVERNANCE,
                "发布指标字典", "Publish metric dictionary",
                "核对变更", "Review changes", false, false);
        register(map, PermissionCodes.OBS_SETTINGS_READ, GROUP_CONFIGURATION,
                "查看系统设置", "View settings",
                "隐去敏感值", "Secrets hidden", false, false);
        register(map, PermissionCodes.OBS_SETTINGS_WRITE, GROUP_CONFIGURATION,
                "修改系统设置", "Edit settings",
                "汇总设置不授予数据", "Rollup does not grant access", false, false);
        register(map, PermissionCodes.OBS_PROMPT_READ, GROUP_CONFIGURATION,
                "查看提示词配置", "View prompts",
                "仅配置", "Configuration only", false, false);
        register(map, PermissionCodes.OBS_PROMPT_WRITE, GROUP_CONFIGURATION,
                "编辑提示词配置", "Edit prompts",
                "变更留痕", "Changes audited", false, false);
        register(map, PermissionCodes.OBS_USER_READ, GROUP_SECURITY,
                "查看用户", "View users",
                "仅账号信息", "Account details only", false, false);
        register(map, PermissionCodes.OBS_USER_WRITE, GROUP_SECURITY,
                "管理用户", "Manage users",
                "检查可委派范围", "Check delegation", false, false);
        register(map, PermissionCodes.OBS_ROLE_READ, GROUP_SECURITY,
                "查看角色与授权", "View roles and grants",
                "仅查看来源", "Inspect grants only", false, false);
        register(map, PermissionCodes.OBS_ROLE_WRITE, GROUP_SECURITY,
                "管理角色与授权", "Manage roles and grants",
                "禁止自提权", "No self-escalation", false, false);
        register(map, PermissionCodes.OBS_SECURITY_AUDIT_READ, GROUP_SECURITY,
                "查看安全审计", "View security audit",
                "审计内容脱敏", "Redacted audit data", false, false);
        register(map, PermissionCodes.OBS_ADMIN_DIAGNOSTICS, GROUP_SYSTEM,
                "查看管理诊断", "View admin diagnostics",
                "业务证据另验授权", "Check evidence scope", false, false);
        register(map, PermissionCodes.OBS_TRACE_RAW_TEST_READ, GROUP_SYSTEM,
                "查看测试链路原文", "View raw test traces",
                "敏感，独立授权", "Sensitive, separate grant", true, true);
        register(map, PermissionCodes.OBS_TRACE_RAW_TEST_MANAGE, GROUP_SYSTEM,
                "管理测试链路原文", "Manage raw test traces",
                "受控开关和审计", "Gated and audited", true, true);
        register(map, PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH, GROUP_GOVERNANCE,
                "发布驾驶舱模板", "Publish dashboard templates",
                "显式授权，核对发布预览与回滚", "Explicit grant, review preview and rollback", false, true);
        register(map, PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN, GROUP_GOVERNANCE,
                "分配驾驶舱模板", "Assign dashboard templates",
                "显式授权，仅绑定模板不授予数据", "Explicit grant, binding does not grant data", false, true);
        ENTRIES = Collections.unmodifiableMap(map);
    }

    private PermissionCatalogMetadata() {
    }

    private static void register(Map<String, Entry> map, String code, String group,
                                 String nameZh, String nameEn,
                                 String descriptionZh, String descriptionEn,
                                 boolean sensitive, boolean explicitOnly) {
        String[] groupNames = GROUP_NAMES.getOrDefault(group, new String[]{"系统管理", "System"});
        map.put(code, new Entry(code, group, groupNames[0], groupNames[1],
                nameZh, nameEn, descriptionZh, descriptionEn, sensitive, explicitOnly));
    }

    public static Entry of(String code) {
        Entry entry = code == null ? null : ENTRIES.get(code);
        if (entry != null) {
            return entry;
        }
        String fallback = code == null ? "" : code;
        return new Entry(fallback, GROUP_SYSTEM, "系统管理", "System",
                fallback, fallback, fallback, fallback, false, false);
    }

    public static Map<String, Entry> all() {
        return ENTRIES;
    }
}
