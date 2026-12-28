package com.observability.insight;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 快照缓存与并发合并的合同用例（AIINS-SNP-02 / AIINS-SNP-03 的服务端前提）。
 *
 * 这组用例存在的理由（每条都对应一个「页面上看不出来」的故障）：
 *   ① **同窗重复扫描**：`overview` + 七个 Tab 共 8 次请求。若每次都整目录重扫，
 *      不但慢，更糟的是八份快照各自成文 —— 任一次跨越 5 分钟边界，
 *      页头与 Tab 的 `snapshotId` 就不同，而两处数值都「看起来对」（SNP-02）。
 *   ② **目录版本变化时混用新旧定义**：若缓存键不含目录/规则版本，
 *      发布新目录后旧快照会被继续命中 ⇒ 同页出现按旧定义算出的判定（SNP-03）。
 *   ③ **失败被缓存**：一次瞬时失败若留下「占位条目」，后续所有请求都会 join 到
 *      一个已失败的 future，**永远拿不到数据**，而重启后又「自愈」，无法复现。
 */
class InsightSnapshotCacheTest {

    private static final Instant NOW = Instant.parse("2026-09-17T06:13:00Z");

    /** 可变时钟：用来在用例里推进时间验证 TTL，而不用 `Thread.sleep`（那会让 CI 变慢且不稳）。 */
    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current = new AtomicReference<>(NOW);

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }

        void advance(Duration amount) {
            current.updateAndGet(previous -> previous.plus(amount));
        }
    }

    /** B1-R03：快照 record 带 4 个范围字段；缓存合同测试统一挂同一范围。 */
    private static final InsightScopeContext SCOPE =
            InsightScopeContext.of(List.of("L1-Manager"), "authv-cache");

    private static InsightSnapshot snapshot(String id) {
        return new InsightSnapshot(
                id,
                InsightWindow.of(InsightWindow.RANGE_24H, NOW),
                "catalog-v1",
                "sha-1",
                "rules-v1",
                NOW,
                List.of(),
                Map.of(),
                List.of(),
                List.of(),
                Map.of(),
                Map.of(),
                SCOPE.appliedSystems(),
                SCOPE.scopeKind(),
                SCOPE.scopeFingerprint(),
                SCOPE.authorizationVersion());
    }

    /** SNP-02：同一键重复访问只扫一次；第 2 次起必须是命中。 */
    @Test
    void repeatedAccessOnTheSameKeyScansTheCatalogExactlyOnce() {
        InsightSnapshotCache cache = new InsightSnapshotCache(
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(2));
        AtomicInteger scans = new AtomicInteger();

        InsightSnapshotCache.Outcome first = cache.resolve("k", () -> {
            scans.incrementAndGet();
            return snapshot("snap-1");
        });
        InsightSnapshotCache.Outcome second = cache.resolve("k", () -> {
            scans.incrementAndGet();
            return snapshot("snap-2");
        });

        assertThat(scans.get()).as("同一键只允许扫一次目录").isEqualTo(1);
        assertThat(first.scanned()).isTrue();
        assertThat(second.scanned()).as("第 2 次不得再扫").isFalse();
        assertThat(second.hit()).isTrue();
        assertThat(second.snapshot().snapshotId()).as("命中必须回**同一份**快照").isEqualTo("snap-1");
        assertThat(cache.stats().get("scanCount")).isEqualTo(1L);
        assertThat(cache.stats().get("hitCount")).isEqualTo(1L);
    }

    /**
     * SNP-02 的核心：8 个并发调用者（= overview + 七个 Tab）只允许**一次**全目录扫描。
     * 其余全部并入在途计算（`mergedCount`），而不是各扫一遍再各自发布。
     */
    @Test
    void eightConcurrentCallersOnTheSameKeyShareASingleInFlightScan() throws Exception {
        InsightSnapshotCache cache = new InsightSnapshotCache(
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(2));
        AtomicInteger scans = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<InsightSnapshotCache.Outcome>> futures = new java.util.ArrayList<>();
            for (int index = 0; index < 8; index++) {
                futures.add(pool.submit(() -> {
                    started.await();
                    return cache.resolve("same-window", () -> {
                        scans.incrementAndGet();
                        // 把「计算中」这个状态拉长到足以让其余 7 个线程进来
                        // ★ `Supplier.get()` 不能抛受检异常，只能就地转成运行时异常
                        try {
                            if (!release.await(5, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("并发合并不该等这么久");
                            }
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(interrupted);
                        }
                        return snapshot("snap-shared");
                    });
                }));
            }
            started.countDown();
            // Wait for all seven callers to join the in-flight scan. A fixed sleep is
            // nondeterministic under parallel full-suite load and can turn late callers into cache hits.
            long waiterDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
            while (((Number) cache.stats().get("mergedCount")).longValue() < 7
                    && System.nanoTime() < waiterDeadline) {
                Thread.sleep(10);
            }
            assertThat(cache.stats().get("mergedCount")).as("7 个调用者均应先加入在途计算").isEqualTo(7L);
            release.countDown();

            List<InsightSnapshotCache.Outcome> outcomes = new java.util.ArrayList<>();
            for (Future<InsightSnapshotCache.Outcome> future : futures) {
                outcomes.add(future.get(10, TimeUnit.SECONDS));
            }

            assertThat(scans.get()).as("8 个并发调用者只允许扫一次目录").isEqualTo(1);
            assertThat(outcomes).hasSize(8);
            assertThat(outcomes.stream().filter(InsightSnapshotCache.Outcome::scanned).count())
                    .as("只有一个调用者真正扫描").isEqualTo(1);
            assertThat(outcomes.stream().filter(InsightSnapshotCache.Outcome::merged).count())
                    .as("其余全部并入在途计算，而不是重扫").isEqualTo(7);
            assertThat(outcomes).extracting(outcome -> outcome.snapshot().snapshotId())
                    .as("所有人必须拿到同一份快照")
                    .containsOnly("snap-shared");
            assertThat(cache.stats().get("scanCount")).isEqualTo(1L);
            assertThat(cache.stats().get("mergedCount")).isEqualTo(7L);
            assertThat(cache.stats().get("missCount")).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * TTL 到期后**不得**继续回旧快照。
     * ★ 为什么这条必须存在：主失效途径是「键里的对齐时间窗」（`to` 每 5 分钟前进一格），
     *   但若有人把 `to` 的取整去掉、或让调用方自选 `to`，同键就会长期存在 ——
     *   那时唯一的兜底就是这个 TTL。用例把它钉住，避免 TTL 被当成死代码删掉。
     */
    @Test
    void anEntryPastItsTtlIsNeverReused() {
        MutableClock clock = new MutableClock();
        InsightSnapshotCache cache = new InsightSnapshotCache(clock, Duration.ofMinutes(2));
        AtomicInteger scans = new AtomicInteger();

        cache.resolve("k", () -> {
            scans.incrementAndGet();
            return snapshot("snap-old");
        });
        clock.advance(Duration.ofSeconds(119));
        InsightSnapshotCache.Outcome stillFresh = cache.resolve("k", () -> {
            scans.incrementAndGet();
            return snapshot("snap-new");
        });
        assertThat(stillFresh.hit()).as("TTL 内仍是命中").isTrue();

        clock.advance(Duration.ofSeconds(2));
        InsightSnapshotCache.Outcome expired = cache.resolve("k", () -> {
            scans.incrementAndGet();
            return snapshot("snap-new");
        });

        assertThat(scans.get()).isEqualTo(2);
        assertThat(expired.scanned()).isTrue();
        assertThat(expired.snapshot().snapshotId()).isEqualTo("snap-new");
    }

    /**
     * 失败**不得**被记成缓存条目。
     * ★ 反面形态：若把失败包装成一个「已完成但内容为空」的条目，后续请求会一直
     *   join 到一个已失败的 future ⇒ 该窗口内**永久拿不到数据**，重启后自愈、无法复现。
     */
    @Test
    void aFailedComputationIsNotCachedSoTheNextCallActuallyRetries() {
        InsightSnapshotCache cache = new InsightSnapshotCache(
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(2));
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> cache.resolve("k", () -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("源查询整批失败");
        })).isInstanceOf(IllegalStateException.class);

        InsightSnapshotCache.Outcome retried = cache.resolve("k", () -> {
            attempts.incrementAndGet();
            return snapshot("snap-ok");
        });

        assertThat(attempts.get()).isEqualTo(2);
        assertThat(retried.scanned()).isTrue();
        assertThat(retried.snapshot().snapshotId()).isEqualTo("snap-ok");
    }

    /** 合并等待者必须收到**同一个异常**，而不是一个 null 快照。 */
    @Test
    void aMergedWaiterSeesTheSameFailureInsteadOfAnEmptySnapshot() throws Exception {
        InsightSnapshotCache cache = new InsightSnapshotCache(
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(2));
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> owner = pool.submit(() -> cache.resolve("k", () -> {
                started.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException("全目录扫描失败");
            }));
            started.await(5, TimeUnit.SECONDS);
            Future<Object> waiter = pool.submit(() -> cache.resolve("k", () -> snapshot("unused")));
            Thread.sleep(120);
            release.countDown();

            assertThatThrownBy(() -> owner.get(10, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> waiter.get(10, TimeUnit.SECONDS))
                    .as("合并等待者必须同样失败，而不是拿到 null 或旧值")
                    .hasRootCauseInstanceOf(IllegalStateException.class);
        } finally {
            pool.shutdownNow();
        }
    }

    /** 带着 `snapshotId` 回查：命中同一份；未知 ID 一律返回空（绝不猜一份最近的给你）。 */
    @Test
    void lookingUpBySnapshotIdReturnsThatExactSnapshotAndNothingForUnknownIds() {
        InsightSnapshotCache cache = new InsightSnapshotCache(
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(2));

        cache.resolve("k", () -> snapshot("snap-a"));

        Optional<InsightSnapshot> found = cache.find("snap-a");
        assertThat(found).isPresent();
        assertThat(found.get().snapshotId()).isEqualTo("snap-a");
        assertThat(cache.find("snap-from-another-process")).isEmpty();
        assertThat(cache.find(null)).isEmpty();
        assertThat(cache.find("  ")).isEmpty();
    }

    /** `POST /v2/refresh` 的语义：失效之后必须真的重扫，而不是又命中一次。 */
    @Test
    void invalidateAllForcesTheNextResolveToScanAgain() {
        InsightSnapshotCache cache = new InsightSnapshotCache(
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(2));
        AtomicInteger scans = new AtomicInteger();

        cache.resolve("k", () -> {
            scans.incrementAndGet();
            return snapshot("snap-1");
        });
        cache.invalidateAll();
        InsightSnapshotCache.Outcome afterRefresh = cache.resolve("k", () -> {
            scans.incrementAndGet();
            return snapshot("snap-2");
        });

        assertThat(scans.get()).isEqualTo(2);
        assertThat(afterRefresh.scanned()).isTrue();
        assertThat(afterRefresh.snapshot().snapshotId()).isEqualTo("snap-2");
        assertThat(cache.find("snap-1")).as("失效后旧 ID 不得再被回查").isEmpty();
    }

    /** 内存有界：超过上限时淘汰最早存入的条目，且**不得**把刚算出来的那份淘汰掉。 */
    @Test
    void capacityIsBoundedAndTheNewestEntryIsNeverEvicted() {
        MutableClock clock = new MutableClock();
        InsightSnapshotCache cache = new InsightSnapshotCache(clock, Duration.ofHours(1));
        int overflow = InsightSnapshotCache.MAX_ENTRIES + 6;

        for (int index = 0; index < overflow; index++) {
            int captured = index;
            cache.resolve("k-" + captured, () -> snapshot("snap-" + captured));
            clock.advance(Duration.ofSeconds(1));
        }

        // ★ 必须按 Number 取 long 再比：`keyCount` 是 `Integer`（`entries.size()`），
        //   直接 `isEqualTo(64L)` 会得到一个极具误导性的 `expected: 64L but was: 64`（本轮真踩）
        assertThat(((Number) cache.stats().get("keyCount")).longValue())
                .isEqualTo((long) InsightSnapshotCache.MAX_ENTRIES);
        assertThat(((Number) cache.stats().get("evictedCount")).longValue()).isEqualTo(6L);
        assertThat(cache.find("snap-" + (overflow - 1)))
                .as("最后算出的那份必须还在").isPresent();
        assertThat(cache.find("snap-0")).isEmpty();
    }

    /** 诊断接口的自述必须点明「scanCount 是什么」——它是 E2E 判「七 Tab 共用一份快照」的唯一依据。 */
    @Test
    void theDiagnosticViewExplainsWhatScanCountMeans() {
        InsightSnapshotCache cache = new InsightSnapshotCache(
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(2));

        Map<String, Object> stats = cache.stats();

        assertThat(stats).containsKeys("keyCount", "hitCount", "missCount", "mergedCount",
                "scanCount", "evictedCount", "invalidatedCount", "ttlSeconds", "maxEntries", "keys", "note");
        assertThat(String.valueOf(stats.get("note")))
                .contains("全目录扫描次数")
                .contains("七个 Tab")
                .contains("绕开");
        assertThat(stats.get("ttlSeconds")).isEqualTo(120L);
    }

    @Test
    void readersDuringBackgroundRefreshReuseOnlyTheMatchingLogicalWindow() throws Exception {
        var cache = new InsightSnapshotCache(new MutableClock(), Duration.ofMinutes(5));
        var ttl = Duration.ofMinutes(5);
        var previous = snapshot("previous");
        cache.resolveWithStaleFallback("old", "scope-a", ttl, ttl, () -> previous);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try {
            assertThat(cache.resolveWithStaleFallback("new", "scope-a", ttl, ttl, () -> {
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("blocked viewer");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
                return snapshot("current");
            }).snapshot()).isSameAs(previous);
            assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(cache.resolveWithStaleFallback("new", "scope-a", ttl, ttl,
                    () -> { throw new AssertionError("duplicate scan"); }).snapshot()).isSameAs(previous);
            assertThat(cache.resolveWithStaleFallback("other", "scope-b", ttl, ttl,
                    () -> snapshot("isolated")).snapshot().snapshotId()).isEqualTo("isolated");
        } finally {
            release.countDown();
        }
    }
}
