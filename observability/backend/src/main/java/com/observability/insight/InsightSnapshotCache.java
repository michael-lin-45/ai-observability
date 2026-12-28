package com.observability.insight;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * 快照缓存与并发合并（设计 39 §4.1：「快照缓存键包含目录版本、规则版本、对齐时间窗及权限范围；
 * 并发合并相同查询。目录版本变化时旧快照失效，不混合新旧定义」）。
 *
 * 为什么必须做（不是性能优化，是**口径**问题）：
 *   ① `InsightSnapshotService.build()` 每次要遍历发布目录（96 项）并发受治理批量查询，
 *      一次约 3 批。页面顶栏摘要条发 1 次 `overview`，**七个 Tab 各发 1 次切片** ⇒
 *      同一份快照被完整重算 8 次。这不是「慢一点」，而是**同一页里八份快照各自成文**：
 *      任一次跨越 5 分钟边界，摘要条与 Tab 的 `snapshotId` 就不同，而两者数值却都「看起来对」。
 *   ② 前端 `useInsightTabSlice` 已经写了「`snapshotId` 不一致就重取（最多 3 次）」的收敛逻辑 ——
 *      那是**在客户端补偿服务端缺少共享快照**。服务端一旦真的共用，这段收敛就从「兜底」
 *      退回为「异常路径」，而不是每次加载都要跑一遍。
 *
 * 三条不变式（由 {@code InsightSnapshotCacheTest} 逐条钉住）：
 *   1. **同键并发只算一次**：先到的算，后到的 `join` 同一个 future（`mergedCount`）；
 *      不允许两个线程各扫一遍目录后各自发布。
 *   2. **键里必须有版本**：目录版本 / 源 SHA / 规则版本三者任一变化 ⇒ 键变化 ⇒ 天然不命中。
 *      这是「目录版本变化时旧快照失效」的**结构性**实现，而不是靠人工调 `invalidate()`。
 *   3. **过期条目不得被复用**：`TTL` 内才算命中；过期即移除并重算。TTL 是**兜底**，
 *      主失效途径是键里的对齐时间窗（`window.to` 每 5 分钟前进一格）。
 *
 * ★ 与 `InsightSnapshotService` 的关系：本类**不**知道怎么算快照，只负责「谁算、算几次、
 *   算完给谁」。算法留在服务层，避免缓存与业务逻辑互相纠缠（也让服务层的 24 项既有用例
 *   继续走不经过缓存的 {@code build(range, now)} 通道，语义零变化）。
 */
@Component
public class InsightSnapshotCache {

    /**
     * 条目存活时长。**必须显著大于**一次全目录扫描的耗时，否则「并发合并」退化成
     * 「每次都重算、只是串行」，但也不能长到跨过窗口边界 —— 窗口边界本身由键保证，
     * 所以这个值只用来兜住「同一 5 分钟窗内重复访问」。
     */
    public static final Duration DEFAULT_TTL = Duration.ofMinutes(5);

    /**
     * 最多保留多少份快照。正常同窗只需要 1 份，跨窗/跨 range 访问会累积；
     * 上限存在的意义是**内存有界**，不是命中率。
     */
    public static final int MAX_ENTRIES = 64;

    /**
     * 权限范围占位。Demo 是单租户，没有按用户切分的指标权限；但键里**必须留这一位** ——
     * 否则将来接入权限后，不同权限范围的调用方会静默共享同一份快照，
     * 而「越权拿到别人范围的覆盖行」这类问题在页面上看不出来。
     */
    public static final String PERMISSION_SCOPE_ALL = "scope:all";

