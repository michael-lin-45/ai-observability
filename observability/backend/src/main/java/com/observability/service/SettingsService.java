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
     * 与 redactUserData 同样是运行期参数，不落库；重启回落到 application.yml 的
     * `obs.ai-insights-enabled`。
     *
     * ★ 0915 主人裁决：该配置**默认 false** —— 服务重启后自动关闭。
     * 旧口径「默认 true = 保持现状显示」会让每次重启都把已关闭的洞察又打开，属缺陷。
     * 需要开启：`OBS_AI_INSIGHTS_ENABLED=true`，或在设置页里临时切（仅本次运行有效）。
     */
    private final AtomicBoolean aiInsightsEnabled;
    private final boolean demoMetricWindow7dEnabled;

    /**
     * Systems left out of the all-authorized rollup.
     * Empty means every granted system is included.
     * Stored in {@code obs_rollup_exclusion} so a process restart keeps the choice.
     * Jiuwen's business system key remains {@code mobile-bank-jiuwen-java};
     * its producer id remains {@code mobile-bank-jiuwen-java-workflow}.
     */
    private final AtomicReference<Set<String>> excludedFromAll = new AtomicReference<>(Set.of());
    private JdbcTemplate jdbc;

    @Autowired(required = false)
    public void setJdbcTemplate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
        List<String> stored = jdbc.queryForList("SELECT system_key FROM obs_rollup_exclusion", String.class);
        Set<String> next = new LinkedHashSet<>();
        stored.stream().filter(key -> key != null && !key.isBlank()).map(String::trim).forEach(next::add);
        excludedFromAll.set(Set.copyOf(next));
    }

    public Set<String> excludedFromAll() {
        return excludedFromAll.get();
    }

    public void setExcludedFromAll(Set<String> excluded) {
        Set<String> next = new LinkedHashSet<>();
        if (excluded != null) {
            excluded.stream().filter(key -> key != null && !key.isBlank()).map(String::trim).forEach(next::add);
        }
        excludedFromAll.set(Set.copyOf(next));
        if (jdbc != null) {
            jdbc.update("DELETE FROM obs_rollup_exclusion");
            for (String key : next) {
                jdbc.update("INSERT INTO obs_rollup_exclusion (system_key) VALUES (?)", key);
            }
        }
        log.info("[Settings] excludedFromAll={}", next);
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

    private StringRedisTemplate redis;

    public SettingsService(Environment env) {
        this.env = env;
        Boolean configured = env == null ? Boolean.FALSE
                : env.getProperty("obs.redact-user-data", Boolean.class, Boolean.FALSE);
        this.redactUserData = new AtomicBoolean(Boolean.TRUE.equals(configured));

        // ★ 0915：默认改为 false（缺省/未配置 = 关闭）。只有显式配置为 true 才显示。
        Boolean aiConfigured = env == null ? Boolean.FALSE
                : env.getProperty("obs.ai-insights-enabled", Boolean.class, Boolean.FALSE);
        this.aiInsightsEnabled = new AtomicBoolean(Boolean.TRUE.equals(aiConfigured));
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
        config.put("retentionDays", 30);
        config.put("otlpReceiverPort", serverPort);
        config.put("redactUserData", redactUserData.get());
        return config;
    }

    public boolean isRedactUserData() {
        return redactUserData.get();
    }

    public void setRedactUserData(boolean enabled) {
        redactUserData.set(enabled);
        log.info("[Settings] redactUserData={}", enabled);
    }

    /** AI 洞察是否显示（★ 默认 false：重启后自动关闭）。 */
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

        // 数据库类型解析
        String dbType = "H2";
        if (datasourceUrl.contains("postgresql")) dbType = "PostgreSQL";
        else if (datasourceUrl.contains("mysql")) dbType = "MySQL";
        else if (datasourceUrl.contains("h2")) dbType = "H2";

        config.put("databaseType", dbType);
        config.put("redisHost", redisHost + ":" + redisPort);
        config.put("redisStatus", pingRedis());
        config.put("metricsRetentionHours", 24);
        config.put("traceRetentionDays", 7);
        config.put("logRetentionDays", 30);
        config.put("datasourceUrl", datasourceUrl);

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
