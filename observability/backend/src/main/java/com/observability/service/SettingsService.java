package com.observability.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 系统设置服务 — 从 application.yml 读取关键配置项
 */
@Slf4j
@Service
public class SettingsService {

    private final Environment env;
    private final AtomicBoolean redactUserData;

    /**
     * AI 洞察显隐开关（系统设置页可改，内存态）。
     *
     * 语义：true = 显示「AI 洞察」入口与页面；false = 导航菜单、/insight 路由
     * 以及总览大屏上的智能诊断下钻入口一并隐藏（收口 4 处，见 DEEP-NOTES §24.6）。
     * 此参数仅在运行期生效，重启回落到 application.yml 的
     * `obs.ai-insights-enabled`。
     *
     * ★ 1215 主人裁决：该配置**默认 true** —— 服务重启后自动开启。
     * 需要关闭：`OBS_AI_INSIGHTS_ENABLED=false`，或在设置页里临时切（仅本次运行有效）。
     */
    private final AtomicBoolean aiInsightsEnabled;
    private final boolean demoMetricWindow7dEnabled;

    /**
     * Explicit per-system rollup membership overrides stored in {@code obs_rollup_policy}.
     * When a system has no explicit override yet, {@link #isIncludedInAllByDefault(String)}
     * applies the startup baseline: {@code credit-mall-lc} and {@code test.*} systems default
     * to excluded from rollup, while core demo systems ({@code jiuwenclaw}, {@code mbank-demo},
     * {@code mobile-bank-jiuwen-java}) default to included.
     */
    private static final Set<String> DEFAULT_EXCLUDED_SYSTEM_KEYS = Set.of("credit-mall-lc");
    private static final String TEST_SYSTEM_PREFIX = "test.";

    private final AtomicReference<Map<String, Boolean>> rollupPolicy = new AtomicReference<>(Map.of());
    private JdbcTemplate jdbc;
    private com.observability.security.AccessRevisionService accessRevisionService;

    @Autowired(required = false)
    public void setJdbcTemplate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    public void setAccessRevisionService(com.observability.security.AccessRevisionService accessRevisionService) {
        this.accessRevisionService = accessRevisionService;
    }

    public static boolean isIncludedInAllByDefault(String systemKey) {
        if (systemKey == null || systemKey.isBlank()) {
            return false;
        }
        String trimmed = systemKey.trim();
        return !DEFAULT_EXCLUDED_SYSTEM_KEYS.contains(trimmed) && !trimmed.startsWith(TEST_SYSTEM_PREFIX);
    }

