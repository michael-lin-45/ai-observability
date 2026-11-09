package com.observability.process;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M04 / M06 / M10 / M19 依赖的时间边界静态 oracle。
 *
 * <p>本测试只核合同字面期望（BOUNDARY-V1、§9.7 三路径表、合同 §5.5 文件期限），
 * <b>不执行任何生产清理/备份/恢复代码</b>：M 阶段维护实现当前不存在，
 * 因此它证明的是“期望值可判定、两侧比较符未被互相套用”，不是 SUT 验收 PASS。
 *
 * <p>约束：READ-EXPIRY 用 {@code now >= expires_at}（等于即不可读）；
 * DELETE-BEFORE 用 {@code 原时间列 < cutoff}（等于保留）。两者独立。
 */
@DisplayName("M 阶段时间边界合同（静态 oracle，非 SUT 验收）")
class ProcessRetentionBoundaryContractTest {

    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00.000Z");
    private static final Instant EXPIRES_AT = Instant.parse("2026-11-08T00:00:00.000Z");
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    @DisplayName("READ-EXPIRY：now>=expires_at 即不可读，E-1ms 仍可读")
    void readExpiryEqualsIsUnreadable() {
        // 期望来自 BOUNDARY-V1：T0=2026-11-01T00:00:00.000Z，E=T0+7天
        assertThat(T0.plus(Duration.ofDays(7))).isEqualTo(EXPIRES_AT);
        assertThat(isProcessReadable(EXPIRES_AT.minusMillis(1), EXPIRES_AT)).isTrue();
        assertThat(isProcessReadable(EXPIRES_AT, EXPIRES_AT)).isFalse();
        assertThat(isProcessReadable(EXPIRES_AT.plusMillis(1), EXPIRES_AT)).isFalse();
    }

    @Test
    @DisplayName("DELETE-BEFORE：等于 cutoff 保留整行，前 1ms 删除")
    void deleteBeforeEqualsIsKept() {
        // 期望来自 BOUNDARY-V1 Admin 路径：now=2026-11-08T04:00:00Z，days=2
        Instant adminNow = Instant.parse("2026-11-08T04:00:00.000Z");
        Instant cutoff = adminNow.minus(Duration.ofDays(2));
        assertThat(cutoff).isEqualTo(Instant.parse("2026-11-06T04:00:00.000Z"));

        assertThat(isRowDeleted(cutoff.minusMillis(1), cutoff)).isTrue();
        assertThat(isRowDeleted(cutoff, cutoff)).isFalse();
        assertThat(isRowDeleted(cutoff.plusMillis(1), cutoff)).isFalse();
    }

    @Test
    @DisplayName("DataCleanup 日历 cutoff：本地日界 2026-11-06，午夜前后毫秒级行分账")
    void calendarCutoffUsesLocalMidnight() {
        // 期望来自 §9.7 DataCleanup 路径：默认区固定 Asia/Shanghai，same instant 2026-11-08T04:00Z → 本地 11/08
        Clock cleanupClock = Clock.fixed(Instant.parse("2026-11-08T04:00:00.000Z"), SHANGHAI);
        String sqlDateLiteral = LocalDate.now(cleanupClock).minusDays(2).toString();
        assertThat(sqlDateLiteral).isEqualTo("2026-11-06");

        // schema start_time 为无时区 TIMESTAMP，边界按合同字面 2026-11-06 00:00:00.000 判定
        LocalDateTime calendarCutoff = LocalDateTime.parse("2026-11-06T00:00:00.000");
        assertThat(isBeforeCutoff(LocalDateTime.parse("2026-11-05T23:59:59.999"), calendarCutoff)).isTrue();
        assertThat(isBeforeCutoff(LocalDateTime.parse("2026-11-06T00:00:00.000"), calendarCutoff)).isFalse();
        assertThat(isBeforeCutoff(LocalDateTime.parse("2026-11-06T00:00:00.001"), calendarCutoff)).isFalse();
        assertThat(isBeforeCutoff(LocalDateTime.parse("2026-11-07T09:00:00.000"), calendarCutoff)).isFalse();
    }

    @Test
    @DisplayName("时区守恒：同一 Instant 在 Asia/Shanghai 已是 11/08，UTC 仍是 11/07")
    void timezoneConservationIsExplicit() {
        Instant instant = Instant.parse("2026-11-07T16:30:00.000Z");
        assertThat(LocalDate.ofInstant(instant, SHANGHAI).toString()).isEqualTo("2026-11-08");
        assertThat(LocalDate.ofInstant(instant, ZoneOffset.UTC).toString()).isEqualTo("2026-11-07");
    }

    @Test
    @DisplayName("两条删除 cutoff 分账：滚动 Instant 与日历午夜不可互相套用")
    void rollingAndCalendarCutoffsAreNotInterchangeable() {
        Instant rollingCutoff = Instant.parse("2026-11-06T04:00:00.000Z");
        LocalDateTime calendarCutoff = LocalDateTime.parse("2026-11-06T00:00:00.000");
        // 同一天但不同判定时刻；把滚动 cutoff 套给日历路径会误留/误删附近行
        assertThat(rollingCutoff.atZone(SHANGHAI).toLocalDateTime()).isNotEqualTo(calendarCutoff);
        assertThat(rollingCutoff.atZone(SHANGHAI).toLocalDate().toString()).isEqualTo("2026-11-06");
    }

    @Test
    @DisplayName("文件期限：等于 now 即不可采用，与 60 秒在线删除目标分开判定")
    void backupFileDeadlineEqualsIsUnusable() {
        Instant deadline = Instant.parse("2026-11-08T00:00:00.000Z");
        Instant now = deadline;
        // 合同 §5.4/§8：now<proposed_deadline 才可发布/采用；§5.5 在线删除目标为期限后 60 秒内
        assertThat(isBackupUsable(now.minusMillis(1), deadline)).isTrue();
        assertThat(isBackupUsable(now, deadline)).isFalse();
        assertThat(isBackupUsable(now.plusMillis(1), deadline)).isFalse();
        assertThat(deadline.plusSeconds(60)).isEqualTo(Instant.parse("2026-11-08T00:01:00.000Z"));
    }

    // ---- 合同比较符的最小可判定实现（仅表达合同，不作为生产实现） ----

    private static boolean isProcessReadable(Instant now, Instant expiresAt) {
        return now.isBefore(expiresAt); // READ-EXPIRY: now >= expires_at 不可读
    }

    private static boolean isRowDeleted(Instant rowTime, Instant cutoff) {
        return rowTime.isBefore(cutoff); // DELETE-BEFORE: < cutoff 删除，等于保留
    }

    private static boolean isBeforeCutoff(LocalDateTime rowTime, LocalDateTime cutoff) {
        return rowTime.isBefore(cutoff);
    }

    private static boolean isBackupUsable(Instant now, Instant deadline) {
        return now.isBefore(deadline);
    }
}