    private final Clock clock;
    private final Duration ttl;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    /** `snapshotId → 缓存键`。用于「调用方带着 snapshotId 来取切片」时把它定位回同一份快照。 */
    private final ConcurrentHashMap<String, String> bySnapshotId = new ConcurrentHashMap<>();
    /**
     * `logicalKey(含 range/catalogVersion/sourceSha256/ruleVersion/scopeFingerprint/authVersion，不含 from/to) → 最近完成条目`。
     * 用于 SWR（Stale-While-Revalidate）：跨越 5 分钟窗口边界时先毫秒级返回上一窗口快照，同时后台异步刷新新窗口，
     * 绝不跨目录版本、规则版本或权限范围复用。
     */
    private final ConcurrentHashMap<String, Entry> latestByLogicalKey = new ConcurrentHashMap<>();
    private final ExecutorService swrExecutor = Executors.newFixedThreadPool(2, new java.util.concurrent.ThreadFactory() {
        private final AtomicInteger seq = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "insight-snapshot-swr-" + seq.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    });

    private final AtomicLong hitCount = new AtomicLong();
    private final AtomicLong missCount = new AtomicLong();
    private final AtomicLong mergedCount = new AtomicLong();
    private final AtomicLong scanCount = new AtomicLong();
    private final AtomicLong evictedCount = new AtomicLong();
    private final AtomicLong invalidatedCount = new AtomicLong();

    /**
     * 生产构造器**必须显式标注 `@Autowired`**：本类有两个构造器（生产 0 参、测试 2 参），
     * Spring 仅在「恰好一个构造器」时才自动选定。缺此注解 ⇒ 容器起不来，
     * 而单测用 `new` 构造、standalone MockMvc 不走容器装配，**全绿也照样起不来**（I-26 同族）。
     */
    @Autowired
    public InsightSnapshotCache() {
        this(Clock.systemUTC(), DEFAULT_TTL);
    }

    InsightSnapshotCache(Clock clock, Duration ttl) {
        this.clock = clock;
        this.ttl = ttl;
    }

    /**
     * 一次取快照的结果。
     *
     * @param snapshot 快照本体（命中、合并、新算三种来源都返回完整快照）
     * @param hit      `true` = 命中缓存，**未发生任何全目录扫描**
     * @param merged   `true` = 并入了他人的在途计算，**本次也未发生扫描**
     */
    public record Outcome(InsightSnapshot snapshot, boolean hit, boolean merged) {

        /** 本次是否触发了真实的目录扫描（诊断与用例都只需要这一个判据）。 */
        public boolean scanned() {
            return !hit && !merged;
        }
    }

    private static final class Entry {
        private final CompletableFuture<InsightSnapshot> future;
        private final Duration entryTtl;
        private volatile Instant storedAt;

        private Entry(Duration entryTtl) {
            this.future = new CompletableFuture<>();
            this.entryTtl = entryTtl;
        }

        private CompletableFuture<InsightSnapshot> future() {
            return future;
        }

        private Duration entryTtl() {
            return entryTtl;
        }

        private Instant storedAt() {
            return storedAt;
        }
    }

    /**
     * 取快照：命中即返回；在途即合并；否则由本线程计算并发布。
     *
     * @param key    缓存键，**必须**由 {@link com.observability.insight.InsightSnapshotService} 的
     *               `cacheKey()` 生成（含目录版本/源 SHA/规则版本/对齐时间窗/权限范围）
     * @param loader 真正的计算过程（全目录扫描）
     */
    public Outcome resolve(String key, Supplier<InsightSnapshot> loader) {
        return resolve(key, this.ttl, loader);
    }

    /** 支持按时间窗步长指定条目 TTL（5m -> 5m，1h -> 15m，1d -> 60m）。 */
    public Outcome resolve(String key, Duration entryTtl, Supplier<InsightSnapshot> loader) {
        return resolveInternal(key, null, entryTtl, null, loader);
    }

    /**
     * 支持 SWR（Stale-While-Revalidate）的快照读取：
     * <ul>
     *   <li>当前窗口命中或正在计算：直接返回或并发合并；</li>
     *   <li>跨窗口 miss 但 {@code logicalKey} 在 {@code maxStaleAge} 内有上一窗口完成快照：
     *       立即返回旧快照（不阻塞首屏），并在后台守护线程异步重算新窗口；</li>
     *   <li>若无任何旧快照（首次冷启动）：同步计算并发布。</li>
     * </ul>
     */
    public Outcome resolveWithStaleFallback(
            String key,
            String logicalKey,
            Duration entryTtl,
            Duration maxStaleAge,
            Supplier<InsightSnapshot> loader) {
        return resolveInternal(key, logicalKey, entryTtl, maxStaleAge, loader);
    }

