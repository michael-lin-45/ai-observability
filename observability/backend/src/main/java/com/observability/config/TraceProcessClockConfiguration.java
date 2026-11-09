package com.observability.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 推理过程观测的可注入时钟（设计 §9.7）。
 *
 * <p>两个 Bean 语义不同，不得合并为一个全局 UTC 时钟：</p>
 * <ul>
 *   <li>{@code processRetentionClock} = {@link Clock#systemUTC()}：Reader 与 Admin 的毫秒边界；</li>
 *   <li>{@code cleanupCalendarClock} = {@link Clock#systemDefaultZone()}：清理服务的日历边界，
 *       继续按 systemDefaultZone 生成 {@code yyyy-MM-dd}。</li>
 * </ul>
 */
@Configuration
public class TraceProcessClockConfiguration {

    @Bean
    @Qualifier("processRetentionClock")
    public Clock processRetentionClock() {
        return Clock.systemUTC();
    }

    @Bean
    @Qualifier("cleanupCalendarClock")
    public Clock cleanupCalendarClock() {
        return Clock.systemDefaultZone();
    }
}