    @PostConstruct
    void loadExcludedFromAll() {
        if (jdbc == null) {
            return;
        }
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS obs_rollup_exclusion (
                    system_key VARCHAR(64) PRIMARY KEY
                )""");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS obs_rollup_policy (
                    system_key VARCHAR(64) PRIMARY KEY,
                    included_in_all BOOLEAN NOT NULL
                )""");
        Map<String, Boolean> loaded = new LinkedHashMap<>();
        jdbc.query("SELECT system_key, included_in_all FROM obs_rollup_policy", rs -> {
            String key = rs.getString("system_key");
            if (key != null && !key.isBlank()) {
                loaded.put(key.trim(), rs.getBoolean("included_in_all"));
            }
        });
        if (loaded.isEmpty()) {
            List<String> legacyExcluded = jdbc.queryForList("SELECT system_key FROM obs_rollup_exclusion", String.class);
            for (String key : legacyExcluded) {
                if (key != null && !key.isBlank()) {
                    String trimmed = key.trim();
                    loaded.put(trimmed, false);
                    jdbc.update("INSERT INTO obs_rollup_policy (system_key, included_in_all) VALUES (?, ?)", trimmed, false);
                }
            }
        }
        rollupPolicy.set(Map.copyOf(loaded));
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS obs_display_privacy (
                    setting_key VARCHAR(64) PRIMARY KEY,
                    enabled BOOLEAN NOT NULL
                )""");
        jdbc.query("SELECT enabled FROM obs_display_privacy WHERE setting_key = ?",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> redactUserData.set(rs.getBoolean("enabled")),
                "redactUserData");
    }

    public boolean isIncludedInAll(String systemKey) {
        if (systemKey == null || systemKey.isBlank()) {
            return false;
        }
        String trimmed = systemKey.trim();
        Boolean explicit = rollupPolicy.get().get(trimmed);
        return explicit != null ? explicit : isIncludedInAllByDefault(trimmed);
    }

    public void updateRollupPolicy(Map<String, Boolean> changes) {
        if (changes == null || changes.isEmpty()) {
            return;
        }
        Map<String, Boolean> next = new LinkedHashMap<>(rollupPolicy.get());
        for (Map.Entry<String, Boolean> entry : changes.entrySet()) {
            String key = entry.getKey();
            if (key != null && !key.isBlank() && entry.getValue() != null) {
                next.put(key.trim(), entry.getValue());
            }
        }
        persistRollupPolicy(next);
    }

    public Set<String> excludedFromAll() {
        Set<String> excluded = new LinkedHashSet<>(DEFAULT_EXCLUDED_SYSTEM_KEYS);
        for (Map.Entry<String, Boolean> entry : rollupPolicy.get().entrySet()) {
            if (Boolean.TRUE.equals(entry.getValue())) {
                excluded.remove(entry.getKey());
            } else {
                excluded.add(entry.getKey());
            }
        }
        return Set.copyOf(excluded);
    }

    public void setExcludedFromAll(Set<String> excluded) {
        Set<String> normalized = new LinkedHashSet<>();
        if (excluded != null) {
            excluded.stream().filter(key -> key != null && !key.isBlank()).map(String::trim).forEach(normalized::add);
        }
        Map<String, Boolean> next = new LinkedHashMap<>();
        for (String key : rollupPolicy.get().keySet()) {
            next.put(key, !normalized.contains(key));
        }
        for (String key : DEFAULT_EXCLUDED_SYSTEM_KEYS) {
            next.put(key, !normalized.contains(key));
        }
        for (String key : normalized) {
            next.put(key, false);
        }
        persistRollupPolicy(next);
    }

    private void persistRollupPolicy(Map<String, Boolean> next) {
        rollupPolicy.set(Map.copyOf(next));
        if (jdbc != null) {
            jdbc.update("DELETE FROM obs_rollup_policy");
            jdbc.update("DELETE FROM obs_rollup_exclusion");
            for (Map.Entry<String, Boolean> entry : next.entrySet()) {
                jdbc.update("INSERT INTO obs_rollup_policy (system_key, included_in_all) VALUES (?, ?)",
                        entry.getKey(), entry.getValue());
                if (!Boolean.TRUE.equals(entry.getValue())) {
                    jdbc.update("INSERT INTO obs_rollup_exclusion (system_key) VALUES (?)", entry.getKey());
                }
            }
        }
        if (accessRevisionService != null) {
            try {
                accessRevisionService.bumpRollupRevision("settings");
            } catch (RuntimeException ex) {
                log.warn("[Settings] failed to bump rollup revision: {}", ex.getMessage());
            }
        }
        log.info("[Settings] rollupPolicy={}", next);
    }

    private final AtomicReference<Map<String, Boolean>> displayOptions = new AtomicReference<>(Map.of(
            "showDiagnostics", false,
            "showSessionBusinessResult", false,
            "showReasoningDiagnostics", false,
            "showQueryScope", false,
            "showInsightDiagnostics", false));

    public Map<String, Boolean> getDisplayOptions() {
        return displayOptions.get();
    }

    public void updateDisplayOptions(Map<?, ?> changes) {
        displayOptions.updateAndGet(current -> {
            Map<String, Boolean> updated = new LinkedHashMap<>(current);
            current.keySet().forEach(key -> {
                if (changes.get(key) instanceof Boolean enabled) updated.put(key, enabled);
            });
            return Map.copyOf(updated);
        });
    }

    public Map<String, Boolean> getFeatureFlags() {
        Map<String, Boolean> flags = new LinkedHashMap<>(getDisplayOptions());
        flags.put("aiInsights", isAiInsightsEnabled());
        flags.put("redactUserData", isRedactUserData());
        flags.put("demoMetricWindow7d", isDemoMetricWindow7dEnabled());
        return Map.copyOf(flags);
    }

    @Value("${spring.datasource.url:jdbc:h2:file:./data/observability}")
    private String datasourceUrl;

    @Value("${spring.data.redis.host:127.0.0.1}")
    private String redisHost;

    @Value("${spring.data.redis.port:6379}")
    private int redisPort;

    @Value("${server.port:9090}")
    private int serverPort;

    @Value("${observability.metrics.query-source:prometheus}")
    private String metricQuerySource = "prometheus";

    @Value("${observability.metrics.cache.enabled:true}")
    private boolean metricCacheEnabled = true;

    @Value("${observability.retention.days:0}")
    private int configuredRetentionDays = 0;

    private StringRedisTemplate redis;

    public SettingsService(Environment env) {
        this.env = env;
        Boolean configured = env == null ? Boolean.FALSE
                : env.getProperty("obs.redact-user-data", Boolean.class, Boolean.FALSE);
        this.redactUserData = new AtomicBoolean(Boolean.TRUE.equals(configured));

        // ★ 1215：默认改为 true（缺省/未配置 = 开启）。只有显式配置为 false 才隐藏。
        Boolean aiConfigured = env == null ? Boolean.TRUE
                : env.getProperty("obs.ai-insights-enabled", Boolean.class, Boolean.TRUE);
        this.aiInsightsEnabled = new AtomicBoolean(aiConfigured == null || Boolean.TRUE.equals(aiConfigured));
        this.demoMetricWindow7dEnabled = env != null && Boolean.TRUE.equals(
                env.getProperty("observability.metrics.demo-window-7d.enabled", Boolean.class, false));
    }

    public boolean isDemoMetricWindow7dEnabled() {
        return demoMetricWindow7dEnabled;
    }

    @Autowired(required = false)
    public void setRedis(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 获取采集配置
     */
    public Map<String, Object> getCollectionConfig() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("collectorStatus", "running");
        config.put("collectorEndpoint", "http://localhost:4318");
        config.put("samplingRate", 100);
        config.put("tagStrategy", "full");
        config.put("promptStorageEnabled", true);
        config.put("promptStorage", "enabled");
        config.put("retentionDays", configuredRetentionDays);
        config.put("otlpReceiverPort", serverPort);
        config.put("redactUserData", redactUserData.get());
        return config;
    }

    public boolean isRedactUserData() {
        return redactUserData.get();
    }

    public synchronized void setRedactUserData(boolean enabled) {
        if (jdbc != null) {
            jdbc.update("MERGE INTO obs_display_privacy (setting_key, enabled) KEY(setting_key) VALUES (?, ?)",
                    "redactUserData", enabled);
        }
        redactUserData.set(enabled);
        log.info("[Settings] redactUserData={}", enabled);
    }

    /** AI 洞察是否显示（★ 默认 true：重启后自动开启）。 */
    public boolean isAiInsightsEnabled() {
        return aiInsightsEnabled.get();
    }

    public void setAiInsightsEnabled(boolean enabled) {
        aiInsightsEnabled.set(enabled);
        log.info("[Settings] aiInsightsEnabled={}", enabled);
    }

    /**
     * 获取存储配置
     */
    public Map<String, Object> getStorageConfig() {
        Map<String, Object> config = new LinkedHashMap<>();

        // 数据库类型解析（优先匹配 jdbc:h2，避免 MODE=MySQL 被误判为 MySQL）
        String dbType = "H2";
        String lowerUrl = datasourceUrl == null ? "" : datasourceUrl.toLowerCase(java.util.Locale.ROOT);
        if (lowerUrl.startsWith("jdbc:h2:") || lowerUrl.contains(":h2:")) dbType = "H2";
        else if (lowerUrl.contains("postgresql")) dbType = "PostgreSQL";
        else if (lowerUrl.contains("mysql")) dbType = "MySQL";

        String redisStatus = pingRedis();
        StringBuilder metricsBackend = new StringBuilder(dbType).append(" (metric_fact)");
        if ("prometheus".equalsIgnoreCase(metricQuerySource)) {
            metricsBackend.append(" · Prometheus");
        }
        if (metricCacheEnabled) {
            metricsBackend.append(" · Redis (").append(redisStatus).append(")");
        }

        config.put("databaseType", dbType);
        config.put("redisHost", redisHost + ":" + redisPort);
        config.put("redisStatus", redisStatus);
        config.put("metricQuerySource", metricQuerySource);
        config.put("metricCacheEnabled", metricCacheEnabled);
        config.put("retentionDays", configuredRetentionDays);
        config.put("metricsRetentionHours", 24);
        config.put("traceRetentionDays", 7);
        config.put("logRetentionDays", 30);
        config.put("datasourceUrl", datasourceUrl);
        config.put("metrics", metricsBackend.toString());
        config.put("trace", dbType + " (spans)");
        config.put("logs", dbType + " (logs)");
        config.put("profile", dbType + " (sessions / business_events)");

        return config;
    }

    private String pingRedis() {
        if (redis == null) {
            return "disconnected";
        }
        try {
            var factory = redis.getConnectionFactory();
            if (factory == null) {
                return "disconnected";
            }
            try (var connection = factory.getConnection()) {
                String pong = connection.ping();
                return pong != null ? "connected" : "disconnected";
            }
        } catch (Exception e) {
            log.warn("[Settings] Redis ping failed: {}", e.getClass().getSimpleName());
            return "disconnected";
        }
    }
}