    private Outcome resolveInternal(
            String key,
            String logicalKey,
            Duration entryTtl,
            Duration maxStaleAge,
            Supplier<InsightSnapshot> loader) {
        Duration effectiveTtl = entryTtl != null ? entryTtl : this.ttl;
        for (int attempt = 0; attempt < 2; attempt++) {
            Entry existing = entries.get(key);
            if (existing != null) {
                InsightSnapshot ready = existing.future().getNow(null);
                if (ready != null && isFresh(existing)) {
                    hitCount.incrementAndGet();
                    return new Outcome(ready, true, false);
                }
                if (ready != null) {
                    drop(key, existing);
                    existing = null;
                }
            }
            if (logicalKey != null && maxStaleAge != null && !maxStaleAge.isNegative() && !maxStaleAge.isZero()) {
                Entry stale = latestByLogicalKey.get(logicalKey);
                if (stale != null) {
                    InsightSnapshot staleSnapshot = stale.future().getNow(null);
                    Instant storedAt = stale.storedAt();
                    if (staleSnapshot != null && storedAt != null
                            && Duration.between(storedAt, clock.instant()).compareTo(maxStaleAge) < 0) {
                        Entry candidate = new Entry(effectiveTtl);
                        if (existing == null && entries.putIfAbsent(key, candidate) == null) {
                            swrExecutor.submit(() -> {
                                try {
                                    compute(key, logicalKey, candidate, loader);
                                } catch (RuntimeException | Error ignored) {
                                    // 失败已在 compute 内清理并通知等待者
                                }
                            });
                        }
                        hitCount.incrementAndGet();
                        return new Outcome(staleSnapshot, true, false);
                    }
                }
            }
            // A refresh already in flight must not block another viewer who can
            // reuse the same authorized previous window. Cold misses still merge.
            if (existing != null) {
                mergedCount.incrementAndGet();
                return new Outcome(await(existing), false, true);
            }
            Entry candidate = new Entry(effectiveTtl);
            if (entries.putIfAbsent(key, candidate) == null) {
                return compute(key, logicalKey, candidate, loader);
            }
            // 竞争失败：下一轮重新判定（命中/合并/重算），最多再试一次
        }
        // 极端竞争下仍拿不到槽位：直算但**不发布**，绝不返回空值（宁可多算一次，不可少给数据）
        scanCount.incrementAndGet();
        return new Outcome(require(loader), false, false);
    }

    /**
     * 按 `snapshotId` 反问缓存：调用方带着页头那份快照的 ID 来取切片时，
     * 若那份快照仍在缓存且未过期，就**回它那份**（哪怕已经跨过 5 分钟边界）。
     *
     * 这是设计 §4.1「`GET /v2/tabs/{tabKey}?snapshotId=...` 返回**同快照**的该 Tab 数据」
     * 的落地方式：跨窗口边界时，宁可回一份「略微过时但自洽」的快照，
     * 也不要让页头（窗口 A）与切片（窗口 B）两套数同时显示在屏幕上。
     */
    public Optional<InsightSnapshot> find(String snapshotId) {
        if (snapshotId == null || snapshotId.isBlank()) {
            return Optional.empty();
        }
        String key = bySnapshotId.get(snapshotId);
        if (key == null) {
            return Optional.empty();
        }
        Entry entry = entries.get(key);
        if (entry == null) {
            bySnapshotId.remove(snapshotId, key);
            return Optional.empty();
        }
        InsightSnapshot ready = entry.future().getNow(null);
        if (ready == null || !isFresh(entry)) {
            return Optional.empty();
        }
        if (!snapshotId.equals(ready.snapshotId())) {
            // 键被复用到另一份快照（例如同窗重算）：索引已失效，清掉
            bySnapshotId.remove(snapshotId, key);
            return Optional.empty();
        }
        hitCount.incrementAndGet();
        return Optional.of(ready);
    }

