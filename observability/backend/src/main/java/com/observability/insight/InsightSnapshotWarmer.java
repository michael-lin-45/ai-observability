package com.observability.insight;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeService;
import com.observability.service.AgentPerformanceService;
import com.observability.service.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * AI 洞察后台预热器：启动后异步预热 + 每 5 分钟定时刷新默认 24h / 7d 快照与 Agent/LLM 性能缓存，
 * 让用户打开 `/insight` 与切换各 Tab 时直接命中内存，无需同步干等冷扫描。
 */
@Component
public class InsightSnapshotWarmer {

    private static final Logger LOG = LoggerFactory.getLogger(InsightSnapshotWarmer.class);

    private final InsightSnapshotService snapshots;
    private final AgentPerformanceService agentPerformance;
    private final SystemDirectory systemDirectory;
    private final SettingsService settings;
    private final boolean enabled;

    @Autowired
    public InsightSnapshotWarmer(
            InsightSnapshotService snapshots,
            AgentPerformanceService agentPerformance,
            SystemDirectory systemDirectory, SettingsService settings,
            @Value("${observability.insight.warmup-enabled:true}") boolean enabled) {
        this.snapshots = snapshots;
        this.agentPerformance = agentPerformance;
        this.systemDirectory = systemDirectory;
        this.settings = settings;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmupOnStartup() {
        if (!enabled) {
            return;
        }
        Thread worker = new Thread(this::warmDefaultViews, "insight-snapshot-warmup");
        worker.setDaemon(true);
        worker.start();
    }

    @Scheduled(
            fixedDelayString = "${observability.insight.warmup-interval-ms:300000}",
            initialDelayString = "${observability.insight.warmup-initial-delay-ms:300000}")
    public void scheduledWarmup() {
        if (!enabled) {
            return;
        }
        warmDefaultViews();
    }

    public void warmDefaultViews() {
        try {
            List<String> registered = systemDirectory.systems().stream()
                    .map(RegisteredSystem::systemKey)
                    .filter(k -> k != null && !k.isBlank())
                    .sorted()
                    .distinct()
                    .toList();
            // Match the full-grant viewer: filter the rollup but sign the complete grant set.
            List<String> systems = registered.stream().filter(settings::isIncludedInAll).toList();
            if (systems.isEmpty()) {
                return;
            }
            String revision = SystemScopeService.revisionOf(registered);
            InsightScopeContext allScope = InsightScopeContext.of(systems, revision);
            long t0 = System.currentTimeMillis();
            snapshots.build(InsightWindow.RANGE_24H, allScope);

            InsightWindow window24h = InsightWindow.of(InsightWindow.RANGE_24H, Instant.now());
            SystemQueryScope queryScope = new SystemQueryScope(null, new LinkedHashSet<>(systems));
            agentPerformance.getPerformance(window24h.from(), window24h.to(), "agent", queryScope);
            agentPerformance.getPerformance(window24h.from(), window24h.to(), "token", queryScope);
            snapshots.build(InsightWindow.RANGE_7D, allScope);
            agentPerformance.getPerformance(window24h.from(), window24h.to(), "llm", queryScope);

            LOG.info("[InsightWarmer] prewarmed 24h+7d snapshots and agent/token/llm performance for {} systems in {}ms",
                    systems.size(), System.currentTimeMillis() - t0);
        } catch (RuntimeException ex) {
            LOG.warn("[InsightWarmer] warmup skipped errorType={}", ex.getClass().getSimpleName());
        }
    }
}
