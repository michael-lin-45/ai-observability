package com.observability.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

/**
 * 定期清理旧数据，防止 H2 数据库文件无限膨胀导致启动缓慢。
 * 
 * 建表完成后按 ApplicationRunner 顺序在启动时执行一次，之后每天凌晨 3 点自动执行（@Scheduled）。
 * 默认不清理（observability.retention.days=0 ⇒ 永久保留）；仅当设为正整数时才按天数清理。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class DataCleanupService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataCleanupService.class);

    /**
     * 保留天数。0（默认）= 永久保留、完全不清理；正整数才按该天数清理 {@link #TABLE_TIME_COLS}。
     */
    @Value("${observability.retention.days:0}")
    private int retentionDays;

    @Autowired
    private DataSource dataSource;

    /** 日历边界时钟：继续按 systemDefaultZone 生成 yyyy-MM-dd，不得改成 UTC 造成整体偏移一天。 */
    private final Clock cleanupCalendarClock;

    public DataCleanupService(@Qualifier("cleanupCalendarClock") Clock cleanupCalendarClock) {
        this.cleanupCalendarClock = cleanupCalendarClock;
    }

    @Value("${observability.session.identity-migration.run-on-startup:false}")
    private boolean identityMigrationMaintenance;

    /**
     * 表名与对应的时间列（用于 WHERE 条件过滤旧数据）。
     *
     * 注意：{@code sessions} 与 {@code session_turns} 于 2026-10-09 永久移出本清单——
     * 会话列表读的正是 sessions，按天清理会把「会话回放」整页清空，而原始事实表
     * （session_fact_events / business_events）本来就不在清单里，导致两者长期不一致。
     */
    private static final String[][] TABLE_TIME_COLS = {
        {"observation_identity_quarantine", "received_at"},
        {"spans",              "start_time"},
        {"metric_fact",        "ingested_at"},
        {"logs",               "\"timestamp\""},
        {"metrics_agg",        "\"timestamp\""},
        {"agent_performance",  "\"timestamp\""},
        {"token_cost",         "\"timestamp\""},
        {"tool_calls",         "\"timestamp\""},
        {"redis_metrics_snapshot", "\"timestamp\""},
    };

    @Override
    public void run(ApplicationArguments args) {
        cleanupOnStartup();
    }

    public void cleanupOnStartup() {
        if (retentionDays <= 0) {
            log.info("[DataCleanup] Startup cleanup skipped: retention disabled "
                    + "(observability.retention.days={}), 所有表永久保留", retentionDays);
            return;
        }
        if (identityMigrationMaintenance) {
            log.info("[DataCleanup] Retention cleanup paused for explicit identity migration maintenance");
            return;
        }
        log.info("[DataCleanup] Starting startup cleanup, retention={} days", retentionDays);
        Instant start = Instant.now(cleanupCalendarClock);
        long totalDeleted = doCleanup();
        Duration elapsed = Duration.between(start, Instant.now(cleanupCalendarClock));
        log.info("[DataCleanup] Startup cleanup completed: {} rows deleted in {} ms", totalDeleted, elapsed.toMillis());
    }

    @Scheduled(cron = "0 0 3 * * ?")  // 每天凌晨 3:00
    public void scheduledCleanup() {
        if (retentionDays <= 0) return;
        if (identityMigrationMaintenance) return;
        log.info("[DataCleanup] Starting scheduled cleanup");
        long totalDeleted = doCleanup();
        log.info("[DataCleanup] Scheduled cleanup completed: {} rows deleted", totalDeleted);
    }

    private long doCleanup() {
        long totalDeleted = 0;
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {

            // 日历边界保持 systemDefaultZone 语义；注入 Clock 只用于可测，不得整体改成 UTC 偏移一天。
            String cutoff = LocalDate.now(cleanupCalendarClock).minusDays(retentionDays).toString();

            for (String[] pair : TABLE_TIME_COLS) {
                String table = pair[0];
                String timeCol = pair[1];
                try {
                    // Count before
                    ResultSet rs = stmt.executeQuery(
                        "SELECT COUNT(*) FROM " + table + " WHERE " + timeCol + " < '" + cutoff + "'");
                    rs.next();
                    long toDelete = rs.getLong(1);
                    rs.close();

                    if (toDelete > 0) {
                        int deleted = stmt.executeUpdate(
                            "DELETE FROM " + table + " WHERE " + timeCol + " < '" + cutoff + "'");
                        totalDeleted += deleted;
                        log.info("[DataCleanup] {}: {} rows deleted (had {} old records before cutoff {})",
                            table, deleted, toDelete, cutoff);
                    } else {
                        log.debug("[DataCleanup] {}: 0 old records, skipping", table);
                    }
                } catch (Exception e) {
                    log.warn("[DataCleanup] Failed to clean table {}, errorType={}",
                            table, e.getClass().getSimpleName());
                }
            }

        } catch (Exception e) {
            log.error("[DataCleanup] Fatal error during cleanup, errorType={}",
                    e.getClass().getSimpleName());
        }
        return totalDeleted;
    }
}