    /**
     * 全量失效（机器/测试路径）：让下一次 `resolve` 必然是 miss。
     *
     * ★ 刻意**不做**「就地删条目」的精细失效：refresh 的语义是「现在重算」，
     *   而并发中的读者应当继续拿到它们已经开始的那一份（一致性优先于新鲜度）。
     *   清空 `entries` 不会打断在途计算 —— 那些 future 仍会被等待者正常 `join`。
     */
    public void invalidateAll() {
        invalidatedCount.addAndGet(entries.size());
        entries.clear();
        bySnapshotId.clear();
        latestByLogicalKey.clear();
    }

    /**
     * 仅失效某个授权范围（B1-R03：refresh 只失效当前范围，不清他域缓存）。
     *
     * <p>人类 refresh 不得把其它账号/其它范围仍在读的快照一并清掉；键里的范围段
     * （`fingerprint@authorizationVersion`）使范围级失效成为结构性精确匹配。</p>
     */
    public void invalidateForScope(String scopeFingerprint, String authorizationVersion) {
        invalidateForScopeSuffix("|" + scopeFingerprint + "|" + (authorizationVersion == null ? "" : authorizationVersion));
    }

    public void invalidateForScopeSuffix(String suffix) {
        if (suffix == null || suffix.isEmpty()) {
            return;
        }
        List<String> doomed = new ArrayList<>();
        entries.forEach((key, entry) -> {
            if (key.endsWith(suffix)) {
                doomed.add(key);
            }
        });
        for (String key : doomed) {
            Entry entry = entries.remove(key);
            if (entry != null) {
                drop(key, entry);
                invalidatedCount.incrementAndGet();
            }
        }
        latestByLogicalKey.keySet().removeIf(k -> k.endsWith(suffix));
    }

    private Outcome compute(String key, String logicalKey, Entry entry, Supplier<InsightSnapshot> loader) {
        try {
            scanCount.incrementAndGet();
            InsightSnapshot snapshot = require(loader);
            entry.storedAt = clock.instant();
            entry.future().complete(snapshot);
            bySnapshotId.put(snapshot.snapshotId(), key);
            if (logicalKey != null) {
                latestByLogicalKey.put(logicalKey, entry);
            }
            evictIfNeeded();
            missCount.incrementAndGet();
            return new Outcome(snapshot, false, false);
        } catch (RuntimeException | Error failure) {
            // ★ 失败必须广播给合并等待者，并从缓存里摘掉 —— 否则失败会被记成一个「占位条目」，
            //   后续请求 join 到一个已失败的 future，永远拿不到数据。
            entry.future().completeExceptionally(failure);
            drop(key, entry);
            throw failure;
        }
    }

    private void drop(String key, Entry entry) {
        entries.remove(key, entry);
        // 同一个键下可能挂着多个历史 snapshotId（同窗重算会产生新 ID），必须一并清掉，
        // 否则 find() 会顺着索引拿到一个已经不在缓存里的键
        bySnapshotId.entrySet().removeIf(item -> key.equals(item.getValue()));
    }

    private boolean isFresh(Entry entry) {
        Instant storedAt = entry.storedAt();
        if (storedAt == null) {
            return false;
        }
        Duration effectiveTtl = entry.entryTtl() != null ? entry.entryTtl() : ttl;
        return Duration.between(storedAt, clock.instant()).compareTo(effectiveTtl) < 0;
    }

    private InsightSnapshot await(Entry entry) {
        try {
            return entry.future().join();
        } catch (CompletionException failure) {
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(cause);
        }
    }

    private static InsightSnapshot require(Supplier<InsightSnapshot> loader) {
        InsightSnapshot snapshot = loader.get();
        if (snapshot == null) {
            throw new IllegalStateException("快照计算返回了 null");
        }
        return snapshot;
    }

