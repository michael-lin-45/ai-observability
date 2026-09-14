package com.observability.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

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
     * 语义：true = 显示「AI 洞察」入口与页面（现状）；false = 导航菜单、/insight 路由
     * 以及总览大屏上的智能诊断下钻入口一并隐藏。
     * 与 redactUserData 同样是运行期参数，不落库；重启回落到 application.yml 的
     * `obs.ai-insights-enabled`（缺省 true）。
     */
    private final AtomicBoolean aiInsightsEnabled;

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

        Boolean aiConfigured = env == null ? Boolean.TRUE
                : env.getProperty("obs.ai-insights-enabled", Boolean.class, Boolean.TRUE);
        // 只有显式配置为 false 才关闭；缺省/未配置一律显示（保持现状）。
        this.aiInsightsEnabled = new AtomicBoolean(!Boolean.FALSE.equals(aiConfigured));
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

    /** AI 洞察是否显示（默认 true）。 */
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
