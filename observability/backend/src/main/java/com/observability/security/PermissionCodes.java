package com.observability.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Stable permission identifiers shared by the backend authorization rules and
 * the management UI.  These values are intentionally not user-editable.
 */
public final class PermissionCodes {

    private PermissionCodes() {
    }

    public static final String OBS_DASHBOARD_READ = "OBS_DASHBOARD_READ";
    public static final String OBS_METRICS_READ = "OBS_METRICS_READ";
    public static final String OBS_SESSION_READ = "OBS_SESSION_READ";
    public static final String OBS_TRACE_READ = "OBS_TRACE_READ";
    public static final String OBS_LOG_READ = "OBS_LOG_READ";
    public static final String OBS_INSIGHT_READ = "OBS_INSIGHT_READ";
    public static final String OBS_INSIGHT_ACTION = "OBS_INSIGHT_ACTION";
    public static final String OBS_ALERT_READ = "OBS_ALERT_READ";
    public static final String OBS_ALERT_WRITE = "OBS_ALERT_WRITE";
    public static final String OBS_DISPLAY_CONFIG_READ = "OBS_DISPLAY_CONFIG_READ";
    public static final String OBS_DISPLAY_CONFIG_WRITE = "OBS_DISPLAY_CONFIG_WRITE";
    public static final String OBS_METRIC_DICT_READ = "OBS_METRIC_DICT_READ";
    public static final String OBS_METRIC_DICT_WRITE = "OBS_METRIC_DICT_WRITE";
    public static final String OBS_METRIC_DICT_PUBLISH = "OBS_METRIC_DICT_PUBLISH";
    public static final String OBS_SETTINGS_READ = "OBS_SETTINGS_READ";
    public static final String OBS_SETTINGS_WRITE = "OBS_SETTINGS_WRITE";
    public static final String OBS_PROMPT_READ = "OBS_PROMPT_READ";
    public static final String OBS_PROMPT_WRITE = "OBS_PROMPT_WRITE";
    public static final String OBS_USER_READ = "OBS_USER_READ";
    public static final String OBS_USER_WRITE = "OBS_USER_WRITE";
    public static final String OBS_ROLE_READ = "OBS_ROLE_READ";
    public static final String OBS_ROLE_WRITE = "OBS_ROLE_WRITE";
    public static final String OBS_SECURITY_AUDIT_READ = "OBS_SECURITY_AUDIT_READ";
    public static final String OBS_ADMIN_DIAGNOSTICS = "OBS_ADMIN_DIAGNOSTICS";

    public static final String OBS_TRACE_RAW_TEST_READ = "OBS_TRACE_RAW_TEST_READ";
    public static final String OBS_TRACE_RAW_TEST_MANAGE = "OBS_TRACE_RAW_TEST_MANAGE";
    public static final String OBS_DASHBOARD_TEMPLATE_PUBLISH = "OBS_DASHBOARD_TEMPLATE_PUBLISH";
    public static final String OBS_DASHBOARD_TEMPLATE_ASSIGN = "OBS_DASHBOARD_TEMPLATE_ASSIGN";

    /** The complete catalog in the persisted/UI display order. */
    public static final List<String> ORDERED = List.of(
            OBS_DASHBOARD_READ, OBS_METRICS_READ, OBS_SESSION_READ, OBS_TRACE_READ,
            OBS_LOG_READ, OBS_INSIGHT_READ, OBS_INSIGHT_ACTION,
            OBS_ALERT_READ, OBS_ALERT_WRITE,
            OBS_DISPLAY_CONFIG_READ, OBS_DISPLAY_CONFIG_WRITE,
            OBS_METRIC_DICT_READ, OBS_METRIC_DICT_WRITE, OBS_METRIC_DICT_PUBLISH,
            OBS_SETTINGS_READ, OBS_SETTINGS_WRITE,
            OBS_PROMPT_READ, OBS_PROMPT_WRITE,
            OBS_USER_READ, OBS_USER_WRITE, OBS_ROLE_READ, OBS_ROLE_WRITE,
            OBS_SECURITY_AUDIT_READ, OBS_ADMIN_DIAGNOSTICS,
            OBS_TRACE_RAW_TEST_READ, OBS_TRACE_RAW_TEST_MANAGE,
            OBS_DASHBOARD_TEMPLATE_PUBLISH, OBS_DASHBOARD_TEMPLATE_ASSIGN);

    /** Immutable membership view retained for efficient authorization checks. */
    public static final Set<String> ALL = Collections.unmodifiableSet(new LinkedHashSet<>(ORDERED));

    /** Catalog membership is distinct from automatic built-in role grants. */
    public static final Set<String> DEFAULT_BOOTSTRAP_PERMISSIONS;
    static {
        LinkedHashSet<String> defaults = new LinkedHashSet<>(ALL);
        defaults.remove(OBS_TRACE_RAW_TEST_READ);
        defaults.remove(OBS_TRACE_RAW_TEST_MANAGE);
        defaults.remove(OBS_DASHBOARD_TEMPLATE_PUBLISH);
        defaults.remove(OBS_DASHBOARD_TEMPLATE_ASSIGN);
        DEFAULT_BOOTSTRAP_PERMISSIONS = Collections.unmodifiableSet(defaults);
    }

    public static boolean isKnown(String code) {
        return code != null && ALL.contains(code);
    }
}