    /** 超上限时按「最早存入」淘汰。刚算完的条目一定最新，不会被自己淘汰掉。 */
    private void evictIfNeeded() {
        int excess = entries.size() - MAX_ENTRIES;
        if (excess <= 0) {
            return;
        }
        List<Map.Entry<String, Entry>> ordered = new ArrayList<>(entries.entrySet());
        ordered.sort(Comparator.comparing(
                item -> item.getValue().storedAt() == null ? Instant.EPOCH : item.getValue().storedAt()));
        for (int index = 0; index < excess && index < ordered.size(); index++) {
            Map.Entry<String, Entry> victim = ordered.get(index);
            if (entries.remove(victim.getKey(), victim.getValue())) {
                evictedCount.incrementAndGet();
            }
        }
    }

    /**
     * 诊断视图（`GET /v2/cache`）。
     *
     * ★ 为什么这个接口值得存在：`hitCount` / `scanCount` 是「七个 Tab 是否真的共用一份快照」
     *   的**运行时可观测量**。只靠单测里的 mock 调用计数，无法发现「有人新写了一个 Tab
     *   绕过共享快照直接 `build()`」之类的问题 —— 那时 mock 计数依然好看，线上扫描次数却翻倍。
     */
    public Map<String, Object> stats() {
        LinkedHashMap<String, Object> stats = new LinkedHashMap<>();
        stats.put("keyCount", entries.size());
        stats.put("hitCount", hitCount.get());
        stats.put("missCount", missCount.get());
        stats.put("mergedCount", mergedCount.get());
        stats.put("scanCount", scanCount.get());
        stats.put("evictedCount", evictedCount.get());
        stats.put("invalidatedCount", invalidatedCount.get());
        stats.put("ttlSeconds", ttl.toSeconds());
        stats.put("maxEntries", MAX_ENTRIES);
        stats.put("keys", List.copyOf(entries.keySet()));
        stats.put("note", "scanCount 是**全目录扫描次数**（每完成一次快照 +1）。"
                + "同一窗口下 overview + 七个 Tab 切片应只产生 1 次扫描；"
                + "若该数随 Tab 数量线性增长，说明有调用方绕开了共享快照。"
                + "mergedCount 是在途合并次数、hitCount 是命中次数，两者都**不**触发扫描。");
        return stats;
    }

    /**
     * 人类诊断视图（B1-R03）：只暴露**当前调用方范围**内的条目与键，不泄漏他域 keys/数量。
     *
     * <p>进程级计数器（hit/miss/scan 等）是运维聚合量，不含任何他域键名；条目数量与键名
     * 一律先按范围段过滤再返回。</p>
     */
    public Map<String, Object> statsForScope(String scopeFingerprint, String authorizationVersion) {
        return statsForScopeSuffix("|" + scopeFingerprint + "|" + (authorizationVersion == null ? "" : authorizationVersion));
    }

    public Map<String, Object> statsForScopeSuffix(String suffix) {
        List<String> ownKeys = entries.keySet().stream()
                .filter(key -> suffix != null && key.endsWith(suffix))
                .sorted()
                .toList();
        LinkedHashMap<String, Object> stats = new LinkedHashMap<>();
        stats.put("keyCount", ownKeys.size());
        stats.put("hitCount", hitCount.get());
        stats.put("missCount", missCount.get());
        stats.put("mergedCount", mergedCount.get());
        stats.put("scanCount", scanCount.get());
        stats.put("evictedCount", evictedCount.get());
        stats.put("invalidatedCount", invalidatedCount.get());
        stats.put("ttlSeconds", ttl.toSeconds());
        stats.put("maxEntries", MAX_ENTRIES);
        stats.put("keys", ownKeys);
        stats.put("scopeFiltered", true);
        stats.put("note", "诊断已按当前授权范围过滤：keys/keyCount 只包含本范围的缓存条目，"
                + "不跨范围泄漏。scanCount 是全目录扫描次数（每完成一次快照 +1）；"
                + "同一窗口下 overview + 七个 Tab 切片应只产生 1 次扫描。");
        return stats;
    }
}
