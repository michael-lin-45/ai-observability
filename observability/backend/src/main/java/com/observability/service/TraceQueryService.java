package com.observability.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.*;
import com.observability.ingest.OpenJiuwenCompletionPolicy;
import com.observability.ingest.ProcessAttributeReadPolicy;
import com.observability.model.Session;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Trace 查询服务 — 列表与详情同文件；指标查询在 {@code MetricsQueryService}。
 * 列表入口：{@link #listTracesPaginated}；详情入口：{@link #getTraceDetail}。
 */
@Slf4j
@Service
public class TraceQueryService {

    private record TraceStatusProjection(String statusCode, boolean retryRecovered) {}

    /**
     * 列表未传 from 时的查询起点。
     *
     * <p>★ 0915 裁决：**24h 周期只对「指标（metrics）」有效** —— trace 与 session 都是
     * **静态记录**，列表必须能按固定条数一路翻到表尾，不受时间窗约束。因此 from 缺省 =
     * 不限时间（{@link Instant#EPOCH}），即「全表静态分页」；只有显式传 from 才做区间过滤。
     *
     * <p>性能：全量走覆盖索引 {@code idx_spans_time_trace_op}，云端 22 万 span 实测
     * ~250-350ms，与带 24h 窗口同量级，可接受。原 24h 兜底常量随之废弃。
     */
    private static final Instant TRACE_WINDOW_FLOOR = Instant.EPOCH;

    /**
     * 带属性筛选（intent/session/user/status/agent）时，内存收集路径的候选 trace 池下限/上限。
     * 该路径需解析 attributes 跨 span 匹配、无法在 SQL 侧过滤，故先按时间倒序取 cap 条候选再筛。
     *
     * <p>★ cap 会**同时决定 {@code totalElements}**（= 筛选后命中条数）⇒ cap 过小会让分页总数偏小：
     * 实测 {@code limit=10}（cap=500）得 65 条、{@code limit=500}（cap=2000）得 138 条。
     * 放开全量后候选池必须显著大于表内业务 trace 数，故下限提到 {@link #TRACE_COLLECT_CAP_MIN}。
     */
    private static final int TRACE_COLLECT_CAP_MIN = 5000;
    private static final int TRACE_COLLECT_CAP_MAX = 20000;

    private final SpanRepository spanRepository;
    private final SessionRepository sessionRepository;
    private final SessionTurnRepository sessionTurnRepository;
    @Autowired(required=false)
    private com.observability.ingest.SystemDirectory systemDirectory;
    @Autowired(required=false)
    private com.observability.ingest.SourceCapabilityRegistry sourceCapabilities;
    @Autowired(required = false)
    private com.observability.ingest.GraphRunBindingRepository graphRunBindings;
    @Autowired(required = false)
    private com.observability.ingest.GraphRunExecutionRepository graphRunExecutions;
    @Autowired(required = false)
    private com.observability.ingest.GraphTopologyRepository graphTopologies;
    @Autowired(required = false)
    private com.observability.session.SessionFactEventRepository sessionFactEvents;
    @Autowired(required = false)
    private TraceRootFactBinding traceRootFactBinding;
    @Autowired(required = false)
    private CreditCardTraceBusinessProjection creditCardBusinessProjection;
    @Autowired(required = false)
    private AuxModelSummaryService auxModelSummaryService;
    private static final com.observability.ingest.IngestMaskingPolicy CONTENT_MASKING =
            new com.observability.ingest.IngestMaskingPolicy();
    private final RedisMetricsService redisMetrics;
    private final ObjectMapper objectMapper;
    private final SettingsService settingsService;
    @org.springframework.beans.factory.annotation.Value("${observability.trace.candidate-projection-enabled:true}")
    private boolean candidateProjectionEnabled = true;

    public TraceQueryService(SpanRepository spanRepository,
                              SessionRepository sessionRepository,
                              SessionTurnRepository sessionTurnRepository,
                              RedisMetricsService redisMetrics,
                              ObjectMapper objectMapper) {
        this(spanRepository, sessionRepository, sessionTurnRepository, redisMetrics, objectMapper, null);
    }

    @Autowired
    public TraceQueryService(SpanRepository spanRepository,
                              SessionRepository sessionRepository,
                              SessionTurnRepository sessionTurnRepository,
                              RedisMetricsService redisMetrics,
                              ObjectMapper objectMapper,
                              SettingsService settingsService) {
        this.spanRepository = spanRepository;
        this.sessionRepository = sessionRepository;
        this.sessionTurnRepository = sessionTurnRepository;
        this.redisMetrics = redisMetrics;
        this.objectMapper = objectMapper;
        this.settingsService = settingsService;
    }

    /**
     * 查询 Trace 列表（按最近开始时间排序）
     *
     * <p>读路径必须带服务端解析出的授权集合：请求参数只能收窄、不能放宽（R-41 / I-14）。
     */
    @org.springframework.transaction.annotation.Transactional(readOnly = true,
            isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<TraceListVO> listTraces(Instant from, String intent, String sessionId,
                                         String userId, String statusCode, int limit,
                                         SystemQueryScope scope) {
        return listTraces(from, intent, sessionId, userId, statusCode, null, null, limit, scope);
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true,
            isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<TraceListVO> listTraces(Instant from, String intent, String sessionId,
                                         String userId, String statusCode,
                                         String traceId, String agent, int limit,
                                         SystemQueryScope scope) {
        if (from == null) from = TRACE_WINDOW_FLOOR;
        if (limit <= 0) limit = 50;

        List<String> readable = readableSystems(scope);
        if (readable.isEmpty()) {
            // 无授权系统 ⇒ 读不到任何东西，绝不回退成「全部系统」。
            return List.of();
        }
        List<TraceListVO> all = collectTraceListVOs(from, intent, sessionId, userId, statusCode,
                traceId, agent, limit, readable);
        sortTracesByTimestampDesc(all);
        if (all.size() > limit) {
            all = all.subList(0, limit);
        }
        fillMissingUserIds(all, null);
        return all;
    }

    /**
     * Trace list with pagination - collects all filtered results then slices by page/size.
     *
     * <p>★ 0915 裁决：trace 是**静态记录**（24h 周期只对指标有效）⇒ from 缺省即全表静态分页，
     * 分页必须能按固定 size 一路翻到表尾，totalElements 为全表业务 trace 数、不得被窗口或
     * 候选池 cap 截断（否则前端"下一条"会在中途判定到底而卡住/空白）。
     *
     * <p>★ 本切面的 totalElements / totalPages 都是**授权集合内**的业务 trace 数：收窄发生在 SQL 侧，
     * 因此翻页口径与列表内容一致，不会出现「总数是别人的、content 是自己的」。
     */
    @org.springframework.transaction.annotation.Transactional(readOnly = true,
            isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String, Object> listTracesPaginated(Instant from, String intent, String sessionId,
                                                    String userId, String statusCode,
                                                    String traceId, String agent, int limit,
                                                    int page, int size, SystemQueryScope scope) {
        final Instant requestedFrom = from;
        if (from == null) from = TRACE_WINDOW_FLOOR;
        if (size <= 0) size = 10;
        if (size > 200) size = 200;
        if (page < 0) page = 0;
        if (limit <= 0) limit = 500;

        // 授权集合在任何一次库访问之前解析：显式 systemKey 落在授权外直接抛 AccessDeniedException，
        // 由控制器原样上抛换 403 + 审计（不查库，也就无从「先查了再筛」）。
        List<String> readable = readableSystems(scope);

        Map<String, Object> appliedFilters = new LinkedHashMap<>();
        if (requestedFrom != null) appliedFilters.put("from", requestedFrom.toString());
        if (isPresent(intent)) appliedFilters.put("intent", intent.trim());
        if (isPresent(sessionId)) appliedFilters.put("sessionId", sessionId.trim());
        if (isPresent(userId)) appliedFilters.put("userId", userId.trim());
        if (isPresent(statusCode)) appliedFilters.put("statusCode", statusCode.trim());
        if (isPresent(traceId)) appliedFilters.put("traceId", traceId.trim());
        if (isPresent(agent)) appliedFilters.put("agent", agent.trim());

        if (readable.isEmpty()) {
            // 空授权 ⇒ 空页且 applied_systems 为空数组；不查库、不伪装成「无数据所以全给你」。
            return traceListEnvelope(List.of(), 0, 0, page, size, appliedFilters, List.of());
        }

        // 0910 性能整改：无筛选（进页默认态）走 SQL 侧分页快路径。旧行为每次都把全部业务
        // trace 的 span（含大 attributes JSON，实测 411 trace / ~1.5 万 span / 3.7s）
        // 全量载入内存建 VO 后再切一页 10 条；intent/session/user/status/agent 筛选需解析
        // attributes 跨 span 匹配，保留全量收集路径。
        // 0915：快路径的 COUNT(*) OVER() 天然给全表业务 trace 总数，放开窗口后无需改动；
        // 筛选路径的 total 依赖 collectTraceListVOs 的候选池 cap，见该方法内注释。
        // ★ 快路径也必须吃同一个授权集合：默认进页「不带任何筛选条件」正是最容易漏掉的口子。
        boolean hasAttributeFilter = (intent != null && !intent.isBlank())
                || (sessionId != null && !sessionId.isBlank())
                || (userId != null && !userId.isBlank())
                || (statusCode != null && !statusCode.isBlank())
                || (agent != null && !agent.isBlank());
        if ((traceId == null || traceId.isBlank()) && !hasAttributeFilter) {
            return listTracesPageBySql(from, page, size, readable, appliedFilters);
        }

        List<TraceListVO> all = collectTraceListVOs(from, intent, sessionId, userId, statusCode,
                traceId, agent, limit, readable);
        sortTracesByTimestampDesc(all);

        int total = all.size();
        int totalPages = (int) Math.ceil((double) total / size);
        int fromIdx = page * size;
        int toIdx = Math.min(fromIdx + size, total);
        List<TraceListVO> pageContent = (fromIdx < total)
                ? new ArrayList<>(all.subList(fromIdx, toIdx))
                : new ArrayList<>();
        // 仅对当前页切片补全缺失 userId，避免对筛选命中的数百/数千条全量做二次查库
        fillMissingUserIds(pageContent, null);

        return traceListEnvelope(pageContent, total, totalPages, page, size, appliedFilters, readable);
    }

    /** 列表分页 envelope：两条路径（SQL 快路径 / 内存收集路径）共用同一形状，含 applied_* 回执。 */
    private static Map<String, Object> traceListEnvelope(List<TraceListVO> content, int totalElements,
                                                          int totalPages, int page, int size,
                                                          Map<String, Object> appliedFilters,
                                                          List<String> appliedSystems) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", content);
        result.put("totalElements", totalElements);
        result.put("totalPages", totalPages);
        result.put("number", page);
        result.put("size", size);
        result.put("applied_filters", appliedFilters);
        result.put("applied_systems", appliedSystems);
        return result;
    }

    /**
     * The systems this query may read: the authorized range, optionally narrowed by an explicit
     * request key. A key outside the grant is refused rather than widened (R-41, I-14) — same
     * semantics as the log vertical slice's {@code LogQueryService#readableSystems}.
     */
    private static List<String> readableSystems(SystemQueryScope scope) {
        return scope == null ? List.of() : scope.readableSystemKeys();
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * 无筛选列表的 SQL 分页快路径：一条查询取「一页 traceId + 总数」（0910 性能整改），
     * 仅加载页内 trace 的 span 建 VO（页大小 10 → span 加载量从 ~1.5 万降到 ~数百）。
     *
     * <p>0915：因 trace 是静态记录，from 缺省为 {@link #TRACE_WINDOW_FLOOR}（= 全表），
     * 查询走覆盖索引 {@code idx_spans_time_trace_op}，云端 22 万 span 实测 ~250-350ms。
     * 快路径的 total 由 {@code COUNT(*) OVER()} 给出，等于**授权系统内**的业务 trace 数，
     * **不受候选池 cap 影响**；收窄谓词在 SQL 侧，页内 span 装载同样只按这些 traceId 取。
     */
    private Map<String, Object> listTracesPageBySql(Instant from, int page, int size,
                                                    List<String> readable,
                                                    Map<String, Object> appliedFilters) {
        List<TraceListVO> pageContent = new ArrayList<>();
        long total = 0;
        Map<String, Optional<String>> producerSystemCache = new HashMap<>();
        TrustedRootExclusion exclusion = computeExcludedTrustedRoots(from, readable, producerSystemCache);
        Set<String> excluded = exclusion.excludedTraceIds();
        NativeListMatches nativeMatches = findNativeListMatches(from, readable);
        List<Object[]> pageRows = queryBusinessTracePage(from, size, page * size, readable, excluded, nativeMatches);
        if (pageRows.isEmpty() && page > 0) {
            // 页码越界（前端翻页按钮不会到达）：回查第 0 页仅取真实 total，保持 envelope 契约
            List<Object[]> firstRows = queryBusinessTracePage(from, 1, 0, readable, excluded, nativeMatches);
            if (!firstRows.isEmpty()) {
                total = ((Number) firstRows.get(0)[1]).longValue();
            }
        }
        if (!pageRows.isEmpty()) {
            total = ((Number) pageRows.get(0)[1]).longValue();
            List<String> traceIds = new ArrayList<>(pageRows.size());
            for (Object[] row : pageRows) {
                traceIds.add((String) row[0]);
            }
            Map<String, List<SpanEntity>> spansByTrace = new HashMap<>();
            List<String> missingIds = new ArrayList<>();
            Map<String, List<SpanEntity>> preloaded = exclusion.preloadedSpans();
            for (String tid : traceIds) {
                List<SpanEntity> cached = preloaded == null ? null : preloaded.get(tid);
                if (cached != null) {
                    spansByTrace.put(tid, cached);
                } else {
                    missingIds.add(tid);
                }
            }
            if (!missingIds.isEmpty()) {
                spansByTrace.putAll(onlyFullyOwnedTraces(
                        groupSpansByTrace(spanRepository.findByTraceIdIn(missingIds)), readable));
            }
            final TrustedRootContext[] lazyCtx = {exclusion.pageContext()};
            java.util.function.Supplier<TrustedRootContext> ctxSupplier = () -> {
                if (lazyCtx[0] == null) {
                    lazyCtx[0] = buildTrustedRootContext(traceIds, producerSystemCache);
                }
                return lazyCtx[0];
            };
            for (String tid : traceIds) {
                List<SpanEntity> spans = spansByTrace.get(tid);
                if (spans == null || spans.isEmpty()) continue;
                spans.sort(Comparator.comparing(SpanEntity::getStartTime,
                        Comparator.nullsLast(Comparator.naturalOrder())));
                TraceListVO vo = buildTraceListVOFromSpans(spans, ctxSupplier, nativeMatches);
                if (vo != null) pageContent.add(vo);
            }
            fillMissingUserIds(pageContent, spansByTrace, producerSystemCache);
            // SpanDurationNormalizer 可能微调 start_time，按 VO 时间戳重排一次对齐旧口径
            sortTracesByTimestampDesc(pageContent);
        }

        return traceListEnvelope(pageContent, (int) Math.min(total, Integer.MAX_VALUE),
                (int) Math.ceil((double) total / size), page, size, appliedFilters, readable);
    }

    private List<Object[]> queryBusinessTracePage(Instant from, int limit, int offset,
                                                  List<String> readable, Set<String> excluded,
                                                  NativeListMatches nativeMatches) {
        if (!nativeMatches.runs().isEmpty()) {
            var scope = nativeMatches.scope();
            // An empty string cannot be a native trace ID or an existing valid business Trace ID.
            var exclusions = excluded.isEmpty() ? Set.of("") : excluded;
            return candidateProjectionEnabled
                    ? spanRepository.findProjectedTracePageWithNative(from, limit, offset, readable,
                            scope.system(), scope.registration(), nativeMatches.runs().keySet(), exclusions)
                    : spanRepository.findLegacyTracePageWithNative(from, limit, offset, readable,
                            scope.system(), scope.registration(), nativeMatches.runs().keySet(), exclusions);
        }
        if (excluded == null || excluded.isEmpty()) {
            return candidateProjectionEnabled
                    ? spanRepository.findBusinessTracePageSince(from, limit, offset, readable)
                    : spanRepository.findBusinessTracePageSinceLegacy(from, limit, offset, readable);
        }
        return candidateProjectionEnabled
                ? spanRepository.findBusinessTracePageSinceExcluding(from, limit, offset, readable, excluded)
                : spanRepository.findBusinessTracePageSinceLegacyExcluding(from, limit, offset, readable, excluded);
    }

    private record NativeListRun(String owner, String name, String status, int spanCount,
                                 NativeTiming timing, NativeModelSummary models) {}

    private record NativeListMatches(DifyNativeRunResolver.ListScope scope, Map<String, NativeListRun> runs) {
        static NativeListMatches empty() { return new NativeListMatches(null, Map.of()); }
    }

    private NativeListMatches findNativeListMatches(Instant from, List<String> readable) {
        if (difyNativeRuns == null) return NativeListMatches.empty();
        var scopeOpt = difyNativeRuns.listScope(readable);
        if (scopeOpt.isEmpty()) return NativeListMatches.empty();
        var scope = scopeOpt.get();
        var ids = spanRepository.findNativeTraceCandidates(scope.system(), scope.registration(), from);
        Map<String, NativeListRun> runs = new HashMap<>();
        for (int start = 0; start < ids.size(); start += 200) {
            var spansByTrace = onlyFullyOwnedTraces(groupSpansByTrace(spanRepository.findByTraceIdIn(
                    ids.subList(start, Math.min(start + 200, ids.size())))), readable);
            for (var trace : spansByTrace.entrySet()) {
                var run = nativeListRun(trace.getKey(), trace.getValue());
                if (run != null) runs.put(trace.getKey(), run);
            }
        }
        return new NativeListMatches(scope, runs);
    }

    private NativeListRun nativeListRun(String traceId, List<SpanEntity> spans) {
        if (difyNativeRuns == null || !difyNativeRuns.nativeTrace(spans) || hasUnsafeSpanIdentity(spans)) return null;
        var link = difyNativeRuns.resolve(traceId, spans).orElse(null);
        if (link == null || !safeNativeLink(link)) return null;
        var topology = nativeTopology(link.binding());
        if (!trustedNativeTopology(link.binding(), topology)) return null;
        NativeTiming timing = nativeTiming(spans, link.workflowSpanId());
        return new NativeListRun(link.workflowSpanId(), link.binding().getGraphId(),
                link.binding().getSourceStatus(), spans.size(), timing, nativeModelSummary(spans, link, timing));
    }

    private boolean safeNativeLink(DifyNativeRunResolver.Link link) {
        return safeGraphIdentity(link.binding().getGraphId()) && safeGraphIdentity(link.run())
                && link.rows().stream().allMatch(row -> safeGraphIdentity(row.getExecutionId())
                    && safeGraphIdentity(row.getNodeId()) && safeGraphIdentity(row.getPredecessorNodeId()));
    }

    private com.observability.ingest.GraphTopology nativeTopology(com.observability.ingest.GraphRunBinding binding) {
        if (graphTopologies == null) return null;
        return graphTopologies.findBySystemKeyAndGraphIdAndContentHash(
                        binding.getSystemKey(), binding.getGraphId(), binding.getContentHash())
                .filter(row -> binding.getSystemKey().equals(row.getSystemKey())
                        && Objects.equals(binding.getGraphId(), row.getGraphId())
                        && Objects.equals(binding.getContentHash(), row.getContentHash())
                        && binding.getRevision() == row.getRevision())
                .orElse(null);
    }

    private boolean trustedNativeTopology(com.observability.ingest.GraphRunBinding binding,
                                          com.observability.ingest.GraphTopology topology) {
        return topology != null && binding.getRevision() > 0
                && "workflow_snapshot".equals(topology.getTopologySource())
                && Objects.equals(binding.getDifyWorkflowVersion(), topology.getDifyWorkflowVersion())
                && !com.observability.ingest.GraphIdentitySafety.hasUnsafeDefinition(topology.getDefinitionJson(), objectMapper)
                && matchesNativeDefinition(binding, topology.getDefinitionJson());
    }

    private static boolean safeGraphIdentity(String key) {
        return !com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(key);
    }

    private record TrustedRootExclusion(Set<String> excludedTraceIds,
                                        Map<String, List<SpanEntity>> preloadedSpans,
                                        TrustedRootContext pageContext) {}

    /**
     * D8 SQL/VO consistency reconciliation: evaluates only the narrow bank workflow.input candidate set
     * against the exact same {@link #resolveTrustedBusinessEntryRoot} predicate used by exact-ID and VO
     * assembly, ensuring invalid legacy NULL rows, conflicting receipts, unregistered producers, and
     * cross-domain traces (when both domains are readable) are excluded before GROUP BY and COUNT(*) OVER().
     */
    private TrustedRootExclusion computeExcludedTrustedRoots(Instant from,
                                                             List<String> readable,
                                                             Map<String, Optional<String>> producerSystemCache) {
        if (!readable.contains(com.observability.ingest.BankInputExecutionIdentity.SYSTEM)) {
            return new TrustedRootExclusion(Set.of(), null, null);
        }
        List<String> rawCandidates = candidateProjectionEnabled
                ? spanRepository.findProjectedTrustedEntryCandidateTraceIdsSince(from)
                : spanRepository.findLegacyTrustedEntryCandidateTraceIdsSince(from);
        if (rawCandidates == null || rawCandidates.isEmpty()) {
            return new TrustedRootExclusion(Set.of(), null, null);
        }
        List<String> candidateIds = new ArrayList<>(new LinkedHashSet<>(rawCandidates));
        final int batchSize = 200;
        Set<String> excluded = new LinkedHashSet<>();
        Map<String, List<SpanEntity>> singleBatchSpans = null;
        TrustedRootContext singleBatchCtx = null;
        boolean singleBatch = candidateIds.size() <= batchSize;
        for (int start = 0; start < candidateIds.size(); start += batchSize) {
            List<String> batchIds = candidateIds.subList(start, Math.min(start + batchSize, candidateIds.size()));
            Map<String, List<SpanEntity>> batchSpans = onlyFullyOwnedTraces(
                    groupSpansByTrace(spanRepository.findByTraceIdIn(batchIds)), readable);
            TrustedRootContext batchCtx = buildTrustedRootContext(batchIds, producerSystemCache);
            for (String tid : batchIds) {
                List<SpanEntity> spans = batchSpans.get(tid);
                if (spans == null || spans.isEmpty()) continue;
                boolean hasBusiness = false;
                for (SpanEntity s : spans) {
                    if (isListBusinessSpan(s)) {
                        hasBusiness = true;
                        break;
                    }
                }
                if (!hasBusiness && resolveTrustedBusinessEntryRoot(spans, batchCtx) == null) {
                    excluded.add(tid);
                }
            }
            if (singleBatch) {
                singleBatchSpans = batchSpans;
                singleBatchCtx = batchCtx;
            }
        }
        return new TrustedRootExclusion(excluded, singleBatchSpans, singleBatchCtx);
    }

    /**
     * All-or-nothing cross-system trace ownership guard (Topic 87 §4.2, B09):
     * a trace is visible if and only if EVERY span of that trace belongs to a non-blank
     * {@code systemKey} inside {@code readable}. Any trace with even one foreign or unscoped span
     * is excluded entirely rather than partially projected.
     */
    private static Map<String, List<SpanEntity>> onlyFullyOwnedTraces(
            Map<String, List<SpanEntity>> spansByTrace, List<String> readable) {
        Set<String> readableSet = new HashSet<>(readable);
        Map<String, List<SpanEntity>> owned = new HashMap<>();
        for (Map.Entry<String, List<SpanEntity>> entry : spansByTrace.entrySet()) {
            List<SpanEntity> spans = entry.getValue();
            if (spans == null || spans.isEmpty()) continue;
            boolean allOwned = true;
            for (SpanEntity span : spans) {
                String sk = span.getSystemKey();
                if (sk == null || sk.isBlank() || !readableSet.contains(sk)) {
                    allOwned = false;
                    break;
                }
            }
            if (allOwned) {
                owned.put(entry.getKey(), spans);
            }
        }
        return owned;
    }

    private Map<String, List<SpanEntity>> groupSpansByTrace(List<SpanEntity> allSpans) {
        Map<String, List<SpanEntity>> spansByTrace = new HashMap<>();
        for (SpanEntity s : allSpans) {
            spansByTrace.computeIfAbsent(s.getTraceId(), k -> new ArrayList<>()).add(s);
        }
        return spansByTrace;
    }

    private void sortTracesByTimestampDesc(List<TraceListVO> vos) {
        vos.sort((a, b) -> {
            if (a.getTimestamp() == null && b.getTimestamp() == null) {
                return Comparator.nullsLast(String::compareTo).compare(a.getTraceId(), b.getTraceId());
            }
            if (a.getTimestamp() == null) return 1;
            if (b.getTimestamp() == null) return -1;
            int cmp = b.getTimestamp().compareTo(a.getTimestamp());
            if (cmp != 0) return cmp;
            return Comparator.nullsLast(String::compareTo).compare(a.getTraceId(), b.getTraceId());
        });
    }

    /**
     * 批量补全缺失 userId：优先复用已装载的 spansByTrace（零额外 spans 查库），
     * 再按本页候选 sessionId 一次批量查询 sessions 表并按 (systemKey, producer, sessionId)
     * 三元组精确匹配，消除逐 trace N+1 查询。
     */
    private void fillMissingUserIds(List<TraceListVO> vos, Map<String, List<SpanEntity>> spansByTrace) {
        fillMissingUserIds(vos, spansByTrace, new HashMap<>());
    }

    private void fillMissingUserIds(List<TraceListVO> vos, Map<String, List<SpanEntity>> spansByTrace,
                                    Map<String, Optional<String>> producerSystemCache) {
        if (vos == null || vos.isEmpty()) return;
        List<TraceListVO> missing = new ArrayList<>();
        for (TraceListVO vo : vos) {
            if (vo.getSessionId() != null && !vo.getSessionId().isBlank()
                    && !"未采集".equals(vo.getSessionId())
                    && (vo.getUserId() == null || vo.getUserId().isBlank())) {
                missing.add(vo);
            }
        }
        if (missing.isEmpty()) return;

        Map<TraceListVO, com.observability.session.SessionIdentity> identities = new LinkedHashMap<>();
        for (TraceListVO vo : missing) {
            List<SpanEntity> ownSpans = null;
            if (spansByTrace != null) {
                List<SpanEntity> cached = spansByTrace.get(vo.getTraceId());
                if (cached != null) {
                    ownSpans = cached.stream()
                            .filter(s -> Objects.equals(s.getSystemKey(), vo.getSystemKey()))
                            .toList();
                }
            }
            if (ownSpans == null) {
                ownSpans = spanRepository.findByTraceIdAndSystemKeyOrderByStartTimeAsc(
                        vo.getTraceId(), vo.getSystemKey());
            }
            var identity = trustedSessionIdentity(ownSpans, vo.getSessionId(), producerSystemCache);
            if (identity != null) {
                identities.put(vo, identity);
            }
        }
        if (identities.isEmpty()) return;

        if (identities.size() == 1) {
            var entry = identities.entrySet().iterator().next();
            var id = entry.getValue();
            sessionRepository.findBySystemKeyAndProducerAndSessionId(
                    id.systemKey(), id.producer(), id.sessionId())
                    .ifPresent(s -> entry.getKey().setUserId(s.getUserId()));
            return;
        }

        Set<String> sessionIds = new LinkedHashSet<>();
        for (var id : identities.values()) {
            sessionIds.add(id.sessionId());
        }
        List<Session> sessions = sessionRepository.findBySessionIdIn(sessionIds);
        if (sessions == null || sessions.isEmpty()) return;
        Map<com.observability.session.SessionIdentity, String> userByIdentity = new HashMap<>();
        for (Session s : sessions) {
            if (s.getSystemKey() != null && s.getProducer() != null && s.getSessionId() != null
                    && s.getUserId() != null && !s.getUserId().isBlank()) {
                userByIdentity.put(
                        com.observability.session.SessionIdentity.of(s.getSystemKey(), s.getProducer(), s.getSessionId()),
                        s.getUserId());
            }
        }
        for (var entry : identities.entrySet()) {
            String uid = userByIdentity.get(entry.getValue());
            if (uid != null) {
                entry.getKey().setUserId(uid);
            }
        }
    }

    /** A multi-service trace may join only through an explicitly registered entry producer. */
    com.observability.model.SessionTurn exactEntryTurn(List<SpanEntity> spans, String traceId, String sessionId) {
        if (systemDirectory == null || isBlank(sessionId) || "未采集".equals(sessionId) || isBlank(traceId)) return null;
        Map<String, SpanEntity> indexed = new HashMap<>();
        SpanEntity entry = null;
        for (SpanEntity span : spans) {
            if (!traceId.equals(span.getTraceId()) || isBlank(span.getSpanId())
                    || indexed.put(span.getSpanId(), span) != null) return null;
            if (isBlank(span.getParentSpanId()) || span.getParentSpanId().chars().allMatch(c -> c == '0')) {
                if (entry != null) return null;
                entry = span;
            }
        }
        if (entry == null || !"SERVER".equals(entry.getKind())) return null;
        String producer = entry.getServiceName(), system = entry.getSystemKey();
        var root = parseAttributes(entry.getAttributes());
        String turnId = root.get("turn.id");
        if (isBlank(producer) || isBlank(system) || isBlank(turnId) || !producer.equals(root.get("obs.producer"))
                || !sessionId.equals(root.get("session.id"))
                || systemDirectory.systemKeyForProducer(producer).filter(system::equals).isEmpty()) return null;
        var owners = systemDirectory.systems().stream().filter(s -> s.resourceServiceNames().contains(producer)).toList();
        if (owners.size() != 1 || !system.equals(owners.get(0).systemKey()) || !"ACTIVE".equals(owners.get(0).status())) return null;
        Set<String> connected = new LinkedHashSet<>(Set.of(entry.getSpanId()));
        for (SpanEntity span : spans) {
            if (!system.equals(span.getSystemKey())) return null;
            Set<String> path = new LinkedHashSet<>();
            for (SpanEntity cursor = span; !connected.contains(cursor.getSpanId()); ) {
                if (!path.add(cursor.getSpanId())) return null;
                cursor = indexed.get(cursor.getParentSpanId());
                if (cursor == null) return null;
            }
            connected.addAll(path);
            if (isBlank(span.getAttributes())) continue;
            try {
                var data = objectMapper.readTree(span.getAttributes());
                if (!data.isObject()) return null;
                for (String key : List.of("session.id", "session_id", "sessionId", "openjiuwen.session_id",
                        "turn.id", "turn_id", "turnId", "obs.producer")) {
                    String expected = key.equals("obs.producer") ? producer : key.startsWith("turn") ? turnId : sessionId;
                    if (data.has(key) && !expected.equals(data.get(key).textValue())) return null;
                }
            } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) { return null; }
        }
        var turns = sessionTurnRepository.findBySystemKeyAndProducerAndSessionIdAndTraceId(system, producer, sessionId, traceId);
        if (turns == null || turns.size() != 1) return null;
        var turn = turns.get(0);
        return turnId.equals(turn.getTurnId()) && sessionId.equals(turn.getSessionId()) && traceId.equals(turn.getTraceId())
                && producer.equals(turn.getProducer()) && system.equals(turn.getSystemKey()) ? turn : null;
    }

    private com.observability.session.SessionIdentity trustedSessionIdentity(List<SpanEntity> spans,String sessionId) {
        return trustedSessionIdentity(spans, sessionId, null);
    }

    private com.observability.session.SessionIdentity trustedSessionIdentity(
            List<SpanEntity> spans, String sessionId, Map<String, Optional<String>> producerSystemCache) {
        if(systemDirectory==null || sessionId==null || sessionId.isBlank() || "未采集".equals(sessionId)) return null;
        Set<String> systems=systemKeysOf(spans);
        if(systems.size()!=1) return null;
        String system=systems.iterator().next();
        Set<String> producers=new LinkedHashSet<>();
        for(SpanEntity span:spans) {
            Map<String,String> attrs=parseAttributes(span.getAttributes());
            String resource=span.getServiceName();
            if(resource==null || !lookupSystemKeyForProducer(resource, producerSystemCache).filter(system::equals).isPresent()) return null;
            String explicit=attrs.get("obs.producer");
            if(explicit!=null && !explicit.isBlank()) {
                if(!lookupSystemKeyForProducer(explicit, producerSystemCache).filter(system::equals).isPresent()) return null;
                if(!explicit.equals(resource)) return null;
                producers.add(explicit);
            } else if(span.getServiceName()!=null && lookupSystemKeyForProducer(span.getServiceName(), producerSystemCache)
                    .filter(system::equals).isPresent()) producers.add(span.getServiceName());
        }
        return producers.size()==1 ? com.observability.session.SessionIdentity.of(system,producers.iterator().next(),sessionId) : null;
    }

    private Optional<String> lookupSystemKeyForProducer(String producer,
                                                        Map<String, Optional<String>> producerSystemCache) {
        if (systemDirectory == null || producer == null) return Optional.empty();
        if (producerSystemCache == null) return systemDirectory.systemKeyForProducer(producer);
        return producerSystemCache.computeIfAbsent(producer, systemDirectory::systemKeyForProducer);
    }


    /**
     * 详情的对象级授权（L-2）：按 traceId 取行后，校验这条 trace 的 {@code system_key}
     * 是否<strong>整体</strong>落在调用者的授权集合内。
     *
     * <p>口径：
     * <ul>
     *   <li>授权内 ⇒ {@link TraceDetailAccess#found}；</li>
     *   <li>不存在 ⇒ 无详情；越权 ⇒ 同样无详情，只在 {@code deniedSystemKey} 上带出被拒系统供审计。
     *       两者对客户端呈现完全一致的形态（真实 HTTP 404 + 同一响应体），防 traceId 枚举；</li>
     *   <li>跨系统串链（同一条 trace 同时含多个系统的 span）按「读不到」处理：详情会把整条
     *       Span 树、IO、瀑布图一次性端出，部分投影等于泄漏另一半，故宁可 404。</li>
     * </ul>
     * 内部异常不在这里吞：原样上抛由控制器归 5xx，与 404 可区分。
     */
    public TraceDetailAccess findTraceDetailForRead(String traceId, SystemQueryScope scope) {
        List<SpanEntity> spans = spanRepository.findByTraceIdOrderByStartTimeAsc(traceId);
        if (spans.isEmpty()) {
            return TraceDetailAccess.notFound();
        }
        List<String> readable = readableSystems(scope);
        for (SpanEntity span : spans) {
            if (span.getSystemKey() == null || span.getSystemKey().isBlank()) {
                return TraceDetailAccess.outOfScope("UNKNOWN_SYSTEM");
            }
        }
        Set<String> systems = systemKeysOf(spans);
        if (!readable.containsAll(systems)) {
            String denied = systems.stream().filter(key -> !readable.contains(key)).findFirst().orElse(null);
            return TraceDetailAccess.outOfScope(denied);
        }
        return TraceDetailAccess.found(assembleTraceDetail(traceId, spans));
    }

    /**
     * 这条 trace 实际落在哪些系统（摄入侧允许一个 traceId 跨系统，见 OtlpParserService 的
     * CROSS_SYSTEM_TRACE 对账），去重并保持出现顺序，供授权校验与审计取「第一个不可读的系统」。
     */
    private static Set<String> systemKeysOf(List<SpanEntity> spans) {
        Set<String> keys = new LinkedHashSet<>();
        for (SpanEntity span : spans) {
            String systemKey = span.getSystemKey();
            if (systemKey != null && !systemKey.isBlank()) {
                keys.add(systemKey);
            }
        }
        return keys;
    }

    /**
     * 详情读授权结果。{@code detail} 为空即「取不到」；{@code deniedSystemKey} 只用于 web 层写审计
     * （被拒的是哪个系统），<strong>不得</strong>出现在响应体里，否则越权与不存在又可被区分。
     */
    public record TraceDetailAccess(TraceDetailVO detail, String deniedSystemKey) {

        public static TraceDetailAccess notFound() {
            return new TraceDetailAccess(null, null);
        }

        public static TraceDetailAccess outOfScope(String deniedSystemKey) {
            return new TraceDetailAccess(null, deniedSystemKey);
        }

        public static TraceDetailAccess found(TraceDetailVO detail) {
            return new TraceDetailAccess(detail, null);
        }

        public boolean isFound() {
            return detail != null;
        }
    }

    /**
     * Get Trace detail（投影逻辑，不含授权）。
     *
     * <p>★ 刻意保持<strong>包级可见</strong>：web 层拿不到它，只能通过
     * {@link #findTraceDetailForRead} 取详情，避免「先投影再忘记鉴权」的旁路。
     * 未知 traceId 仍返回空详情及不可用耗时，
     * 该兜底只服务于同包内的投影测试，不构成 HTTP 响应路径。
     */
    TraceDetailVO getTraceDetail(String traceId) {
        return assembleTraceDetail(traceId, spanRepository.findByTraceIdOrderByStartTimeAsc(traceId));
    }

    private static boolean hasValidDuration(SpanEntity span) {
        return (span.getClockSkewReason() == null || span.getClockSkewReason().isBlank())
                && span.getDurationMs() != null && span.getDurationMs() >= 0
                && (span.getStartTime() == null || span.getEndTime() == null
                    || !span.getEndTime().isBefore(span.getStartTime()));
    }

    private static boolean hasNoParent(SpanEntity span) {
        String parent = span.getParentSpanId();
        return parent == null || parent.isBlank() || parent.chars().allMatch(c -> c == '0');
    }

    private record TraceDuration(Long milliseconds, String reason) {
        String status() { return milliseconds == null ? "UNAVAILABLE" : "AVAILABLE"; }
    }

    /** Raw span duration is not necessarily eligible E2E evidence. Shared by list/detail. */
    private static TraceDuration resolveTraceDuration(List<SpanEntity> chainSpans) {
        SpanEntity root = chainSpans.stream().filter(TraceQueryService::hasNoParent).findFirst().orElse(null);
        if (root != null && hasValidDuration(root)) {
            return new TraceDuration(root.getDurationMs(), "ROOT_DURATION");
        }
        Long start = null;
        Long end = null;
        for (SpanEntity span : chainSpans) {
            if (!hasValidDuration(span) || span.getStartTime() == null || span.getEndTime() == null) continue;
            String operation = span.getOperationName();
            if (operation == null || !(operation.startsWith("L0:") || operation.startsWith("L0-")
                    || operation.startsWith("L1") || operation.startsWith("L2:") || operation.startsWith("L2-")
                    || operation.startsWith("llm:") || operation.startsWith("agent.graph.run "))) continue;
            start = start == null ? span.getStartTime().toEpochMilli() : Math.min(start, span.getStartTime().toEpochMilli());
            end = end == null ? span.getEndTime().toEpochMilli() : Math.max(end, span.getEndTime().toEpochMilli());
        }
        if (start != null && end != null && end >= start) return new TraceDuration(end - start, "BUSINESS_ENVELOPE");
        boolean skew = chainSpans.stream().anyMatch(span -> span.getClockSkewReason() != null && !span.getClockSkewReason().isBlank()
                || span.getDurationMs() != null && span.getDurationMs() < 0);
        return new TraceDuration(null, skew ? "CLOCK_SKEW" : "WAITING_SOURCE");
    }

    private record NativeTiming(Long start, TraceDuration duration) {}

    /** The publisher can finish before async workflow execution even begins. */
    private static NativeTiming nativeTiming(List<SpanEntity> spans, String workflowSpanId) {
        var legacyDelivery = DifyAsyncTiming.legacyDelivery(spans, workflowSpanId);
        Long start = null;
        Long end = null;
        boolean clockSkew = false;
        boolean workflowTimed = false;
        for (var span : spans) {
            if (span.getStartTime() != null) {
                long millis = span.getStartTime().toEpochMilli();
                start = start == null ? millis : Math.min(start, millis);
            }
            if (span.getClockSkewReason() != null && !span.getClockSkewReason().isBlank()
                    && !legacyDelivery.contains(span.getSpanId())
                    || span.getDurationMs() != null && span.getDurationMs() < 0
                    || span.getStartTime() != null && span.getEndTime() != null
                        && span.getEndTime().isBefore(span.getStartTime())) {
                clockSkew = true;
            } else if (span.getStartTime() != null && span.getEndTime() != null) {
                long millis = span.getEndTime().toEpochMilli();
                end = end == null ? millis : Math.max(end, millis);
                workflowTimed |= workflowSpanId.equals(span.getSpanId());
            }
        }
        TraceDuration duration = clockSkew ? new TraceDuration(null, "CLOCK_SKEW")
                : !workflowTimed || start == null || end == null ? new TraceDuration(null, "WAITING_SOURCE")
                : new TraceDuration(end - start, "DIFY_TRACE_ENVELOPE");
        return new NativeTiming(start, duration);
    }

    private static final Set<String> DIFY_MODEL_NODES = Set.of(
            "llm", "agent", "question-classifier", "parameter-extractor");

    private record NativeModelSummary(int calls, Long tokens, Long ttft) {}

    private NativeModelSummary nativeModelSummary(List<SpanEntity> spans, DifyNativeRunResolver.Link link,
                                                  NativeTiming timing) {
        Set<String> calls = new HashSet<>();
        Map<String, Long> tokenReceipts = new HashMap<>();
        Long ttft = null;
        for (var span : spans) {
            var node = link.nodes().get(span.getSpanId());
            if (node == null || !DIFY_MODEL_NODES.contains(node.type())) continue;
            calls.add(node.executionId());
            var attrs = parseAttributes(span.getAttributes());
            Integer input = nullableToken(attrs, "gen_ai.usage.input_tokens");
            Integer output = nullableToken(attrs, "gen_ai.usage.output_tokens");
            Integer total = nullableToken(attrs, "gen_ai.usage.total_tokens");
            Long tokens = total == null ? null : total.longValue();
            if (input != null && output != null) tokens = (long) input + output;
            if (tokens != null) {
                tokenReceipts.merge(node.executionId(), tokens,
                        (previous, next) -> previous.equals(next) ? previous : -1L);
            }
            Long observedTtft = nativeExplicitTtft(attrs.get("llm.first_token_time"), timing);
            if (observedTtft != null && (ttft == null || observedTtft < ttft)) ttft = observedTtft;
        }
        Long tokens = tokenReceipts.isEmpty() || tokenReceipts.containsValue(-1L) ? null
                : tokenReceipts.values().stream().mapToLong(Long::longValue).sum();
        return new NativeModelSummary(calls.size(), tokens, ttft);
    }

    private static Long nativeExplicitTtft(String raw, NativeTiming timing) {
        if (raw == null || !raw.matches("[0-9]{1,19}") || timing.start() == null
                || timing.duration().milliseconds() == null) return null;
        try {
            long value = Long.parseLong(raw);
            long relative = value >= 1_000_000_000_000L ? value - timing.start() : value;
            return relative > 0 && relative <= timing.duration().milliseconds() ? relative : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private TraceDetailVO assembleTraceDetail(String traceId, List<SpanEntity> spans) {
        if (spans.isEmpty()) {
            return new TraceDetailVO(traceId, List.of(), null, "unknown");
        }

        // 归一化「畸大」span 时长（上游 Core OTel 偶发上报 ~1000x 畸大值），
        // 用子树正常 CLIENT span 的墙钟包络兜底重算，确保 E2E / 业务层 / TTFT 展示正确。
        boolean nativeTrace = difyNativeRuns != null && difyNativeRuns.nativeTrace(spans);
        if (!nativeTrace) SpanDurationNormalizer.normalize(spans);

        // Graph traces must retain the structural Graph Run and executed Node
        // parents; filtering from the last L0 would orphan those nodes.  Legacy
        // non-Graph traces keep the reRoute-aware last-agent-chain projection.
        List<SpanEntity> chainSpans = nativeTrace || containsGraphStructure(spans)
                ? spans
                : extractLastAgentChain(spans);
        // Build span tree from filtered chain
        List<SpanNodeVO> spanTree = buildSpanTree(chainSpans);

        SpanEntity firstSpan = chainSpans.get(0);
        SpanEntity lastSpan = chainSpans.get(chainSpans.size() - 1);
        TraceDuration duration = resolveTraceDuration(chainSpans);
        Long totalDurationMs = duration.milliseconds();

        String rootService = firstSpan.getServiceName() != null ? firstSpan.getServiceName() : "unknown";

        TraceDetailVO vo = new TraceDetailVO(traceId, spanTree, totalDurationMs, rootService);
        vo.setDurationStatus(duration.status());
        vo.setDurationReason(duration.reason());
        vo.setCollectedSpans(buildCollectedSpans(spans));
        var nativeLink = nativeTrace ? attachNativeBusinessRun(vo, spans) : null;
        var nativeTiming = nativeLink == null ? null : nativeTiming(spans, nativeLink.workflowSpanId());
        var nativeModels = nativeLink == null ? null : nativeModelSummary(spans, nativeLink, nativeTiming);
        if (nativeLink != null) {
            spanTree.forEach(node -> projectNativeSpanTree(node, nativeLink));
            vo.getCollectedSpans().forEach(node -> projectNativeSpan(node, nativeLink));
            duration = nativeTiming.duration();
            totalDurationMs = duration.milliseconds();
            vo.setTotalDurationMs(totalDurationMs);
            vo.setDurationStatus(duration.status());
            vo.setDurationReason(duration.reason());
        }
        List<String> actualSystems = systemKeysOf(spans).stream().sorted().toList();
        vo.setSystemKeys(actualSystems);
        vo.setSystemKey(actualSystems.size() == 1 ? actualSystems.get(0) : null);
        Map<String, String> absence = sourceCapabilities == null
                ? Map.of("status", "NOT_RECEIVED", "reason", "SAMPLE_NOT_RECEIVED")
                : sourceCapabilities.fieldAbsence(vo.getSystemKey(), "traces");
        vo.setFieldEvidence(Map.of("tokens", absence, "ttft", absence,
                "cost", Map.of("status", "NOT_IMPLEMENTED", "reason", "PRICING_NOT_IMPLEMENTED"),
                "graphDefinition", Map.of("status", "WAITING_SOURCE", "reason", "DEFINITION_NOT_PUBLISHED")));
        Set<String> observedSpanIds = spans.stream().map(SpanEntity::getSpanId)
                .collect(java.util.stream.Collectors.toSet());
        // 以完整授权采集集判断缺失，视图过滤掉的父节点不算丢失。
        java.util.function.Predicate<String> missing = parent -> parent != null && !parent.isBlank()
                && !parent.chars().allMatch(c -> c == '0') && !observedSpanIds.contains(parent);
        int missingParents = (int) spans.stream().map(SpanEntity::getParentSpanId).filter(missing).count();
        if (missingParents > 0) {
            java.util.stream.Stream.concat(spanTree.stream(), vo.getCollectedSpans().stream())
                    .filter(node -> missing.test(node.getParentSpanId()))
                    .forEach(node -> node.setOrphanReason("PARENT_SPAN_MISSING"));
        }
        vo.setMissingParentCount(missingParents);
        vo.setTelemetryCompleteness(missingParents > 0 ? "PARTIAL" : "NOT_PROVEN");

        // ── 增强字段：与列表同一身份投影（入口 span 优先），再关联 Session 表取 userId ──
        // 旧实现从 firstSpan（最早 span，可能是 L0）取 sessionId，且跨 span 聚合会跳过无 parent 的根
        // （workflow.input 正是这种根），于是同一条 trace 会出现「列表空、详情也空、但属性里明明有值」。
        SpanEntity entrySpan = semanticEntrySpan(spans, null);
        String[] identity = resolveTraceIdentity(spans, null,
                nativeLink == null ? null : findSpan(spans, nativeLink.workflowSpanId()));
        String sessionId = identity[0];
        String userId = identity[1];
        Map<String, String> attrs = extractBusinessAttributes(spans,
                entrySpan != null ? entrySpan.getAttributes() : firstSpan.getAttributes());
        if (userId == null || userId.isBlank()) {
            userId = "未采集";
        }
        if (sessionId == null || sessionId.isBlank()) {
            sessionId = "未采集";
        }
        // The approved bank binding only projects the business header. Do not
        // expand session user/IO/token borrowing through this new source alias.
        boolean boundRootDomain=traceRootFactBinding!=null && traceRootFactBinding.handles(spans);
        boolean creditCardTrace = CreditCardTraceBusinessProjection.handles(spans);
        var sessionIdentity=boundRootDomain ? null : trustedSessionIdentity(spans,sessionId);
        if(sessionIdentity!=null && (userId==null || userId.isBlank() || "未采集".equals(userId))) {
            userId=sessionRepository.findBySystemKeyAndProducerAndSessionId(sessionIdentity.systemKey(),
                    sessionIdentity.producer(),sessionIdentity.sessionId()).map(Session::getUserId).orElse(userId);
        }

        vo.setUserId(userId);
        vo.setSessionId(sessionId);

        // 单请求视角：意图与 Agent 路径取该 trace 内「最后一段」业务链，
        // 避免把被多轮复用同一个 traceId 的整段会话当成一次请求（表现为"session 内容"）。
        String[] summary = buildTraceSummaryFromSpans(spans);
        String resolvedIntent = summary[0];
        if (resolvedIntent == null || resolvedIntent.isBlank() || "未识别".equals(resolvedIntent)) {
            Map<String, String> rootAttrs = parseAttributes(firstSpan.getAttributes());
            resolvedIntent = rootAttrs.getOrDefault("intent", rootAttrs.get("domain"));
        }
        vo.setIntent(resolvedIntent != null && !resolvedIntent.isBlank() ? resolvedIntent : "未识别");
        vo.setAgentChain(nativeLink == null ? summary[1] : vo.getWorkflowName());

        // TTFT — compute from first LLM span startTime vs trace root startTime
        Long ttftVal = nativeModels != null ? nativeModels.ttft() : nativeTrace ? null : computeTTFT(spans);
        if (ttftVal != null) {
            vo.setTtft(ttftVal);
            vo.setTtftMs(ttftVal);
        } else if (!nativeTrace) {
            String ttftStr = attrs.get("llm.first_token_time");
            if (ttftStr != null) {
                try {
                    long attrTtft = Long.parseLong(ttftStr);
                    vo.setTtft(attrTtft);
                    vo.setTtftMs(attrTtft);
                } catch (NumberFormatException e) {
                    log.debug("[TraceQuery] Invalid ttft value: {}", ttftStr);
                }
            }
        }

        // Use the same root/HTTP/recovered-attempt policy as the list. The
        // earliest sorted item can be a router, not the actual trace root.
        String rawStatusCode = resolveTraceStatus(spans, !nativeTrace).statusCode();
        vo.setStatusCode(rawStatusCode);
        vo.setStatus(switch (rawStatusCode) {
            case "ERROR" -> "🔴异常";
            case "OK" -> "🟢正常";
            case "WAITING_USER" -> "等待用户补充";
            case "CANCELLED" -> "已取消";
            default -> "未知";
        });

        // 时长别名
        vo.setDurationMs(totalDurationMs);

        // ── IO 卡片数据：优先使用 SessionTurn 的 userMessage / aiResponse ──
        // 这是「用户原始请求」与「Agent 最终输出」，而非某层 LLM 的内部 prompt/response。
        com.observability.model.SessionTurn matchedTurn = null;
        try {
            // Strategy 1: match by traceId (most accurate, works for new traces)
            var turnsByTrace = sessionIdentity==null ? List.<com.observability.model.SessionTurn>of()
                    : sessionTurnRepository.findBySystemKeyAndProducerAndSessionIdAndTraceId(
                    sessionIdentity.systemKey(),sessionIdentity.producer(),sessionIdentity.sessionId(),traceId);
            // Business state is stricter than legacy IO enrichment below: no nearest-time
            // fallback or last-of-many guess may assert a business terminal outcome.
            if (!creditCardTrace && turnsByTrace != null && turnsByTrace.size() == 1) {
                String state = turnsByTrace.get(0).getStatus();
                if (state != null) {
                    state = state.toUpperCase(java.util.Locale.ROOT);
                    if (Set.of("FAILED", "CANCELLED", "COMPLETED", "ACTIVE", "WAITING_USER").contains(state)) {
                        vo.setBusinessStatus(state);
                        vo.setBusinessStatusSource("EXACT_SESSION_TURN");
                    }
                }
            }
            if (turnsByTrace != null && !turnsByTrace.isEmpty()) {
                // traceId 可能被多轮对话复用 → 取轮次最靠后的一条，对齐列表展示的「最后一段意图」
                matchedTurn = turnsByTrace.stream()
                        .max(Comparator.comparing(t -> t.getTurnNumber() != null ? t.getTurnNumber() : 0))
                        .orElse(turnsByTrace.get(0));
            }
            // Strategy 2: match by sessionId + timestamp proximity (fallback for old traces with empty traceId)
            if (matchedTurn == null && sessionIdentity != null) {
                var turns = sessionTurnRepository.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                        sessionIdentity.systemKey(),sessionIdentity.producer(),sessionIdentity.sessionId());
                if (turns != null && !turns.isEmpty()) {
                    long traceStartMs = firstSpan.getStartTime() != null ? firstSpan.getStartTime().toEpochMilli() : 0;
                    com.observability.model.SessionTurn best = null;
                    long bestDiff = Long.MAX_VALUE;
                    for (var turn : turns) {
                        if (turn.getTimestamp() == null) continue;
                        long diff = Math.abs(turn.getTimestamp().toEpochMilli() - traceStartMs);
                        if (diff < bestDiff) {
                            bestDiff = diff;
                            best = turn;
                        }
                    }
                    if (best != null) {
                        matchedTurn = best;
                    }
                }
            }
            if (matchedTurn != null) {
                enrichBusinessSpans(spanTree, matchedTurn);
            } else if (!boundRootDomain && sessionIdentity == null) {
                // Only the overview may read this turn. Never enrich downstream nodes, tokens or identity.
                matchedTurn = exactEntryTurn(spans, traceId, sessionId);
            }
        } catch (Exception e) {
            log.debug("[TraceQuery] Failed to enrich business spans from SessionTurn: {}", e.getMessage());
        }

        // 优先用 SessionTurn：请求概要 = 用户原始输入；最终输出 = Agent 最终回答
        if (matchedTurn != null) {
            if (matchedTurn.getUserMessage() != null && !matchedTurn.getUserMessage().isBlank()) {
                Map<String, String> ioInput = new LinkedHashMap<>();
                ioInput.put("type", "text");
                ioInput.put("content", maybeMaskIo(matchedTurn.getUserMessage()));
                vo.setIoInput(ioInput);
                vo.setInputText(maybeMaskIo(matchedTurn.getUserMessage()));
            }
            if (matchedTurn.getAiResponse() != null && !matchedTurn.getAiResponse().isBlank()) {
                Map<String, String> ioOutput = new LinkedHashMap<>();
                ioOutput.put("type", "text");
                ioOutput.put("content", maybeMaskIo(matchedTurn.getAiResponse()));
                vo.setIoOutput(ioOutput);
                vo.setOutputText(maybeMaskIo(matchedTurn.getAiResponse()));
            }
        }

        // 兜底：仅当 SessionTurn 缺失对应字段时，才从 Span 树取。
        // 优先最终执行层（L2）的输出，避免把 L0 领域路由器的内部 prompt/response 当成请求/回答。
        boolean needInput = (vo.getInputText() == null || vo.getInputText().isBlank());
        boolean needOutput = (vo.getOutputText() == null || vo.getOutputText().isBlank());
        if (needInput || needOutput) {
            // An internal model's messages are not a request/answer pair at the service boundary.
            SpanNodeVO finalSpan = spans.size() > 1 && spans.stream().anyMatch(s -> "SERVER".equals(s.getKind()))
                    ? null : findL2OrLastSpanWithIO(spanTree);
            if (finalSpan != null) {
                if (needInput && finalSpan.getIoPrompt() != null && !finalSpan.getIoPrompt().isBlank()) {
                    Map<String, String> ioInput = new LinkedHashMap<>();
                    ioInput.put("type", "text");
                    ioInput.put("content", finalSpan.getIoPrompt());
                    vo.setIoInput(ioInput);
                    vo.setInputText(finalSpan.getIoPrompt());
                }
                if (needOutput && finalSpan.getIoResponse() != null && !finalSpan.getIoResponse().isBlank()) {
                    Map<String, String> ioOutput = new LinkedHashMap<>();
                    ioOutput.put("type", "text");
                    ioOutput.put("content", finalSpan.getIoResponse());
                    vo.setIoOutput(ioOutput);
                    vo.setOutputText(finalSpan.getIoResponse());
                }
            }
        }

        // ── 瀑布图 Span：展平 Span 树 ──
        Map<String, SpanEntity> spanMap = new HashMap<>();
        for (SpanEntity s : spans) {
            spanMap.put(s.getSpanId(), s);
        }
        // 瀑布图基准 = 整条 trace 最早开始时间（通常是 HTTP 根 span），
        // 使 E2E 条从 0 开始、其余 span 偏移为正，TTFT 虚线对齐。
        long traceStartMs = Long.MAX_VALUE;
        for (var s : chainSpans) {
            if (s.getStartTime() != null) {
                long st = s.getStartTime().toEpochMilli();
                if (st < traceStartMs) traceStartMs = st;
            }
        }
        if (traceStartMs == Long.MAX_VALUE) {
            traceStartMs = (firstSpan.getStartTime() != null) ? firstSpan.getStartTime().toEpochMilli() : 0;
        }
        if (nativeTiming != null && nativeTiming.start() != null) traceStartMs = nativeTiming.start();
        vo.setWaterfallSpans(buildWaterfallSpans(spanTree, spanMap, traceStartMs));

        // ── E2E 首响（RUN-003）：优先 L0 信封 e2e.first_visible_time，禁止用 LLM TTFT 冒充。
        vo.setTraceStartEpochMs(traceStartMs);
        vo.setE2eFirstMs(computeE2eFirstMs(spans, traceStartMs));

        // 内联快照：跳过非法 JSON、重复节点 id 和身份不一致的定义，取第一份匹配的。
        if (!nativeTrace) {
            vo.setGraphDefinition(selectInlineGraphDefinition(spans, vo));
        }

        // ── 重路由 (reRoute) 检测 ──
        // 新流量：routing.reroute_count > 0（整轮共用一个 L0-DomainRouter）。
        // 旧 trace：一条 trace 内出现 >1 个 L0 span。
        boolean rerouted = false;
        int l0Count = 0;
        for (var s : spans) {
            Map<String, String> spanAttrs = parseAttributes(s.getAttributes());
            String rc = spanAttrs.get("routing.reroute_count");
            if (rc != null && !rc.isBlank()) {
                try {
                    if (Integer.parseInt(rc.trim()) > 0) {
                        rerouted = true;
                    }
                } catch (NumberFormatException ignored) {
                    // ignore
                }
            }
            String op = s.getOperationName();
            if (isL0EnvelopeName(op)) {
                l0Count++;
            }
        }
        if (!rerouted && l0Count > 1) {
            rerouted = true;
        }
        if (rerouted) {
            vo.setRerouted(true);
            vo.setReRoutePath(buildFullAgentChain(spans));
        }

        if (!nativeTrace) attachBusinessRuns(vo, spans);
        AuxModelSummaryService auxService = auxModelSummaryService != null
                ? auxModelSummaryService
                : new AuxModelSummaryService(spanRepository, objectMapper);
        AuxModelSummaryService.TraceAuxProjection auxProjection = auxService.summarizeTrace(spans);
        vo.setModelTokenSplit(ModelTokenSplit.read(spans, objectMapper));
        vo.setAuxModelCalls(auxProjection.auxCalls());
        vo.setAuxModelSummary(auxProjection.summary());
        // Only mark fields that this authorized projection actually resolved. In
        // particular, a per-span token sample is not a complete trace token total.
        var evidence = new LinkedHashMap<>(vo.getFieldEvidence());
        if (vo.getGraphDefinition() != null && !vo.getGraphDefinition().isBlank()) {
            evidence.put("graphDefinition", Map.of("status", "AVAILABLE"));
        }
        if (nativeModels != null) {
            vo.setTokenTotal(nativeModels.tokens());
            if (nativeModels.ttft() != null) {
                evidence.put("ttft", Map.of("status", "AVAILABLE", "source", "DIFY_EXPLICIT_TTFT"));
            }
        }
        // computeTTFT also exposes historical start-offset lower bounds. A number
        // alone is not first-token provenance; preserve its old evidence here.
        vo.setFieldEvidence(evidence);
        if (boundRootDomain) {
            var projection=traceRootFactBinding.resolve(traceId,spans).orElse(null);
            vo.setBusinessStatus(projection==null ? "UNKNOWN" : projection.businessStatus());
            vo.setBusinessStatusSource(projection==null ? "WAITING_SOURCE" : "REGISTERED_ROOT_FACT");
            evidence.put("businessStatus",traceRootFactBinding.evidence(projection));
            vo.setFieldEvidence(evidence);
        } else if (creditCardTrace && creditCardBusinessProjection != null) {
            var projection = creditCardBusinessProjection.resolve(traceId, spans).orElse(null);
            if (projection != null) {
                vo.setBusinessStatus(projection.status());
                vo.setBusinessStatusSource("EXACT_SESSION_TURN");
                evidence.put("businessStatus", Map.of("status", "AVAILABLE", "source", "REGISTERED_SESSION_TERMINAL",
                        "eventId", projection.eventId(), "turnId", projection.turnId()));
            } else {
                evidence.put("businessStatus", Map.of("status", "WAITING_SOURCE",
                        "reason", "CREDIT_CARD_SESSION_TERMINAL_UNRESOLVED"));
            }
            vo.setFieldEvidence(evidence);
        }
        if (!nativeTrace) ProviderFirstOutputTiming.resolve(spans).ifPresent(first -> {
            vo.setTtft(first.requestMs()); vo.setTtftMs(first.requestMs());
            vo.setModelFirstOutputMs(first.modelMs()); vo.setFirstOutputTiming(first.timing());
            var resolved = new LinkedHashMap<>(vo.getFieldEvidence());
            resolved.put("ttft", first.evidence());
            resolved.put("modelFirstOutput", Map.of("status", "AVAILABLE", "source", ProviderFirstOutputTiming.SOURCE,
                    "basis", "MODEL_DISPATCH_TO_FIRST_EFFECTIVE_OUTPUT"));
            vo.setFieldEvidence(resolved);
        });
        return vo;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DifyNativeRunResolver difyNativeRuns;

    private DifyNativeRunResolver.Link attachNativeBusinessRun(TraceDetailVO vo, List<SpanEntity> spans) {
        vo.setBusinessRuns(List.of());
        if (hasUnsafeSpanIdentity(spans)) {
            vo.setGraphDefinitionUnavailableReason(
                    com.observability.ingest.GraphIdentitySafety.SENSITIVE_ID_REDACTED);
            return null;
        }
        var link = difyNativeRuns.resolve(vo.getTraceId(), spans).orElse(null);
        if (link == null) return null;
        var binding = link.binding();
        var topology = nativeTopology(binding);
        if (!safeNativeLink(link) || topology != null && com.observability.ingest.GraphIdentitySafety
                .hasUnsafeDefinition(topology.getDefinitionJson(), objectMapper)) {
            vo.setGraphDefinitionUnavailableReason(
                    com.observability.ingest.GraphIdentitySafety.SENSITIVE_ID_REDACTED);
            return null;
        }
        boolean boundDefinition = trustedNativeTopology(binding, topology);
        String definition = boundDefinition ? topology.getDefinitionJson() : null;
        vo.setBusinessRuns(List.of(com.observability.ingest.BusinessRunAssembler.external(
                binding, definition, link.rows(), objectMapper, boundDefinition ? topology.getTopologySource() : null,
                boundDefinition ? link.workflowSpanId() : null)));
        if (!boundDefinition) return null;
        vo.setGraphDefinition(definition);
        vo.setDifyWorkflow(true);
        vo.setWorkflowName(binding.getGraphId());
        vo.setWorkflowStatus(binding.getSourceStatus());
        return link;
    }

    private void projectNativeSpanTree(SpanNodeVO span, DifyNativeRunResolver.Link link) {
        projectNativeSpan(span, link);
        if (span.getChildren() != null) {
            span.getChildren().forEach(child -> projectNativeSpanTree(child, link));
        }
    }

    private void projectNativeSpan(SpanNodeVO span, DifyNativeRunResolver.Link link) {
        String operation;
        if (link.workflowSpanId().equals(span.getSpanId())) {
            span.setSpanKind("GRAPH_RUN");
            operation = "Dify Workflow";
        } else {
            var node = link.nodes().get(span.getSpanId());
            if (node == null) {
                String kind = normalizeSpanKind(span.getOperationName(), span.getAttributes());
                if (!"GRAPH_RUN".equals(kind) && !"GRAPH_NODE".equals(kind)) span.setSpanKind(kind);
                return;
            }
            span.setSpanKind("GRAPH_NODE");
            span.setNodeId(node.id());
            if (DIFY_MODEL_NODES.contains(node.type())) {
                Integer input = nullableToken(span.getAttributes(), "gen_ai.usage.input_tokens");
                Integer output = nullableToken(span.getAttributes(), "gen_ai.usage.output_tokens");
                if (input != null || output != null) {
                    span.setTokenBreakdown(new TokenBreakdownVO(null, null, input, output));
                }
            }
            operation = node.type().matches("[a-z][a-z0-9-]{0,31}")
                    ? "Dify Node (" + node.type() + ")" : "Dify Node";
        }
        span.setGraphId(link.binding().getGraphId());
        span.setGraphRunId(link.run());
        span.setOperationName(operation);
        span.setAgentName(operation);
    }

    private static SpanEntity findSpan(List<SpanEntity> spans, String spanId) {
        return spans.stream().filter(span -> spanId.equals(span.getSpanId())).findFirst().orElse(null);
    }

    private void attachBusinessRuns(TraceDetailVO vo, List<SpanEntity> spans) {
        if (hasUnsafeSpanIdentity(spans)) {
            vo.setGraphDefinition(null);
            vo.setBusinessRuns(List.of());
            vo.setGraphDefinitionUnavailableReason(
                    com.observability.ingest.GraphIdentitySafety.SENSITIVE_ID_REDACTED);
            return;
        }
        if (graphRunBindings == null || graphRunExecutions == null) return;
        // The public detail path authorizes the complete Span set first. A mixed
        // trace correctly has no global systemKey; each run retains its own owner.
        var runIdsBySystem = new java.util.LinkedHashMap<String, java.util.LinkedHashSet<String>>();
        for (SpanEntity span : spans) {
            String system = span.getSystemKey();
            if (system == null || system.isBlank()
                    || com.observability.ingest.SystemResolution.UNKNOWN.equals(system)) continue;
            var runIds = runIdsBySystem.computeIfAbsent(system, ignored -> new java.util.LinkedHashSet<>());
            String runId = parseAttributes(span.getAttributes()).get("graph.run.id");
            if (runId != null && !runId.isBlank() && !"CHAT_ONLY".equals(runId)) runIds.add(runId);
        }
        if (sessionFactEvents != null) {
            for (var owner : runIdsBySystem.entrySet()) {
                for (var event : sessionFactEvents.findByTraceIdAndSystemKey(vo.getTraceId(), owner.getKey())) {
                    if (!owner.getKey().equals(event.getSystemKey()) || !vo.getTraceId().equals(event.getTraceId())) continue;
                    String runId = event.getGraphRunId();
                    if (com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(runId)
                            || com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(event.getGraphId())) {
                        vo.setGraphDefinitionUnavailableReason(
                                com.observability.ingest.GraphIdentitySafety.SENSITIVE_ID_REDACTED);
                        continue;
                    }
                    if (runId != null && !runId.isBlank() && !"CHAT_ONLY".equals(runId)) owner.getValue().add(runId);
                }
            }
        }
        java.util.List<BusinessRunVO> runs = new java.util.ArrayList<>();
        String boundDefinition = null;
        for (var owner : runIdsBySystem.entrySet()) {
            String system = owner.getKey();
            var runIds = owner.getValue();
            for (String runId : runIds) {
                var binding = graphRunBindings.findBySystemKeyAndRunId(system, runId);
                if (binding.isPresent() && binding.get().sourceDomain() != null) continue;
                if (binding.isEmpty() || !system.equals(binding.get().getSystemKey())
                        || !runId.equals(binding.get().getRunId())) continue;
                if (com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(binding.get().getGraphId())
                        || com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(binding.get().getRunId())) {
                    vo.setGraphDefinitionUnavailableReason(
                            com.observability.ingest.GraphIdentitySafety.SENSITIVE_ID_REDACTED);
                    continue;
                }
                String definitionJson = null;
                String topologySource = null;
                if (graphTopologies != null) {
                    var topology = graphTopologies.findBySystemKeyAndGraphIdAndContentHash(
                            system, binding.get().getGraphId(), binding.get().getContentHash())
                            .filter(row -> system.equals(row.getSystemKey())
                                    && java.util.Objects.equals(binding.get().getGraphId(), row.getGraphId())
                                    && java.util.Objects.equals(binding.get().getContentHash(), row.getContentHash())
                                    && binding.get().getRevision() == row.getRevision());
                    definitionJson = topology.map(com.observability.ingest.GraphTopology::getDefinitionJson).orElse(null);
                    topologySource = topology.map(com.observability.ingest.GraphTopology::getTopologySource).orElse(null);
                    if (com.observability.ingest.GraphIdentitySafety.hasUnsafeDefinition(definitionJson, objectMapper)) {
                        vo.setGraphDefinitionUnavailableReason(
                                com.observability.ingest.GraphIdentitySafety.SENSITIVE_ID_REDACTED);
                        continue;
                    }
                    // Preserve the legacy single-system definition policy. A single
                    // run in a mixed trace does not become a global definition.
                    if (runIds.size() == 1 && systemKeysOf(spans).size() == 1 && topology.isPresent()
                            && matchesBoundDefinition(binding.get(), definitionJson, spans)) {
                        boundDefinition = definitionJson;
                    }
                }
                var executionRows = graphRunExecutions.findBySystemKeyAndRunIdOrderByStepIndexAsc(system, runId);
                if (executionRows.stream().anyMatch(row ->
                        com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(row.getExecutionId())
                                || com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(row.getNodeId())
                                || com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(row.getPredecessorNodeId()))) {
                    vo.setGraphDefinitionUnavailableReason(
                            com.observability.ingest.GraphIdentitySafety.SENSITIVE_ID_REDACTED);
                    continue;
                }
                runs.add(com.observability.ingest.BusinessRunAssembler.external(
                        binding.get(), definitionJson, executionRows, objectMapper, topologySource, null));
            }
        }
        vo.setBusinessRuns(runs);
        if (vo.getGraphDefinition() == null && boundDefinition != null) vo.setGraphDefinition(boundDefinition);
    }

    private boolean matchesBoundDefinition(com.observability.ingest.GraphRunBinding binding,
                                           String definition, List<SpanEntity> spans) {
        if (definition == null || binding.getContentHash() == null
                || com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(binding.getGraphId())
                || com.observability.ingest.GraphIdentitySafety.isUnsafeIdentifier(binding.getRunId())
                || com.observability.ingest.GraphIdentitySafety.hasUnsafeDefinition(definition, objectMapper)) return false;
        if (!matchesCanonicalDefinition(binding, definition)) return false;
        try {
            boolean hasOwner = false;
            for (SpanEntity span : spans) {
                Map<String, String> attrs = parseAttributes(span.getAttributes());
                if (!binding.getRunId().equals(attrs.get("graph.run.id"))) continue;
                hasOwner = true;
                if (!binding.getSystemKey().equals(span.getSystemKey())
                        || !binding.getGraphId().equals(attrs.get("graph.id"))
                        || !acceptableInlineDefinition(definition, span)) return false;
            }
            return hasOwner;
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean matchesNativeDefinition(com.observability.ingest.GraphRunBinding binding, String definition) {
        if (!matchesCanonicalDefinition(binding, definition)) return false;
        try {
            JsonNode root = objectMapper.readTree(definition);
            return root != null && root.isObject()
                    && matchesDeclaredIdentity(root, "system", binding.getSystemKey())
                    && matchesDeclaredIdentity(root, "systemKey", binding.getSystemKey())
                    && matchesDeclaredIdentity(root, "graphId", binding.getGraphId())
                    && matchesDeclaredIdentity(root, "graph_id", binding.getGraphId());
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean matchesDeclaredIdentity(JsonNode root, String field, String expected) {
        JsonNode value = root.get(field);
        return value == null || (value.isTextual() && expected.equals(value.textValue()));
    }

    private boolean matchesCanonicalDefinition(com.observability.ingest.GraphRunBinding binding, String definition) {
        if (definition == null || binding.getContentHash() == null) return false;
        try {
            String canonical = com.observability.ingest.CanonicalJson.canonicalize(objectMapper.readTree(definition));
            return binding.getContentHash().equals(com.observability.ingest.CanonicalJson.sha256Hex(canonical));
        } catch (Exception ignored) {
            return false;
        }
    }

    private Long computeE2eFirstMs(List<SpanEntity> spans, long traceStartMs) {
        if (spans == null || spans.isEmpty()) {
            return null;
        }
        for (var s : spans) {
            String op = s.getOperationName();
            if (!isL0EnvelopeName(op) && !isChatHttpName(op)) {
                continue;
            }
            Map<String, String> attrs = parseAttributes(s.getAttributes());
            String visible = attrs.get("e2e.first_visible_time");
            if (visible == null || visible.isBlank()) {
                continue;
            }
            try {
                long t = Long.parseLong(visible.trim());
                if (t >= traceStartMs) {
                    return t - traceStartMs;
                }
            } catch (NumberFormatException e) {
                log.debug("[TraceQuery] Invalid e2e.first_visible_time: {}", visible);
            }
        }
        return null;
    }

    static boolean isL0EnvelopeName(String operationName) {
        if (operationName == null || operationName.isBlank()) {
            return false;
        }
        String name = operationName.trim();
        if (name.startsWith("L0:")) {
            return true;
        }
        if (name.equalsIgnoreCase("L0-DomainRouter")) {
            return true;
        }
        if (name.regionMatches(true, 0, "agent.router L0", 0, "agent.router L0".length())) {
            return true;
        }
        return name.contains("DomainRouter") && !name.contains(":");
    }

    static boolean isChatHttpName(String operationName) {
        return operationName != null && operationName.contains("/api/bank/chat");
    }

    private boolean containsGraphStructure(List<SpanEntity> spans) {
        for (SpanEntity span : spans) {
            String attrs = span.getAttributes();
            if (attrs != null && (attrs.contains("graph.run.id")
                    || attrs.contains("graph.node.id")
                    || attrs.contains("GRAPH_RUN")
                    || attrs.contains("GRAPH_NODE"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 构建一条 trace 内完整的分层路径（按时间顺序，含重路由回环）。
     * 例如正常: "L0 → L1-LLM1 → L1-LLM2 → L2"
     * 重路由:   "L0 → L1 → L2 ↻ L0 → L1 → L2"
     */
    private String buildFullAgentChain(List<SpanEntity> spans) {
        List<String> layers = new ArrayList<>();
        boolean lastWasL2 = false;
        for (var s : spans) {
            String name = s.getOperationName();
            if (name == null) continue;
            String layer = null;
            if (name.startsWith("L0:") || isL0EnvelopeName(name)) layer = "L0";
            else if (name.startsWith("L1-LLM1")) layer = "L1-LLM1";
            else if (name.startsWith("L1-LLM2")) layer = "L1-LLM2";
            else if (name.startsWith("L1:") || name.startsWith("L1-")) layer = "L1";
            else if (name.startsWith("L2:")) layer = "L2";
            if (layer == null) continue;
            // 在 L2 之后再次出现 L0 → 插入回环标记
            if ("L0".equals(layer) && lastWasL2) {
                layers.add("↻");
                lastWasL2 = false;
            }
            layers.add(layer);
            lastWasL2 = "L2".equals(layer);
        }
        return String.join(" → ", layers);
    }

    /**
     * Extract the LAST complete L0->L1->L2 agent chain from a trace span list.
     * In reRoute scenarios, multiple chains exist; we show the last (effective) one.
     * Normal case: only one chain, so returns root + all business spans.
     */
    private List<SpanEntity> extractLastAgentChain(List<SpanEntity> spans) {
        if (spans == null || spans.isEmpty()) return spans;

        // Find the LAST L0 span (business entry point)
        int lastL0Idx = -1;
        for (int i = spans.size() - 1; i >= 0; i--) {
            String opName = spans.get(i).getOperationName();
            if (opName != null && (opName.startsWith("L0:") || isL0EnvelopeName(opName))) {
                lastL0Idx = i;
                break;
            }
        }
        if (lastL0Idx < 0) return spans;

        // Find the root HTTP span that is the PARENT of the last L0
        SpanEntity rootSpan = null;
        String l0ParentId = spans.get(lastL0Idx).getParentSpanId();
        if (l0ParentId != null && !l0ParentId.isEmpty()) {
            for (var s : spans) {
                if (l0ParentId.equals(s.getSpanId())) {
                    rootSpan = s;
                    break;
                }
            }
        }
        // Fallback: SERVER span closest BEFORE the L0
        if (rootSpan == null) {
            for (int i = lastL0Idx; i >= 0; i--) {
                var s = spans.get(i);
                if ("SERVER".equals(s.getKind()) && (s.getParentSpanId() == null || s.getParentSpanId().isEmpty())) {
                    rootSpan = s;
                    break;
                }
            }
        }
        // Fallback: first root span
        if (rootSpan == null) {
            for (var s : spans) {
                if (s.getParentSpanId() == null || s.getParentSpanId().isEmpty()) {
                    rootSpan = s;
                    break;
                }
            }
        }

        List<SpanEntity> result = new ArrayList<>();
        if (rootSpan != null) result.add(rootSpan);
        for (int i = lastL0Idx; i < spans.size(); i++) {
            // A parentless L0 may itself be the fallback root already included above.
            if (spans.get(i) != rootSpan) result.add(spans.get(i));
        }
        return result;
    }

    /**
     * 计算端到端 TTFT（请求进入到最终回复首 Token 的墙钟时延）。
     *
     * <p>核心埋点写入的 {@code llm.first_token_time} 是请求时间轴上的绝对 epoch 毫秒（也兼容相对
     * 请求起点的旧值），因此 TTFT 直接等于最深业务层最终 answer span 的首 Token 时刻减去请求起点。
     * Agent/LLM span 的 startTime 与 duration 已经体现在这条墙钟时间轴中，不能再次累加，否则会重复计时。</p>
     *
     * <p>最深层存在多个调用时，选择最后开始且真正产出 Token 的 span；Cleanup/Finalize 等不产出
     * Token 的尾部 span 不参与选择。缺少首 Token 属性时以 answer span 的 startTime 作为保守下界；
     * 最深层完全没有 answer span 时，以该层 Agent span 的 startTime 兜底。</p>
     */
    public Long computeTTFT(List<SpanEntity> spans) {
        if (spans == null || spans.isEmpty()) return null;
        if (ProviderFirstOutputTiming.handles(spans)) {
            var verified = ProviderFirstOutputTiming.resolve(spans);
            if (verified.isPresent()) {
                return verified.get().requestMs();
            }
            // A partial frozen witness must not be replaced by an earlier model or a span end.
            // Ordinary Jiuwen calls record usage without that witness; those still use the attribute path.
            if (spans.stream().anyMatch(span -> span.getAttributes() != null
                    && span.getAttributes().contains("bank.model.first_output.source"))) {
                return null;
            }
        }

        // 1) 请求时间基：HTTP 根 span
        SpanEntity rootSpan = null;
        for (var s : spans) {
            if (s.getParentSpanId() == null || s.getParentSpanId().isEmpty()) {
                if ("SERVER".equals(s.getKind())
                        || (s.getOperationName() != null && s.getOperationName().contains("/api/bank/chat"))) {
                    rootSpan = s;
                    break;
                }
            }
        }
        if (rootSpan == null) rootSpan = spans.get(0);
        if (rootSpan.getStartTime() == null) return null;
        long rootStart = rootSpan.getStartTime().toEpochMilli();

        // 2) 整体 trace 总时长（护栏上界）
        long totalDurationMs = traceTotalDurationMs(spans, rootSpan);

        // 3) 最深层 rank
        int maxRank = -1;
        for (var s : spans) {
            int r = layerRankOf(s);
            if (r > maxRank) maxRank = r;
        }
        if (maxRank <= 0) return attributeFirstResponseMs(spans, rootSpan);

        // 4) 最深层：只收集真正产出 Token 的 span，按 startTime 选择最终 answer span
        List<SpanEntity> answerSpans = new ArrayList<>();
        for (var s : spans) {
            if (layerRankOf(s) == maxRank && isAnswerProducing(s)) {
                answerSpans.add(s);
            }
        }
        answerSpans.sort(Comparator.comparing(s ->
                s.getStartTime() == null ? Instant.EPOCH : s.getStartTime()));

        if (answerSpans.isEmpty()) {
            Long fromAttributes = attributeFirstResponseMs(spans, rootSpan);
            if (fromAttributes != null) return fromAttributes;
            // 最深层无 answer span → 用 Agent span 的 startTime 作为兜底
            SpanEntity agentSpan = findAgentSpanForLayer(spans, maxRank);
            if (agentSpan != null && agentSpan.getStartTime() != null) {
                long fallback = agentSpan.getStartTime().toEpochMilli() - rootStart;
                if (fallback > 0 && fallback <= totalDurationMs) return fallback;
            }
            return null;
        }

        SpanEntity finalAnswer = answerSpans.get(answerSpans.size() - 1);
        long ttft = firstTokenAbsMs(finalAnswer, rootStart) - rootStart;

        // 5) 护栏
        if (ttft <= 0) return attributeFirstResponseMs(spans, rootSpan);
        if (ttft > totalDurationMs) {
            // 属性异常时回退到最终 answer span 起点 − 请求起点
            log.debug("[TraceQuery] computeTTFT guardrail: ttft={}ms exceeds totalDuration={}ms, "
                    + "falling back to answer span start", ttft, totalDurationMs);
            long safe = (finalAnswer.getStartTime() != null)
                    ? (finalAnswer.getStartTime().toEpochMilli() - rootStart) : totalDurationMs;
            return (safe > 0 && safe <= totalDurationMs) ? safe : null;
        }
        return ttft;
    }

    /**
     * 基于 span 的层级 rank：L2=3 &gt; L1=2 &gt; L0=1 &gt; 其它=0。
     * 优先用属性 {@code agent.layer}（Core 可靠写入 L0/L1/L2），回退到 operationName 前缀。
     * 注意 {@code L2-LLM1}、{@code L1-LLM2} 等 LLM 调用 span 与对应层同 rank。
     */
    private int layerRankOf(SpanEntity s) {
        Map<String, String> attrs = parseAttributes(s.getAttributes());
        String layer = attrs.get("agent.layer");
        if (layer != null && !layer.isBlank()) {
            if (layer.startsWith("L2")) return 3;
            if (layer.startsWith("L1")) return 2;
            if (layer.startsWith("L0")) return 1;
        }
        return layerRank(s.getOperationName());
    }

    /**
     * 基于 operationName 的层级 rank（agent.layer 缺失时的回退）：
     * L2 / L2-LLM* =3，L1 / L1-LLM* / llm: =2，L0 / L0-LLM* / DomainRouter =1，其它=0。
     */
    private int layerRank(String opName) {
        if (opName == null) return 0;
        if (opName.startsWith("L2")) return 3;          // L2: 或 L2-LLM*
        if (opName.startsWith("L1")) return 2;          // L1: 或 L1-LLM*
        if (opName.startsWith("L0")) return 1;          // L0: 或 L0-LLM*
        if (opName.startsWith("llm:")) return 2;        // 通用 LLM 调用 ~ 执行层
        if (opName.contains("DomainRouter")) return 1;
        return 0;
    }

    /**
     * 是否「真正产出 TOKEN / 完整回复」的 span（用于最深层 answer span 选择）。
     * 判定：带 {@code llm.first_token_time} 或 {@code ai.token.output} 属性，或 operationName
     * 为 LLM 调用 span（llm: / *-LLM*）。自动排除末尾无 token 的收尾 / 包装 span
     * （如 {@code L2:Cleanup}、{@code L2:Finalize} 之类以 L2 开头但不产出 TOKEN 的 span），
     * 否则会误抓 trace 尾部起点而夸大 TTFT（2873ms 类 bug）。
     */
    private boolean isAnswerProducing(SpanEntity s) {
        Map<String, String> attrs = parseAttributes(s.getAttributes());
        if (attrs.containsKey("llm.first_token_time")) return true;
        if (attrs.containsKey("ai.token.output") || attrs.containsKey("gen_ai.usage.output_tokens")
                || attrs.containsKey("gen_ai.usage.completion_tokens")) return true;
        String op = s.getOperationName();
        if (op == null) return false;
        return op.startsWith("llm:") || op.contains("-LLM");
    }

    /**
     * 判断 span 是否为 LLM 调用 span（非 Agent 包装 span）。
     * 判定：operationName 包含 "-LLM" 或以 "llm:" 开头。
     */
    private boolean isLLMSpan(SpanEntity s) {
        String op = s.getOperationName();
        if (op == null) return false;
        return op.contains("-LLM") || op.startsWith("llm:");
    }

    /**
     * 查找指定层级（layerRank）的 Agent 包装 span（非 LLM 调用 span）。
     * 优先取不含 "-LLM" 且不以 "llm:" 开头的 span；若该层没有纯 Agent 包装 span，
     * 则回退到该层 duration 最大的任意 span。
     *
     * @param spans     所有 span 列表
     * @param layerRank 目标层级 rank（L0=1, L1=2, L2=3）
     * @return 该层的 Agent span，找不到返回 null
     */
    private SpanEntity findAgentSpanForLayer(List<SpanEntity> spans, int layerRank) {
        SpanEntity best = null;
        // 优先：非 LLM 的 Agent 包装 span
        for (var s : spans) {
            if (layerRankOf(s) != layerRank) continue;
            if (isLLMSpan(s)) continue;
            if (best == null || (s.getDurationMs() != null &&
                    (best.getDurationMs() == null || s.getDurationMs() > best.getDurationMs()))) {
                best = s;
            }
        }
        // 回退：该层任意 span 中 duration 最大者
        if (best == null) {
            for (var s : spans) {
                if (layerRankOf(s) != layerRank) continue;
                if (best == null || (s.getDurationMs() != null &&
                        (best.getDurationMs() == null || s.getDurationMs() > best.getDurationMs()))) {
                    best = s;
                }
            }
        }
        return best;
    }

    /**
     * answer span 首 TOKEN 的绝对墙钟时间（epoch ms）。
     * 优先用属性 {@code llm.first_token_time}；缺失时用该 span 自身 startTime 作为保守下界。
     *
     * <p>单位说明：Core 写入的 {@code llm.first_token_time} 为绝对 epoch 毫秒；为兼容旧数据，
     * 若收到较小值则按「相对请求起点的耗时 ms」解释：
     * 值 ≥ 1e12 视为绝对 epoch，直接返回；否则视为「相对请求起点的耗时 ms」，返回 rootStart + v。
     */
    private long firstTokenAbsMs(SpanEntity s, long rootStart) {
        Map<String, String> attrs = parseAttributes(s.getAttributes());
        String ft = attrs.get("llm.first_token_time");
        if (ft != null) {
            try {
                long v = Long.parseLong(ft.trim());
                if (v >= 1_000_000_000_000L) {
                    return v; // 绝对 epoch 毫秒
                }
                return rootStart + v; // 相对耗时（ms，从请求起点计）
            } catch (NumberFormatException ignored) {
                // 解析失败 → 回退 startTime
            }
        }
        return s.getStartTime() != null ? s.getStartTime().toEpochMilli() : rootStart;
    }

    private Long attributeFirstResponseMs(List<SpanEntity> spans, SpanEntity rootSpan) {
        if (rootSpan == null || rootSpan.getStartTime() == null) return null;
        long rootStart = rootSpan.getStartTime().toEpochMilli();
        long totalDurationMs = traceTotalDurationMs(spans, rootSpan);
        Long best = null;
        for (SpanEntity span : spans) {
            Map<String, String> spanAttrs = parseAttributes(span.getAttributes());
            if (AuxModelSummaryService.isAuxModelSpan(spanAttrs)) continue;
            Long delta = explicitFirstResponseMs(span, rootStart);
            if (delta == null && hasModelUsage(spanAttrs) && span.getEndTime() != null) {
                delta = span.getEndTime().toEpochMilli() - rootStart;
            }
            if (delta == null || delta <= 0) continue;
            if (totalDurationMs > 0 && delta > totalDurationMs) continue;
            best = best == null ? delta : Math.min(best, delta);
        }
        return best;
    }

    private Long explicitFirstResponseMs(SpanEntity span, long rootStart) {
        Map<String, String> attrs = parseAttributes(span.getAttributes());
        String firstToken = attrs.get("llm.first_token_time");
        if (firstToken != null) {
            try {
                long value = Long.parseLong(firstToken.trim());
                long absolute = value >= 1_000_000_000_000L ? value : rootStart + value;
                return absolute - rootStart;
            } catch (NumberFormatException ignored) {
                // Fall through to the other first-response attributes.
            }
        }
        String chunkMs = attrs.get("gen_ai.client.operation.time_to_first_chunk_ms");
        if (chunkMs != null && chunkMs.trim().matches("[0-9]+")) {
            return Long.valueOf(chunkMs.trim());
        }
        String outputNs = attrs.get("bank.model.time_to_first_output_ns");
        if (outputNs != null && outputNs.trim().matches("[0-9]+")) {
            return Long.parseLong(outputNs.trim()) / 1_000_000L;
        }
        return null;
    }

    private boolean hasModelUsage(Map<String, String> attrs) {
        return firstToken(attrs, "ai.token.input", "ai.token.output",
                "gen_ai.usage.input_tokens", "gen_ai.usage.output_tokens",
                "gen_ai.usage.prompt_tokens", "gen_ai.usage.completion_tokens") > 0;
    }

    /** 整体 trace 总时长（墙钟跨度，用于 TTFT 护栏上界）。 */
    private long traceTotalDurationMs(List<SpanEntity> spans, SpanEntity rootSpan) {
        if (rootSpan.getDurationMs() != null && rootSpan.getDurationMs() > 0) {
            return rootSpan.getDurationMs();
        }
        long minStart = Long.MAX_VALUE, maxEnd = Long.MIN_VALUE;
        for (var s : spans) {
            if (s.getStartTime() != null) minStart = Math.min(minStart, s.getStartTime().toEpochMilli());
            if (s.getEndTime() != null) maxEnd = Math.max(maxEnd, s.getEndTime().toEpochMilli());
        }
        if (minStart != Long.MAX_VALUE && maxEnd != Long.MIN_VALUE && maxEnd >= minStart) {
            return maxEnd - minStart;
        }
        return Long.MAX_VALUE; // 无法判定时放宽护栏
    }

    /**
     * Build agent chain from the LAST agent chain spans (not session.intentFlow).
     */
    /**
     * 构建 Agent 链（业务视角）：
     * - L0 → 显示 "L0"
     * - L1 / L1-LLM1 / L1-LLM2 → 合并显示为 "L1"（两个 LLM 调用在内部，对外仍是 L1）
     * - L2 → 显示业务智能体名称（WEALTH / TRANSFER 等），从 span 的 intent/agent.name 推导
     * - reroute 场景按 L0 边界切分为多段，拼接为 "L0 → L1 → WEALTH → L0 → L1 → TRANSFER"
     */
    private String buildAgentChainFromSpans(List<SpanEntity> spans) {
        return extractFinalL2Agent(spans);
    }

    /** L2 业务 span 的业务智能体名称（如 WEALTH / TRANSFER），优先用 intent，回退 agent.name */
    private String businessNameOf(SpanEntity s) {
        Map<String, String> attrs = parseAttributes(s.getAttributes());
        String intent = attrs.get("intent");
        if (intent != null && !intent.isBlank()) {
            String up = intent.toUpperCase();
            if (up.contains("WEALTH")) return "WEALTH";
            if (up.contains("TRANSFER")) return "TRANSFER";
            if (up.contains("BILL")) return "BILL";
            if (up.endsWith("GRAPH")) return intent.substring(0, intent.length() - 5).toUpperCase();
            return intent.toUpperCase();
        }
        String an = attrs.get("agent.name");
        if (an != null && an.contains("WealthInterpret")) return "WEALTH";
        return an != null ? an : "L2";
    }

    private String[] buildTraceSummaryFromSpans(List<SpanEntity> spans) {
        List<SpanEntity> biz = new ArrayList<>();
        for (var s : spans) {
            String op = s.getOperationName();
            if (op != null && isRouterOperation(op)) {
                biz.add(s);
            }
        }
        if (biz.isEmpty()) return new String[]{ "未识别", extractFinalL2Agent(spans) };
        biz.sort(Comparator.comparing(s -> s.getStartTime() == null ? Instant.EPOCH : s.getStartTime()));

        // A Trace can contain genuine repeated routes; retain every observed segment.
        // Context's SWITCH is a control decision, not evidence of a changed business domain.
        List<SpanEntity> seg = biz;

        // 意图：业务流里各层路由/识别结果按时序拼接，如 TRANSFER->SWITCH->TRANSFER
        List<String> intentSteps = new ArrayList<>();
        for (int index = 0; index < seg.size(); index++) {
            String step = routerIntentStep(seg.get(index));
            if (step == null || step.isBlank()) {
                continue;
            }
            if ("SWITCH".equals(step)) {
                String previous = null, next = null;
                for (int p = intentSteps.size() - 1; p >= 0; p--) {
                    String candidate = intentSteps.get(p);
                    if (!Set.of("SWITCH", "FOLLOW", "CANCEL", "RESUME").contains(candidate)) { previous = candidate; break; }
                }
                for (int p = index + 1; p < seg.size(); p++) {
                    String candidate = routerIntentStep(seg.get(p));
                    if (candidate != null && !candidate.isBlank() && !Set.of("SWITCH", "FOLLOW", "CANCEL", "RESUME").contains(candidate)) { next = candidate; break; }
                }
                if (previous == null || next == null || previous.equals(next)
                        || "未识别".equals(normalizeDomain(previous))
                        || "未识别".equals(normalizeDomain(next))) continue;
            }
            if (intentSteps.isEmpty() || !step.equals(intentSteps.get(intentSteps.size() - 1))) {
                intentSteps.add(step);
            }
        }
        String intent = intentSteps.isEmpty() ? "未识别" : String.join("->", intentSteps);

        // Continuation turns may declare the business owner on a Skill without a dispatch span.
        String agentChain = extractFinalL2Agent(spans);
        if (agentChain == null) {
            Set<String> routers = new LinkedHashSet<>();
            for (var span : seg) {
                String op = span.getOperationName();
                if (op == null || !op.matches("^L[01][:-].*Router$")) continue;
                var attrs = parseAttributes(span.getAttributes());
                String name = attrs.getOrDefault("agent.name", op.substring(3));
                if (name != null && !name.isBlank()) routers.add(name);
            }
            if (!routers.isEmpty()) agentChain = String.join(" → ", routers);
        }

        return new String[]{ intent, agentChain };
    }

    /**
     * Trace 列表展示序列：保留 L0 领域与 L1 子场景两个层级；
     * intent 仍作为现有筛选/兼容字段，不因更细展示改变其语义。
     */
    private String buildTraceIntentSequenceFromSpans(List<SpanEntity> spans) {
        if (spans == null || spans.isEmpty()) return null;
        List<SpanEntity> routers = new ArrayList<>();
        for (SpanEntity span : spans) {
            String operation = span.getOperationName();
            if (operation != null && isRouterOperation(operation)) routers.add(span);
        }
        if (routers.isEmpty()) return null;
        routers.sort(Comparator.comparing(span ->
                span.getStartTime() == null ? Instant.EPOCH : span.getStartTime()));

        List<String> observedSteps = new ArrayList<>(routers.size());
        for (SpanEntity router : routers) observedSteps.add(traceIntentSequenceStep(router));

        List<String> steps = new ArrayList<>();
        for (int index = 0; index < observedSteps.size(); index++) {
            String step = observedSteps.get(index);
            if (step == null || step.isBlank()) continue;
            if ("SWITCH".equals(step)) {
                String previous = null, next = null;
                for (int p = steps.size() - 1; p >= 0; p--) {
                    String candidate = steps.get(p);
                    if (!Set.of("SWITCH", "FOLLOW", "CANCEL", "RESUME").contains(candidate)) {
                        previous = candidate;
                        break;
                    }
                }
                for (int p = index + 1; p < observedSteps.size(); p++) {
                    String candidate = observedSteps.get(p);
                    if (candidate != null && !candidate.isBlank()
                            && !Set.of("SWITCH", "FOLLOW", "CANCEL", "RESUME").contains(candidate)) {
                        next = candidate;
                        break;
                    }
                }
                String previousDomain = previous == null ? "未识别" : normalizeDomain(previous);
                String nextDomain = next == null ? "未识别" : normalizeDomain(next);
                if (previous == null || next == null || previousDomain.equals(nextDomain)
                        || "未识别".equals(previousDomain)
                        || "未识别".equals(nextDomain)) {
                    continue;
                }
            }
            if (steps.isEmpty() || !step.equals(steps.get(steps.size() - 1))) steps.add(step);
        }
        return steps.isEmpty() ? null : String.join("->", steps);
    }

    private String traceIntentSequenceStep(SpanEntity span) {
        String operation = span.getOperationName();
        Map<String, String> attrs = parseAttributes(span.getAttributes());
        if (operation.contains("DomainRouter") || operation.startsWith("L0:") || operation.startsWith("L0-")) {
            String raw = firstNonBlank(attrs.get("routing.domain"), attrs.get("intent"), attrs.get("domain"));
            if (raw == null) return null;
            String domain = normalizeDomain(raw);
            return "未识别".equals(domain) ? normalizeSpecificIntentStep(raw) : domain;
        }
        if (operation.contains("ContextRouter")) {
            String raw = firstNonBlank(attrs.get("routing.decision"), attrs.get("intent"));
            return raw == null ? null : normalizeControlIntentStep(raw);
        }
        if (operation.contains("SubGraphRouter")) {
            String raw = firstNonBlank(attrs.get("routing.intent"), attrs.get("intent"));
            return raw == null ? null : normalizeSpecificIntentStep(raw);
        }
        String raw = firstNonBlank(attrs.get("routing.intent"), attrs.get("intent"), attrs.get("routing.domain"));
        return raw == null ? null : normalizeSpecificIntentStep(raw);
    }

    private String normalizeControlIntentStep(String raw) {
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if ("FOLLOW_UP".equals(value)) return "FOLLOW";
        if (Set.of("SWITCH", "FOLLOW", "CANCEL", "RESUME").contains(value)) return value;
        return normalizeSpecificIntentStep(value);
    }

    private String normalizeSpecificIntentStep(String raw) {
        String value = raw.trim().toUpperCase(Locale.ROOT);
        return "BILL".equals(value) ? "BILL_QUERY" : value;
    }

    /** 将任意 intent / 业务名归一为单一领域标识（与前端意图 Badge 取值一致） */
    private String normalizeDomain(String intent) {
        if (intent == null || intent.isBlank()) return "未识别";
        String up = intent.toUpperCase();
        if (up.contains("WEALTH")) return "WEALTH";
        if (up.contains("TRANSFER")) return "TRANSFER";
        if (up.contains("BILL")) return "BILL_QUERY";
        if (up.contains("CHAT")) return "CHAT";
        if (up.contains("UNSUPPORTED")) return "UNSUPPORTED";
        if (up.contains("ORCHESTRATION")) return "ORCHESTRATION";
        return "未识别";
    }

    /** L0/L1 路由器上的识别结果；ContextRouter 保留 SWITCH/FOLLOW/CANCEL。 */
    private String routerIntentStep(SpanEntity span) {
        String op = span.getOperationName();
        if (op == null || op.isBlank()) {
            return null;
        }
        if (!isRouterOperation(op)) {
            return null;
        }
        Map<String, String> attrs = parseAttributes(span.getAttributes());
        String raw = attrs.get("intent");
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String up = raw.trim().toUpperCase();
        if (up.equals("SWITCH") || up.equals("FOLLOW") || up.equals("FOLLOW_UP")
                || up.equals("CANCEL") || up.equals("RESUME")) {
            return up.equals("FOLLOW_UP") ? "FOLLOW" : up;
        }
        String domain = normalizeDomain(raw);
        return "未识别".equals(domain) ? raw.trim() : domain;
    }

    private static boolean isRouterOperation(String op) {
        if (op == null || op.isBlank()) {
            return false;
        }
        if (op.contains("-LLM") || op.toLowerCase().startsWith("llm:")) {
            return false;
        }
        return op.contains("DomainRouter")
                || op.contains("ContextRouter")
                || op.contains("SubGraphRouter")
                || op.contains("ChatService")
                || op.startsWith("L0:")
                || op.startsWith("L0-")
                || op.startsWith("L1-");
    }

    /**
     * 在 Span 树中查找用于兜底「最终输出」的节点：
     * 优先返回最深层的、带 ioResponse 的业务 span（L2 > L1 > L0），
     * 避免把 L0 路由器的内部响应当成回答。
     */
    private SpanNodeVO findL2OrLastSpanWithIO(List<SpanNodeVO> tree) {
        SpanNodeVO best = null;
        int bestRank = -1;
        for (var node : tree) {
            SpanNodeVO f = findL2OrLastSpanWithIORec(node);
            if (f != null) {
                int rank = nodeLayerRank(f);
                if (rank > bestRank) { bestRank = rank; best = f; }
            }
        }
        return best;
    }

    private SpanNodeVO findL2OrLastSpanWithIORec(SpanNodeVO node) {
        SpanNodeVO found = null;
        if (node.getChildren() != null) {
            for (var c : node.getChildren()) {
                SpanNodeVO f = findL2OrLastSpanWithIORec(c);
                if (f != null) found = f;
            }
        }
        if (found != null) return found;
        if (AuxModelSummaryService.isAuxModelSpan(node.getAttributes())) return null;
        boolean hasIo = (node.getIoPrompt() != null && !node.getIoPrompt().isBlank())
                || (node.getIoResponse() != null && !node.getIoResponse().isBlank());
        return hasIo ? node : null;
    }

    private int nodeLayerRank(SpanNodeVO node) {
        String op = node.getOperationName();
        if (op == null) return 0;
        if (op.startsWith("L2:")) return 3;
        if (op.startsWith("L1")) return 2;
        if (op.startsWith("L0:") || op.contains("DomainRouter")) return 1;
        return 0;
    }

    // ==================== Span 树构建算法 ====================

    /**
     * 递归构建 Span 层级树
     * 按 parentSpanId 分组，root 节点 parentSpanId 为空
     */
    private List<SpanNodeVO> buildSpanTree(List<SpanEntity> spans) {
        // 按 parentSpanId 分组
        Map<String, List<SpanEntity>> childrenMap = new HashMap<>();
        List<SpanEntity> roots = new ArrayList<>();
        Set<String> observedIds = spans.stream().map(SpanEntity::getSpanId)
                .collect(java.util.stream.Collectors.toSet());

        for (var span : spans) {
            String parentId = span.getParentSpanId();
            if (parentId == null || parentId.isBlank() || parentId.chars().allMatch(c -> c == '0')
                    || !observedIds.contains(parentId)) {
                roots.add(span);
            } else {
                childrenMap.computeIfAbsent(parentId, k -> new ArrayList<>()).add(span);
            }
        }

        List<SpanNodeVO> tree = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        for (var root : roots) {
            SpanNodeVO node = buildSpanNode(root, childrenMap, visited);
            if (node != null) tree.add(node);
        }
        // A disconnected cyclic component has no root. Preserve each observed
        // span once without inventing a parent or changing its raw parent ID.
        for (var span : spans) {
            if (visited.contains(span.getSpanId())) continue;
            SpanNodeVO node = buildSpanNode(span, childrenMap, visited);
            if (node != null) tree.add(node);
        }
        return tree;
    }

    private List<SpanNodeVO> buildCollectedSpans(List<SpanEntity> spans) {
        List<SpanNodeVO> collected = new ArrayList<>();
        for (SpanEntity span : spans) {
            if (span.getSpanId() != null && span.getSpanId().startsWith("virt:")) continue;
            SpanNodeVO node = entityToVO(span);
            String original = node.getAttributes().get("graph.definition");
            String resolved = resolveArchivedDefinition(original, span);
            if (resolved != null && !resolved.equals(original)) {
                Map<String, String> attributes = new LinkedHashMap<>(node.getAttributes());
                attributes.put("graph.definition.ref", original);
                attributes.put("graph.definition", resolved);
                node.setAttributes(attributes);
            }
            node.setChildren(List.of());
            collected.add(node);
        }
        return collected;
    }

    private String selectInlineGraphDefinition(List<SpanEntity> spans, TraceDetailVO vo) {
        if (hasUnsafeSpanIdentity(spans)) {
            vo.setGraphDefinitionUnavailableReason(
                    com.observability.ingest.GraphIdentitySafety.SENSITIVE_ID_REDACTED);
            return null;
        }
        for (SpanEntity span : spans) {
            String def = parseAttributes(span.getAttributes()).get("graph.definition");
            if (def == null || def.isBlank()) continue;
            def = resolveArchivedDefinition(def, span);
            if (def == null) continue;
            if (com.observability.ingest.GraphIdentitySafety.hasUnsafeDefinition(def, objectMapper)) {
                vo.setGraphDefinitionUnavailableReason(
                        com.observability.ingest.GraphIdentitySafety.SENSITIVE_ID_REDACTED);
                return null;
            }
            if (acceptableInlineDefinition(def, span)) return def;
        }
        return null;
    }

    private boolean hasUnsafeSpanIdentity(List<SpanEntity> spans) {
        if (spans == null || spans.isEmpty()) return false;
        return spans.stream().anyMatch(span -> com.observability.ingest.GraphIdentitySafety
                .hasUnsafeSpanIdentity(parseAttributes(span.getAttributes()), objectMapper));
    }

    private String resolveArchivedDefinition(String definition, SpanEntity span) {
        String prefix = com.observability.ingest.GraphDefinitionArchive.PREFIX;
        if (definition == null || !definition.startsWith(prefix)) return definition;
        if (graphTopologies == null || span.getSystemKey() == null || span.getSystemKey().isBlank()) return null;
        String graphId = parseAttributes(span.getAttributes()).get("graph.id");
        String hash = definition.substring(prefix.length());
        if (graphId == null || graphId.isBlank() || !hash.matches("[a-f0-9]{64}")) return null;
        return graphTopologies.findBySystemKeyAndGraphIdAndContentHash(span.getSystemKey(), graphId, hash)
                .map(com.observability.ingest.GraphTopology::getDefinitionJson)
                .filter(body -> com.observability.ingest.CanonicalJson.sha256Hex(body).equals(hash))
                .filter(body -> acceptableInlineDefinition(body, span))
                .orElse(null);
    }

    private boolean acceptableInlineDefinition(String def, SpanEntity span) {
        try {
            JsonNode root = objectMapper.readTree(def);
            if (com.observability.ingest.GraphIdentitySafety.hasUnsafeDefinition(root)) return false;
            JsonNode nodes = root.get("nodes");
            if (nodes == null || !nodes.isArray() || nodes.isEmpty()) return false;
            Set<String> ids = new HashSet<>();
            for (JsonNode node : nodes) {
                String id = node.path("id").asText("");
                if (id.isBlank() || !ids.add(id)) return false;
            }
            String system = root.path("system").asText("");
            if (!system.isBlank() && span.getSystemKey() != null && !span.getSystemKey().isBlank()
                    && !system.equals(span.getSystemKey())) {
                return false;
            }
            String graphId = root.path("graphId").asText("");
            String spanGraph = parseAttributes(span.getAttributes()).get("graph.id");
            if (!graphId.isBlank() && spanGraph != null && !spanGraph.isBlank() && !graphId.equals(spanGraph)) {
                return false;
            }
            Set<String> condSeen = new HashSet<>();
            JsonNode edges = root.get("edges");
            if (edges != null && edges.isArray()) {
                for (JsonNode edge : edges) {
                    JsonNode cond = edge.get("cond");
                    if (cond == null || !cond.isObject()) continue;
                    Iterator<String> names = cond.fieldNames();
                    while (names.hasNext()) {
                        String handle = edge.path("from").asText("") + "\n" + names.next();
                        if (!condSeen.add(handle)) return false;
                    }
                }
            }
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private SpanNodeVO buildSpanNode(SpanEntity span, Map<String, List<SpanEntity>> childrenMap, Set<String> visiting) {
        String spanId = span.getSpanId();
        if (spanId != null && !visiting.add(spanId)) return null;
        SpanNodeVO node = entityToVO(span);

        List<SpanEntity> children = childrenMap.getOrDefault(spanId, List.of());
        List<SpanNodeVO> childNodes = new ArrayList<>();
        Map<SpanNodeVO, SpanEntity> childEntityByNode = new IdentityHashMap<>();
        for (var child : children) {
            SpanNodeVO childNode = buildSpanNode(child, childrenMap, visiting);
            if (childNode != null) {
                childNodes.add(childNode);
                childEntityByNode.put(childNode, child);
            }
        }
        adoptSiblingErrors(childNodes, childEntityByNode);
        node.setChildren(childNodes);
        // 归一化原始错误摘要（通用能力，与源头程序无关）：ERROR span 自带 error.* / http.* 属性时
        // 直接取；无 HTTP 状态码时沿失败子 span 继承（如 javaagent 自动生成的 HTTP CLIENT span
        // 携带 http.response.status_code=429）。仅查询侧推导，存量 trace 立即受益。
        node.setErrorSummary(deriveErrorSummary(node, childNodes));
        return node;
    }

    /**
     * 从任意 producer 的 span 信号推导原始错误摘要：
     * <ul>
     *   <li>code：error.http_status → http.response.status_code → 数值型 error.type</li>
     *   <li>message：error.message → error.exception_message → 非数值 error.type</li>
     *   <li>本 span 只有异常类名（如 TooManyRequests）而失败子 span 带 HTTP 状态码时，
     *       优先采用子 span 的 code，message 择优保留 —— HTTP 状态码是更接近根因的信号。</li>
     * </ul>
     */
    private ErrorSummaryVO deriveErrorSummary(SpanNodeVO node, List<SpanNodeVO> childNodes) {
        if (!"ERROR".equalsIgnoreCase(node.getStatusCode())) return null;
        Map<String, String> attrs = node.getAttributes() == null ? Map.of() : node.getAttributes();
        String type = blankToNull(attrs.get("error.type"));
        String status = blankToNull(attrs.get("error.http_status"));
        if (status == null) status = blankToNull(attrs.get("http.response.status_code"));
        if (status == null && type != null && type.matches("\\d{3}")) status = type;
        String message = blankToNull(attrs.get("error.message"));
        if (message == null) message = blankToNull(attrs.get("error.exception_message"));
        if (message == null) message = blankToNull(attrs.get("exception.message"));
        if (message == null && type != null) message = type;

        String code = status;
        String source = "span";
        if (code == null) {
            // 自身无 HTTP 状态码：沿失败子 span（深度优先）继承最近的数字错误码。
            for (SpanNodeVO child : childNodes) {
                ErrorSummaryVO childSummary = child == null ? null : child.getErrorSummary();
                if (childSummary != null && childSummary.code() != null) {
                    code = childSummary.code();
                    if (message == null) message = childSummary.message();
                    source = "child:" + (child.getOperationName() == null ? "?" : child.getOperationName());
                    break;
                }
            }
        }
        if (code == null && message == null) return null;
        return new ErrorSummaryVO(code, message, source);
    }

    /**
     * 兄弟归因：同 parent 下，失败且自身无 HTTP 状态码的 span，可采纳时间区间重叠、
     * 带数字错误码的 ERROR 兄弟 span（典型：javaagent 自动生成的 HTTP CLIENT span 与
     * 应用自写的 LLM span 是跨 tracer 的兄弟而非父子）。与源头程序无关的 transport 错误归因。
     */
    private void adoptSiblingErrors(List<SpanNodeVO> childNodes, Map<SpanNodeVO, SpanEntity> entityOf) {
        for (int i = 0; i < childNodes.size(); i++) {
            SpanNodeVO target = childNodes.get(i);
            if (!"ERROR".equalsIgnoreCase(target.getStatusCode())) continue;
            ErrorSummaryVO own = target.getErrorSummary();
            if (own != null && own.code() != null) continue;
            SpanEntity targetEntity = entityOf.get(target);
            for (int j = 0; j < childNodes.size(); j++) {
                if (j == i) continue;
                SpanNodeVO sibling = childNodes.get(j);
                ErrorSummaryVO siblingSummary = sibling.getErrorSummary();
                if (siblingSummary == null || siblingSummary.code() == null) continue;
                if (!temporallyOverlaps(targetEntity, entityOf.get(sibling))) continue;
                target.setErrorSummary(new ErrorSummaryVO(siblingSummary.code(),
                        own != null && own.message() != null ? own.message() : siblingSummary.message(),
                        "sibling:" + (sibling.getOperationName() == null ? "?" : sibling.getOperationName())));
                break;
            }
        }
    }

    private static boolean temporallyOverlaps(SpanEntity a, SpanEntity b) {
        if (a == null || b == null || a.getStartTime() == null || b.getStartTime() == null) return false;
        Instant aEnd = a.getEndTime() != null
                ? a.getEndTime() : a.getStartTime().plusMillis(a.getDurationMs() == null ? 0 : a.getDurationMs());
        Instant bEnd = b.getEndTime() != null
                ? b.getEndTime() : b.getStartTime().plusMillis(b.getDurationMs() == null ? 0 : b.getDurationMs());
        return !a.getStartTime().isAfter(bEnd) && !b.getStartTime().isAfter(aEnd);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private SpanNodeVO entityToVO(SpanEntity entity) {
        SpanNodeVO vo = new SpanNodeVO();
        vo.setSpanId(entity.getSpanId());
        if (entity.getStartTime() != null) vo.setStartEpochMs(entity.getStartTime().toEpochMilli());
        vo.setParentSpanId(entity.getParentSpanId());
        boolean nativeSpan = difyNativeRuns != null && difyNativeRuns.nativeTrace(List.of(entity));
        String operation = entity.getOperationName();
        if (nativeSpan && !isPresent(operation)) {
            operation = switch (Objects.toString(entity.getKind(), "")) {
                case "SERVER" -> "Dify server request";
                case "CLIENT" -> "Dify client request";
                case "PRODUCER" -> "Dify task publish";
                case "CONSUMER" -> "Dify task consume";
                default -> "Dify internal operation";
            };
        }
        vo.setOperationName(operation);
        vo.setKind(entity.getKind());
        vo.setDurationMs(entity.getDurationMs() != null ? entity.getDurationMs() : 0);
        vo.setClockSkewReason(entity.getClockSkewReason());
        vo.setStatusCode(entity.getStatusCode());

        // 解析 attributes JSON → Map
        Map<String, String> rawAttrs = parseAttributes(entity.getAttributes());
        if ("mobile-bank-jiuwen-java".equals(entity.getSystemKey())) {
            rawAttrs = OpenJiuwenCompletionPolicy.projectLegacyAttributes(rawAttrs, objectMapper);
        }
        Map<String, String> safeAttrs = com.observability.ingest.GraphIdentitySafety
                .safeAttributeProjection(rawAttrs, objectMapper);
        boolean isAuxSpan = AuxModelSummaryService.isAuxModelSpan(rawAttrs);
        if (isAuxSpan) {
            safeAttrs = AuxModelSummaryService.filterSafeAuxAttributes(safeAttrs);
        }
        Map<String, String> attrs = maybeMaskAttributes(isAuxSpan
                ? safeAttrs : overlayGovernedColumns(entity, safeAttrs));
        if (nativeSpan && difyNativeRuns.manifestManaged(entity.getSystemKey())) {
            attrs = new LinkedHashMap<>(attrs);
            attrs.keySet().removeIf(key -> key.startsWith("graph."));
        }
        vo.setAttributes(attrs);
        vo.setIoPrompt(isAuxSpan ? AuxModelIoSummary.validate(rawAttrs, "ai.io.prompt", entity.getIoPromptMasked())
                : firstNonBlank(attrs.get("ai.io.prompt"), attrs.get("graph.node.input")));
        vo.setIoResponse(isAuxSpan ? AuxModelIoSummary.validate(rawAttrs, "ai.io.response", entity.getIoResponseMasked())
                : firstNonBlank(attrs.get("ai.io.response"), attrs.get("graph.node.output")));
        vo.setSpanKind(nativeSpan ? "OTHER" : normalizeSpanKind(operation, attrs));
        if (!nativeSpan) {
            vo.setGraphId(attrs.get("graph.id"));
            vo.setGraphRunId(attrs.get("graph.run.id"));
            vo.setNodeId(attrs.get("graph.node.id"));
        }
        vo.setOutcome(attrs.containsKey("graph.node.outcome")
                ? attrs.get("graph.node.outcome")
                : attrs.get("graph.outcome"));

        // 解析 Token 信息（辅助模型 span 严禁进入正文 TokenBreakdown）
        if (!isAuxSpan && !nativeSpan) {
            TokenBreakdownVO token = parseTokenBreakdown(entity.getAttributes());
            if (token != null) {
                vo.setTokenBreakdown(token);
            }
        }

        // ── SpanTree 组件扩展字段 ──

        // Agent 名称：取 operationName
        vo.setAgentName(operation);

        // Agent 描述：kind + " span"
        String kind = entity.getKind() != null ? entity.getKind() : "INTERNAL";
        vo.setAgentDesc(kind + " span");

        // Agent 层级：根据 operationName 判断
        vo.setAgentType(determineLayer(operation));

        // LLM 调用列表：占位空数组
        vo.setLlmCalls(new ArrayList<>());

        // Duration 回退：若 durationMs==0 但有 startTime/endTime，用时间差计算
        if (vo.getDurationMs() == 0 && entity.getStartTime() != null && entity.getEndTime() != null) {
            long calcMs = entity.getEndTime().toEpochMilli() - entity.getStartTime().toEpochMilli();
            if (calcMs > 0) {
                vo.setDurationMs(calcMs);
            }
        }

        // StatusCode 默认值
        if (vo.getStatusCode() == null) {
            vo.setStatusCode("UNSET");
        }

        return vo;
    }

    private Map<String, String> maybeMaskAttributes(Map<String, String> attrs) {
        if (attrs == null || attrs.isEmpty()) {
            return attrs;
        }
        boolean enhanced = settingsService != null && settingsService.isRedactUserData();
        Map<String, String> masked = new LinkedHashMap<>();
        attrs.forEach((key, value) -> {
            if (!com.observability.ingest.IngestMaskingPolicy.isCredentialKey(key)) {
                masked.put(key, CONTENT_MASKING.maskValue(key, value, enhanced));
            }
        });
        return masked;
    }

    private String maybeMaskIo(String value) {
        return CONTENT_MASKING.maskContent(value, settingsService != null && settingsService.isRedactUserData());
    }

    static String maskSensitiveText(String value) {
        return CONTENT_MASKING.maskContent(value, true);
    }

    private static Map<String, String> overlayGovernedColumns(SpanEntity entity, Map<String, String> attrs) {
        Map<String, String> copy = new java.util.LinkedHashMap<>();
        if (attrs != null) {
            copy.putAll(attrs);
        }
        putColumn(copy, "ai.io.prompt", entity.getIoPromptMasked());
        putColumn(copy, "ai.io.response", entity.getIoResponseMasked());
        putColumn(copy, "graph.node.input", entity.getGraphNodeInput());
        putColumn(copy, "graph.node.output", entity.getGraphNodeOutput());
        return copy;
    }

    private static void putColumn(Map<String, String> attrs, String key, String value) {
        if (value != null && !value.isBlank()) {
            attrs.put(key, value);
        }
    }

    // ==================== 属性解析 ====================

    private Map<String, String> parseAttributes(String attributesJson) {
        if (attributesJson == null || attributesJson.isBlank()) return Map.of();
        // A 轨通用出口：过程原文与过程事件在进入任何 VO/序列化之前无条件剥离。
        String projected = ProcessAttributeReadPolicy.project(attributesJson, objectMapper);
        if (projected == null || projected.isBlank() || "{}".equals(projected)) return Map.of();
        try {
            Map<String, Object> decoded = objectMapper.readValue(
                    projected, new TypeReference<Map<String, Object>>() {});
            Map<String, String> raw = new LinkedHashMap<>();
            for (var entry : decoded.entrySet()) {
                Object value = entry.getValue();
                // OTLP events are arrays/objects. Keep the existing string DTO,
                // without dropping unrelated scalar semantics or identity keys.
                raw.put(entry.getKey(), value == null ? null
                        : value instanceof String text ? text
                        : objectMapper.writeValueAsString(value));
            }
            // 清洗：session_id / sessionId / user_id / userId 可能携带换行或首尾空白
            // （Core 早期未在入口 trim，导致 span 属性带 \n）。读取时统一 trim，
            // 避免 trace 列表/详情显示 test3\n 以及 trace→session 关联失败。
            for (String key : new String[]{"session_id", "sessionId", "user_id", "userId"}) {
                String v = raw.get(key);
                if (v != null) {
                    String t = v.trim();
                    if (t.isEmpty()) raw.remove(key);
                    else if (!t.equals(v)) raw.put(key, t);
                }
            }
            // Normalize source-specific session aliases before any trace↔session join.
            // OpenJiuwen Java emits openjiuwen.session_id; the solution adapter may also
            // emit session.id. Conflicting identities must not be guessed at query time.
            normalizeSessionAliases(raw);
            copyAttributeAlias(raw, "user.id", "user_id");
            copyAttributeAlias(raw, "user.id.token", "user_id");
            copyAttributeAlias(raw, "span.kind", "ai.span.kind");
            return raw;
        } catch (Exception e) {
            log.debug("[TraceQuery] Failed to parse attributes: {}", e.getMessage());
            return Map.of();
        }
    }

    private void copyAttributeAlias(Map<String, String> attrs, String source, String target) {
        String sourceValue = attrs.get(source);
        if ((attrs.get(target) == null || attrs.get(target).isBlank())
                && sourceValue != null && !sourceValue.isBlank()) {
            attrs.put(target, sourceValue.trim());
        }
    }

    private void normalizeSessionAliases(Map<String, String> attrs) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (String key : List.of(
                "session_id", "session.id", "openjiuwen.session_id", "sessionId", "conversation_id")) {
            String value = attrs.get(key);
            if (value != null && !value.isBlank()) {
                values.add(value.trim());
            }
        }
        if (values.size() > 1) {
            attrs.remove("session_id");
            attrs.put("obs.session_alias_conflict", "true");
            return;
        }
        if (!values.isEmpty()) {
            attrs.put("session_id", values.iterator().next());
        }
    }

    private TokenBreakdownVO parseTokenBreakdown(String attributesJson) {
        if (attributesJson == null || attributesJson.isBlank()) return null;
        try {
            Map<String, String> attrs = parseAttributes(attributesJson);
            if (AuxModelSummaryService.isAuxModelSpan(attrs)) return null;
            // Core 实际 emit 的是 ai.token.input / ai.token.output
            Integer sys = nullableToken(attrs, "ai.token.system");
            Integer ctx = nullableToken(attrs, "ai.token.context");
            Integer in = nullableToken(attrs, "ai.token.input", "gen_ai.usage.input_tokens",
                    "gen_ai.usage.prompt_tokens");
            Integer out = nullableToken(attrs, "ai.token.output", "gen_ai.usage.output_tokens",
                    "gen_ai.usage.completion_tokens");
            boolean hasNumericToken = java.util.stream.Stream.of(sys, ctx, in, out).anyMatch(Objects::nonNull);
            if (hasNumericToken) {
                return new TokenBreakdownVO(sys, ctx, in, out);
            }
        } catch (Exception e) {
            log.debug("[TraceQuery] Failed to parse token breakdown: {}", e.getMessage());
        }
        return null;
    }

    private Integer nullableToken(Map<String, String> attrs, String... keys) {
        for (String key : keys) {
            String value = attrs.get(key);
            if (value == null || value.isBlank()) continue;
            if (!value.trim().matches("[0-9]+")) return null;
            try { return Integer.valueOf(value.trim()); }
            catch (NumberFormatException invalid) { return null; }
        }
        return null;
    }

    private int parseIntSafe(String s) {
        if (s == null) return 0;
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) {
            try { return (int) Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) { return 0; }
        }
    }

    private int firstToken(Map<String, String> attrs, String... keys) {
        for (String key : keys) {
            String value = attrs.get(key);
            if (value != null && !value.isBlank()) {
                return parseIntSafe(value);
            }
        }
        return 0;
    }

    /**
     * 聚合一条 trace 内所有业务 span（L0:/L1-/L2:/llm:）的 token 总量。
     * 业务 token 优先取我方 ai.token.* 或 GenAI 新约定；旧 prompt/completion alias 仅作回退，
     * 避免 agent-solution 双写同一数值时重复累计。
     */
    private long aggregateTokenTotal(List<SpanEntity> spans) {
        long total = 0;
        for (var s : spans) {
            String op = s.getOperationName() == null ? "" : s.getOperationName();
            Map<String, String> a = parseAttributes(s.getAttributes());
            if (AuxModelSummaryService.isAuxModelSpan(a)) continue;
            boolean namedModelSpan = op.contains("-LLM:") || op.contains("-llm:")
                    || op.startsWith("L0:") || op.startsWith("L0-")
                    || op.startsWith("L1") || op.startsWith("L2:") || op.startsWith("L2-")
                    || op.startsWith("llm:") || op.startsWith("layered-routing");
            if (!namedModelSpan && !hasModelUsage(a)) continue;
            total += firstToken(a, "ai.token.input", "gen_ai.usage.input_tokens",
                    "gen_ai.usage.prompt_tokens");
            total += firstToken(a, "ai.token.output", "gen_ai.usage.output_tokens",
                    "gen_ai.usage.completion_tokens");
            total += parseIntSafe(a.get("ai.token.system"));
            total += parseIntSafe(a.get("ai.token.context"));
        }
        return total;
    }

    // ==================== 列表 VO 构建 ====================

    /**
     * 列表「有业务」判定：兼容既有 operation 名与标准 GenAI 语义；OpenJiuwen span 另以
     * shared GenAI semantic attributes or the platform's governed ai.span.kind.
     */
    private boolean isListBusinessSpan(SpanEntity s) {
        if (s == null) return false;
        String op = s.getOperationName();
        Map<String, String> attrs = parseAttributes(s.getAttributes());
        if (op != null && !op.isBlank()
                && (op.startsWith("L0:") || op.startsWith("L1") || op.startsWith("L2:")
                || op.startsWith("llm:"))) return true;
        if (op != null && (op.contains("-LLM:") || op.contains("-llm:"))) return true;
        if (op != null && (op.contains("DomainRouter") || op.contains("ContextRouter")
                || op.contains("SubGraphRouter") || op.contains("ChatService"))) return true;
        if (op != null && (op.startsWith("agent.graph.") || op.startsWith("agent.router"))) return true;
        if (WATERFALL_SPAN_KINDS.contains(normalizeSpanKind(op, attrs))) return true;
        String kind = s.getKind();
        return kind != null && ("GRAPH_RUN".equalsIgnoreCase(kind) || "AGENT".equalsIgnoreCase(kind)
                || "GEN_AI".equalsIgnoreCase(kind) || "GRAPH_NODE".equalsIgnoreCase(kind));
    }

    private boolean isHttpRootSpan(SpanEntity s) {
        if (s == null) return false;
        String kind = s.getKind();
        if (kind != null && ("SERVER".equalsIgnoreCase(kind) || "HTTP".equalsIgnoreCase(kind))) return true;
        String op = s.getOperationName();
        return op != null && (op.startsWith("HTTP ") || op.contains("/api/bank/chat"));
    }

    /**
     * 列表 Agents 列：本轮最终 L2 名称。单意图一个；多意图按执行序用 {@code +} 拼接，
     * 如 {@code Transfer+Chat}。不展示 L0/L1/编排图。
     */
    private String extractFinalL2Agent(List<SpanEntity> spans) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        Map<String, SpanEntity> byId = new java.util.HashMap<>();
        for (SpanEntity span : spans) {
            if (span.getSpanId() != null) byId.put(span.getSpanId(), span);
        }
        for (SpanEntity s : spans) {
            // A workflow under an L2 dispatch or another workflow belongs to that
            // owner. Independent root workflows remain valid legacy agent evidence.
            if (isWorkflowRun(s) && hasAgentOrWorkflowAncestor(s, byId)) continue;
            String label = listL2Label(s);
            if (label != null && !label.isBlank()) {
                names.add(label);
            }
        }
        if (names.isEmpty()) {
            for (SpanEntity span : spans) {
                String op = span.getOperationName();
                if (!"SKILL".equalsIgnoreCase(span.getKind()) && (op == null || !op.startsWith("skill:"))) continue;
                var attrs = parseAttributes(span.getAttributes());
                if (!"L2".equalsIgnoreCase(attrs.getOrDefault("agent.layer", attrs.get("ai.agent.layer")))) continue;
                String owner = shortL2DisplayName(attrs.getOrDefault("agent.name", attrs.get("ai.agent.name")));
                if (owner != null && !owner.isBlank()) names.add(owner);
            }
        }
        if (names.isEmpty()) {
            return null;
        }
        return String.join("+", names);
    }

    private static boolean isWorkflowRun(SpanEntity span) {
        String op = span.getOperationName();
        return "GRAPH_RUN".equalsIgnoreCase(span.getKind())
                || (op != null && op.toLowerCase(Locale.ROOT).startsWith("agent.graph.run"));
    }

    private boolean hasAgentOrWorkflowAncestor(SpanEntity span, Map<String, SpanEntity> byId) {
        String id = span.getParentSpanId();
        Set<String> visited = new java.util.HashSet<>();
        while (id != null && visited.add(id)) {
            SpanEntity parent = byId.get(id);
            if (parent == null) break;
            if (listL2Label(parent) != null) return true;
            id = parent.getParentSpanId();
        }
        return false;
    }

    private String listL2Label(SpanEntity s) {
        String op = s.getOperationName();
        if (op == null || op.isBlank()) {
            return null;
        }
        if (isWorkflowRun(s)) {
            String name = op.replaceFirst("(?i)^agent\\.graph\\.run[:\\s]*", "").trim();
            if (name.isBlank() || name.equalsIgnoreCase(op)) {
                Map<String, String> attrs = parseAttributes(s.getAttributes());
                String gid = attrs.get("graph.id");
                if (gid != null && !gid.isBlank()) {
                    name = gid.trim();
                }
            }
            if (name.isBlank() || "orchestration".equalsIgnoreCase(name)) {
                return null;
            }
            return shortL2DisplayName(name);
        }
        if (op.contains("ChatService")) {
            return "Chat";
        }
        if (op.startsWith("L2-") || op.startsWith("L2:")) {
            Map<String, String> attrs = parseAttributes(s.getAttributes());
            String agent = attrs.get("ai.agent.name");
            if (agent == null || agent.isBlank()) agent = attrs.get("agent.name");
            if (agent != null && !agent.isBlank()) return shortL2DisplayName(agent);
            return shortL2DisplayName(op);
        }
        return null;
    }

    static String shortL2DisplayName(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String name = raw.trim();
        if (name.regionMatches(true, 0, "L2-", 0, 3) || name.regionMatches(true, 0, "L2:", 0, 3)) {
            name = name.substring(3);
        }
        if ("ChatService".equalsIgnoreCase(name) || "CHAT".equalsIgnoreCase(name)) {
            return "Chat";
        }
        if (name.length() > 5 && name.regionMatches(true, name.length() - 5, "Graph", 0, 5)) {
            name = name.substring(0, name.length() - 5);
        }
        if (name.indexOf('_') >= 0) {
            StringBuilder sb = new StringBuilder();
            for (String part : name.split("_")) {
                if (part.isEmpty()) {
                    continue;
                }
                sb.append(Character.toUpperCase(part.charAt(0)));
                if (part.length() > 1) {
                    sb.append(part.substring(1).toLowerCase(Locale.ROOT));
                }
            }
            return sb.toString();
        }
        return name;
    }



    /**
     * 按 trace_id 去重枚举 trace 列表（核心修复：不再依赖"根 span"语义）。
     * 当前数据形态：真实请求入口的 HTTP SERVER span 未被导出/命名，
     * 所有 parentSpanId 为空的"根 span"都是 Core OTel 导出器发往 Collector 的 OTLP 导出 span，
     * 导致旧逻辑 findRootSpansByTimeRange + findBusinessRootSpansByTimeRange 全部落空 → 列表为空。
     * 改为枚举去重 trace_id，对每个 trace 的 spans 聚合出列表 VO。
     *
     * 二次修复：改为 findBusinessTraceIdsSince 直接在 SQL 侧过滤含业务 span（L0/L1/L2/llm）的 trace
     * 并按最近时间倒序取上限条数。此前 findDistinctTraceIdsSince 无序枚举全部 trace（含
     * SessionOutboxDispatcher 每 2s 一条的 @Scheduled 噪声 trace），噪声超过 cap 后业务 trace
     * 被截断挤出枚举窗口 → 列表"先有一条、后变空"。业务 trace 数据本身已持久化在 H2 spans 表。
     *
     * <p>★ 本路径的枚举与前缀解析都限定在 {@code readable}（服务端授权集合）内，
     * 页内 span 装载后同样按该集合过滤，跨系统串链不会外泄越权那半段。
     */
    private List<TraceListVO> collectTraceListVOs(Instant from, String intent, String sessionId,
                                                  String userId, String statusCode,
                                                  String traceId, String agent, int limit,
                                                  List<String> readable) {
        List<String> traceIds;
        NativeListMatches nativeMatches = null;
        if (traceId != null && !traceId.isBlank()) {
            traceIds = resolveTraceIds(traceId, readable);
            if (traceIds.isEmpty()) {
                return new ArrayList<>();
            }
        } else {
            // ★ 0915 修复：cap 既是候选池、也是 totalElements 的上限（totalElements = 筛选后命中条数）。
            // 旧口径上限 2000，且 limit=500 时刚好顶到 2000，一旦表内业务 trace 超过候选池，
            // 列表末页会提前"到底"（点"下一条"卡住/空白）。放开窗口为全表静态分页后，候选池
            // 必须大于全表业务 trace 数，故下限提到 TRACE_COLLECT_CAP_MIN。
            int cap = Math.min(Math.max(limit * 4, TRACE_COLLECT_CAP_MIN), TRACE_COLLECT_CAP_MAX);
            nativeMatches = findNativeListMatches(from, readable);
            if (nativeMatches.runs().isEmpty()) {
                traceIds = candidateProjectionEnabled ? spanRepository.findBusinessTraceIdsSince(from, cap, readable)
                        : spanRepository.findBusinessTraceIdsSinceLegacy(from, cap, readable);
            } else {
                var scope = nativeMatches.scope();
                traceIds = candidateProjectionEnabled
                        ? spanRepository.findProjectedTraceIdsWithNative(from, cap, readable,
                                scope.system(), scope.registration(), nativeMatches.runs().keySet())
                        : spanRepository.findLegacyTraceIdsWithNative(from, cap, readable,
                                scope.system(), scope.registration(), nativeMatches.runs().keySet());
            }
            if (traceIds.isEmpty()) {
                return new ArrayList<>();
            }
        }
        // 分批加载 spans 建 VO 并筛选：每批 200 条 traceId，解析后立刻释放大 CLOB，
        // 避免大筛选（最多 5000~20000 条 trace）一次性将全量 span attributes 驻留内存。
        final int batchSize = 200;
        List<TraceListVO> result = new ArrayList<>();
        Map<String, Optional<String>> producerSystemCache = new HashMap<>();
        for (int start = 0; start < traceIds.size(); start += batchSize) {
            List<String> batchIds = traceIds.subList(start, Math.min(start + batchSize, traceIds.size()));
            Map<String, List<SpanEntity>> spansByTrace = onlyFullyOwnedTraces(
                    groupSpansByTrace(spanRepository.findByTraceIdIn(batchIds)), readable);
            final TrustedRootContext[] lazyBatchCtx = {null};
            java.util.function.Supplier<TrustedRootContext> ctxSupplier = () -> {
                if (lazyBatchCtx[0] == null) {
                    lazyBatchCtx[0] = buildTrustedRootContext(batchIds, producerSystemCache);
                }
                return lazyBatchCtx[0];
            };

            for (String tid : batchIds) {
                List<SpanEntity> spans = spansByTrace.get(tid);
                if (spans == null || spans.isEmpty()) continue;
                spans.sort(Comparator.comparing(SpanEntity::getStartTime,
                        Comparator.nullsLast(Comparator.naturalOrder())));
                TraceListVO vo = buildTraceListVOFromSpans(spans, ctxSupplier, nativeMatches);
                if (vo == null) continue;

                if (intent != null && !intent.isBlank()) {
                    if (vo.getIntent() == null || !vo.getIntent().toUpperCase().contains(intent.toUpperCase())) continue;
                }
                if (sessionId != null && !sessionId.isBlank()) {
                    if (vo.getSessionId() == null || !vo.getSessionId().contains(sessionId)) continue;
                }
                if (userId != null && !userId.isBlank()) {
                    if (vo.getUserId() == null || !vo.getUserId().contains(userId)) continue;
                }
                if (statusCode != null && !statusCode.isBlank()) {
                    if (vo.getStatusCode() == null || !vo.getStatusCode().equalsIgnoreCase(statusCode)) continue;
                }
                if (agent != null && !agent.isBlank()) {
                    String chain = vo.getAgentChain() == null ? "" : vo.getAgentChain();
                    if (!agentChainMatches(chain, agent)) continue;
                }
                result.add(vo);
            }
        }
        return result;
    }

    private static boolean agentChainMatches(String chain, String agent) {
        String normalized = chain == null ? "" : chain.toUpperCase();
        String needle = agent.trim().toUpperCase();
        if (normalized.contains(needle)) return true;
        if (needle.startsWith("WEALTH") && needle.length() > "WEALTH".length()) return normalized.contains("WEALTH");
        if (needle.startsWith("BILL") && needle.length() > "BILL".length()) return normalized.contains("BILL");
        if (needle.startsWith("TRANSFER") && needle.length() > "TRANSFER".length()) return normalized.contains("TRANSFER");
        return false;
    }

    /**
     * 列表按 traceId 查询：先精确，再前缀（兼容输入框里贴了截断 hex）。
     * 不走时间窗枚举，避免目标 trace 不在最近 cap 条业务 trace 里时查不到。
     *
     * <p>精确命中同样要落在授权集合内：这里只按「该 trace 是否含可读 span」判定，
     * 越权系统的 trace 与不存在的 trace 都归为「无行」，响应形态一致，不暴露存在性。
     */
    private List<String> resolveTraceIds(String raw, List<String> readable) {
        String needle = sanitizeTraceIdQuery(raw);
        if (needle.length() < 6) {
            return List.of();
        }
        List<SpanEntity> exact = spanRepository.findByTraceIdOrderByStartTimeAsc(needle);
        if (!exact.isEmpty() && readable.containsAll(systemKeysOf(exact))) {
            return List.of(needle);
        }
        List<String> prefixed = spanRepository.findTraceIdsByPrefix(needle, 50, readable);
        return prefixed == null ? List.of() : prefixed;
    }

    static String sanitizeTraceIdQuery(String raw) {
        if (raw == null) return "";
        return raw.trim().replace("…", "").replace("...", "").replaceAll("[^A-Za-z0-9-]", "");
    }

    /**
     * trace 的「入口 span」：代表这次请求进来的那一层，也就是身份属性（session/user）该在的位置。
     *
     * <p>为什么不能直接取「最早 span」：Spring AI 的入口是真正的 SERVER/HTTP span，由 HTTP
     * instrumentation 在业务之前建，天然最早，所以按最早 span 读一直是对的；jiuwen 的入口是
     * 载体自己造的 {@code workflow.input}（kind=INTERNAL + {@code ai.span.kind=HTTP}），它与 SDK
     * 的 {@code L0-DomainRouter} 落在同一毫秒，落库毫秒精度截断后排序由入库顺序决定 ——
     * 于是「最早 span」有约一半概率是 L0，读不到 session/user，列表就显示 "-"（2026-12-10 实测 9/18）。
     *
     * <p>判定顺序：真实 SERVER 根 → {@code ai.span.kind=HTTP} 且带 {@code url.path} →
     * {@code operationName=workflow.input}。{@code systemKey} 非空时只在同一系统内挑，
     * 避免跨系统多根 trace 把另一段分支的身份投影到本行。
     */
    private SpanEntity semanticEntrySpan(List<SpanEntity> spans, String systemKey) {
        if (spans == null) return null;
        SpanEntity byServer = null;
        SpanEntity byHttpKind = null;
        SpanEntity byName = null;
        for (SpanEntity span : spans) {
            if (span == null) continue;
            if (systemKey != null && !systemKey.equals(span.getSystemKey())) continue;
            if (byServer == null && "SERVER".equalsIgnoreCase(span.getKind())) {
                byServer = span;
                continue;
            }
            if (byName == null && "workflow.input".equals(span.getOperationName())) {
                byName = span;
            }
            if (byHttpKind == null) {
                Map<String, String> attrs = parseAttributes(span.getAttributes());
                if ("HTTP".equalsIgnoreCase(attrs.getOrDefault("ai.span.kind", ""))
                        && attrs.containsKey("url.path")) {
                    byHttpKind = span;
                }
            }
        }
        if (byServer != null) return byServer;
        return byHttpKind != null ? byHttpKind : byName;
    }

    /**
     * trace 身份投影（{@code [sessionId, userId]}，缺省为 null）。**入口 span 优先**，
     * 其余按退化顺序补齐，保证 Spring AI 与 jiuwen 两种根形状都能读到：
     * ① 语义入口 span（见 {@link #semanticEntrySpan}）；
     * ② 最早业务 span；③ 最早 span；
     * ④ 跨全部 span 聚合（与详情侧同一口径，覆盖身份只写在非根 span 的框架）。
     *
     * <p>只做展示投影：授权过滤在调用方已经完成；session→user 的表关联仍走
     * {@link #trustedSessionIdentity} 的 systemKey/producer 校验，这里不放宽。
     */
    private String[] resolveTraceIdentity(List<SpanEntity> spans, String systemKey, SpanEntity businessSpan) {
        String sessionId = null;
        String userId = null;
        List<SpanEntity> candidates = new ArrayList<>(3);
        SpanEntity entry = semanticEntrySpan(spans, systemKey);
        if (entry != null) candidates.add(entry);
        if (businessSpan != null) candidates.add(businessSpan);
        if (!spans.isEmpty()) candidates.add(spans.get(0));
        for (SpanEntity candidate : candidates) {
            if (sessionId == null) {
                String fromUrl = extractSessionIdFromUrl(candidate.getAttributes());
                if (isPresent(fromUrl)) sessionId = fromUrl;
            }
            Map<String, String> attrs = parseAttributes(candidate.getAttributes());
            if (sessionId == null) {
                sessionId = attrs.containsKey("session_id") ? attrs.get("session_id")
                        : (attrs.containsKey("sessionId") ? attrs.get("sessionId") : attrs.get("session.id"));
            }
            if (userId == null) {
                userId = attrs.containsKey("user_id") ? attrs.get("user_id") : attrs.get("userId");
            }
            if (isPresent(sessionId) && isPresent(userId)) break;
        }
        if (!isPresent(sessionId) || !isPresent(userId)) {
            // 只在本行所属系统内聚合：一条 trace 若跨系统，另一段分支的身份不得投影到本行。
            List<SpanEntity> scoped = spans;
            if (systemKey != null) {
                scoped = new ArrayList<>(spans.size());
                for (SpanEntity span : spans) {
                    if (systemKey.equals(span.getSystemKey())) scoped.add(span);
                }
            }
            String rootAttributes = entry != null ? entry.getAttributes()
                    : (scoped.isEmpty() ? null : scoped.get(0).getAttributes());
            Map<String, String> merged = extractBusinessAttributes(scoped, rootAttributes);
            if (!isPresent(sessionId)) {
                sessionId = merged.containsKey("session_id") ? merged.get("session_id") : merged.get("sessionId");
            }
            if (!isPresent(userId)) {
                userId = merged.containsKey("user_id") ? merged.get("user_id") : merged.get("userId");
            }
        }
        return new String[]{sessionId, userId};
    }

    /**
     * 从一个 trace 的全部 spans 聚合出列表 VO（不依赖根 span）。
     * 仅当 trace 含至少一条业务 span（L0/L1/L2/llm）时才返回，否则返回 null（排除 OTLP 导出自 trace）。
     */
    private TraceListVO buildTraceListVOFromSpans(List<SpanEntity> spans) {
        return buildTraceListVOFromSpans(spans, () -> buildTrustedRootContext(
                spans == null || spans.isEmpty() || spans.get(0) == null || !isPresent(spans.get(0).getTraceId())
                        ? List.of() : List.of(spans.get(0).getTraceId()),
                new HashMap<>()), NativeListMatches.empty());
    }

    private TraceListVO buildTraceListVOFromSpans(List<SpanEntity> spans,
                                                  java.util.function.Supplier<TrustedRootContext> ctxSupplier,
                                                  NativeListMatches nativeMatches) {
        if (spans == null || spans.isEmpty()) return null;
        String traceId = spans.get(0).getTraceId();
        boolean nativeTrace = difyNativeRuns != null && difyNativeRuns.nativeTrace(spans);
        if (!nativeTrace) SpanDurationNormalizer.normalize(spans);

        NativeListRun nativeRun = null;
        SpanEntity firstBiz;
        if (nativeTrace) {
            nativeRun = nativeMatches == null ? nativeListRun(traceId, spans) : nativeMatches.runs().get(traceId);
            if (nativeRun == null || nativeRun.spanCount() != spans.size()) return null;
            firstBiz = findSpan(spans, nativeRun.owner());
            if (firstBiz == null) return null;
        } else {
            firstBiz = spans.stream().filter(this::isListBusinessSpan).findFirst().orElse(null);
            if (firstBiz == null) firstBiz = resolveTrustedBusinessEntryRoot(spans, ctxSupplier.get());
            if (firstBiz == null) return null;
        }

        TraceListVO vo = new TraceListVO();
        vo.setTraceId(traceId);

        SpanEntity first = spans.get(0);
        vo.setTimestamp(first.getStartTime());
        vo.setSystemKey(first.getSystemKey());
        TraceDuration duration = nativeRun == null
                ? resolveTraceDuration(containsGraphStructure(spans) ? spans : extractLastAgentChain(spans))
                : nativeRun.timing().duration();
        vo.setDurationMs(duration.milliseconds());
        vo.setDurationStatus(duration.status());
        vo.setDurationReason(duration.reason());

        // Trace 状态代表最终请求结果；失败后被同一 LLM 父 Span 的后续成功尝试恢复，
        // 只记录 retryRecovered，不把整条最终成功的 Trace 误报为 ERROR。
        TraceStatusProjection traceStatus = resolveTraceStatus(spans, !nativeTrace);
        vo.setStatusCode(traceStatus.statusCode());
        vo.setRetryRecovered(traceStatus.retryRecovered());
        vo.setStatusDot("ERROR".equals(traceStatus.statusCode()) ? "ERR" : traceStatus.statusCode());

        // sessionId / userId：入口 span 优先（见 resolveTraceIdentity），回退 Session 表。
        // 旧实现只读 firstBiz，并在 biz != first 时才回退 first —— jiuwen 的 L0-DomainRouter
        // 恰好同时是 firstBiz 与 first（与根 workflow.input 同毫秒），回退分支永不触发，两列双空。
        SpanEntity biz = firstBiz != null ? firstBiz : first;
        String[] identity = resolveTraceIdentity(spans, first.getSystemKey(), biz);
        String sessionId = identity[0];
        String userId = identity[1];
        // 0905 性能修复：session 的 userId 兜底改为调用方批量预取（原为每 trace 一次 findBySessionId 的 N+1）；
        // sessionDomain 在该路径为死赋值（buildTraceSummaryFromSpans 不消费），一并移除
        vo.setUserId(userId);
        vo.setSessionId(sessionId);

        // 单请求视角：意图与 Agent 路径取该 trace 内「最后一段」业务链，
        // 避免把被多轮复用同一个 traceId 的整段会话当成一次请求（表现为"session 内容"）。
        String[] summary = buildTraceSummaryFromSpans(spans);
        String resolvedIntent = summary[0];
        if (resolvedIntent == null || resolvedIntent.isBlank() || "未识别".equals(resolvedIntent)) {
            Map<String, String> rootAttrs = parseAttributes(first.getAttributes());
            resolvedIntent = rootAttrs.getOrDefault("intent", rootAttrs.get("domain"));
        }
        vo.setIntent(resolvedIntent != null && !resolvedIntent.isBlank() ? resolvedIntent : "未识别");
        vo.setIntentSequence(buildTraceIntentSequenceFromSpans(spans));
        if (nativeRun != null) {
            vo.setDifyWorkflow(true);
            vo.setWorkflowName(nativeRun.name());
            vo.setWorkflowStatus(nativeRun.status());
            vo.setAgentChain(nativeRun.name());
            vo.setLlmCalls(nativeRun.models().calls());
            vo.setTtftMs(nativeRun.models().ttft());
            vo.setTokenTotal(nativeRun.models().tokens());
        } else {
            // Only a unique entry span can override the observed routing sequence.
            var roots = spans.stream().filter(s -> isBlank(s.getParentSpanId())
                    || s.getParentSpanId().chars().allMatch(c -> c == '0')).limit(2).toList();
            if (roots.size() == 1) {
                var attrs = parseAttributes(roots.get(0).getAttributes());
                var terminal = attrs.get("intent");
                if (!isBlank(terminal) && !isRouterOperation(roots.get(0).getOperationName())
                        && terminal.matches("[a-zA-Z0-9_.:-]{1,96}")) {
                    vo.setFinalIntent(terminal);
                }
            }
            vo.setLlmCalls((int) spans.stream().filter(s -> "GEN_AI".equals(
                    normalizeSpanKind(s.getOperationName(), parseAttributes(s.getAttributes())))).count());
            String l2Agent = extractFinalL2Agent(spans);
            vo.setAgentChain(l2Agent != null && !l2Agent.isBlank() ? l2Agent : summary[1]);
            vo.setTtftMs(computeTTFT(spans));
            long tokens = aggregateTokenTotal(spans);
            vo.setTokenTotal(tokens > 0 ? tokens : null);
        }

        return vo;
    }

    private record TrustedRootContext(boolean bankRegistered,
                                      Set<String> allowedServices,
                                      Map<String, List<com.observability.session.SessionFactEvent>> receiptsByTrace,
                                      boolean receiptsPreloaded) {
        List<com.observability.session.SessionFactEvent> receiptsFor(String traceId) {
            if (!receiptsPreloaded || receiptsByTrace == null || traceId == null) return List.of();
            return receiptsByTrace.getOrDefault(traceId, List.of());
        }
    }

    private TrustedRootContext buildTrustedRootContext(Collection<String> candidateTraceIds,
                                                       Map<String, Optional<String>> producerSystemCache) {
        if (systemDirectory == null) {
            return new TrustedRootContext(false, Set.of(), null, false);
        }
        var registered = systemDirectory.systems().stream()
                .filter(s -> com.observability.ingest.BankInputExecutionIdentity.SYSTEM.equals(s.systemKey()))
                .toList();
        boolean bankRegistered = false;
        Set<String> allowedServices = Set.of();
        if (registered.size() == 1 && "ACTIVE".equals(registered.get(0).status())
                && com.observability.ingest.BankInputExecutionIdentity.SYSTEM.equals(
                        lookupSystemKeyForProducer(com.observability.ingest.BankInputExecutionIdentity.PRODUCER,
                                producerSystemCache).orElse(null))) {
            bankRegistered = true;
            allowedServices = registered.get(0).resourceServiceNames();
        }
        Map<String, List<com.observability.session.SessionFactEvent>> receiptsByTrace = null;
        boolean receiptsPreloaded = false;
        if (bankRegistered && sessionFactEvents != null && candidateTraceIds != null) {
            receiptsByTrace = new HashMap<>();
            receiptsPreloaded = true;
            if (candidateTraceIds.size() == 1) {
                String onlyTraceId = candidateTraceIds.iterator().next();
                List<com.observability.session.SessionFactEvent> found =
                        sessionFactEvents.findByTraceIdAndSystemKey(
                                onlyTraceId, com.observability.ingest.BankInputExecutionIdentity.SYSTEM);
                if (found != null && !found.isEmpty()) {
                    receiptsByTrace.put(onlyTraceId, found);
                }
            } else if (!candidateTraceIds.isEmpty()) {
                List<com.observability.session.SessionFactEvent> all =
                        sessionFactEvents.findByTraceIdInAndSystemKey(
                                candidateTraceIds, com.observability.ingest.BankInputExecutionIdentity.SYSTEM);
                if (all != null) {
                    for (var ev : all) {
                        if (ev != null && isPresent(ev.getTraceId())) {
                            receiptsByTrace.computeIfAbsent(ev.getTraceId(), k -> new ArrayList<>()).add(ev);
                        }
                    }
                }
            }
        }
        return new TrustedRootContext(bankRegistered, allowedServices, receiptsByTrace, receiptsPreloaded);
    }

    /**
     * D8 窄口径：识别已受理的可信业务入口根（workflow.input + BankInputExecutionIdentity）。
     * 校验：唯一 ACTIVE 注册 system/producer、同 Trace 唯一真实根（拒绝仅子节点与多根歧义）、
     * 完整执行组、session/turn 归属以及已有回执一致性；无回执时仍保留技术根可见且不补造业务字段。
     */
    private SpanEntity resolveTrustedBusinessEntryRoot(List<SpanEntity> spans, TrustedRootContext ctx) {
        if (spans == null || spans.isEmpty() || ctx == null || !ctx.bankRegistered()) return null;
        var allowedServices = ctx.allowedServices();
        String traceId = spans.get(0).getTraceId();
        if (!isPresent(traceId)) return null;

        SpanEntity uniqueRoot = null;
        for (SpanEntity s : spans) {
            if (s == null || !traceId.equals(s.getTraceId())
                    || !com.observability.ingest.BankInputExecutionIdentity.SYSTEM.equals(s.getSystemKey())) {
                return null;
            }
            if (com.observability.repository.SpanBusinessCandidate.isRootParent(s.getParentSpanId())) {
                if (uniqueRoot != null) return null; // multi-root ambiguity
                uniqueRoot = s;
            }
        }
        if (uniqueRoot == null || !isPresent(uniqueRoot.getSpanId())) return null;
        String svc = uniqueRoot.getServiceName();
        if (isPresent(svc) && !com.observability.ingest.BankInputExecutionIdentity.PRODUCER.equals(svc)
                && !allowedServices.contains(svc)) {
            return null;
        }
        var meta = com.observability.repository.SpanBusinessCandidate.parseTrustedEntryRoot(
                uniqueRoot.getSystemKey(), uniqueRoot.getParentSpanId(),
                uniqueRoot.getOperationName(), uniqueRoot.getAttributes());
        if (meta == null) return null;

        List<com.observability.session.SessionFactEvent> receipts = ctx.receiptsFor(traceId);
        if (receipts != null) {
            for (var receipt : receipts) {
                if (receipt == null) continue;
                if (!com.observability.ingest.BankInputExecutionIdentity.PRODUCER.equals(receipt.getProducer())) {
                    return null;
                }
                if (!meta.sessionId().equals(receipt.getSessionId())) return null;
                if (isPresent(receipt.getTurnId()) && !meta.turnId().equals(receipt.getTurnId())) return null;
                if (isPresent(receipt.getSafeProjectionJson())) {
                    try {
                        JsonNode proj = objectMapper.readTree(receipt.getSafeProjectionJson());
                        JsonNode execNode = proj.get("input_execution_id");
                        if (execNode != null && execNode.isTextual() && !meta.executionId().equals(execNode.textValue())) {
                            return null;
                        }
                        JsonNode reqNode = proj.get("request_id");
                        if (meta.requestId() != null && reqNode != null && reqNode.isTextual()
                                && !meta.requestId().equals(reqNode.textValue())) {
                            return null;
                        }
                    } catch (Exception ignored) {
                        return null;
                    }
                }
            }
        }
        return uniqueRoot;
    }

    /**
     * 计算 Trace 列表使用的最终状态。
     *
     * <p>根 HTTP 请求的非 2xx 优先视为最终失败；其余 ERROR Span 只有在同一父 Span
     * 下存在同操作、时间上位于失败尝试之后且成功的 Client Span 时才视为已恢复重试。
     * 原始 Span 的 ERROR 状态不被修改，详情和错误指标仍可看到该失败尝试。</p>
     */
    private TraceStatusProjection resolveTraceStatus(List<SpanEntity> spans, boolean correlateRetriesByOperation) {
        SpanEntity root = findTraceRootSpan(spans);
        if (root != null && isErrorStatus(root.getStatusCode())) {
            return new TraceStatusProjection("ERROR", false);
        }

        Integer rootHttpStatus = httpResponseStatus(root);
        if (rootHttpStatus != null && !isSuccessHttpStatus(rootHttpStatus)) {
            return new TraceStatusProjection("ERROR", false);
        }

        boolean retryRecovered = false;
        for (SpanEntity span : spans) {
            if (!isErrorStatus(span.getStatusCode())) {
                continue;
            }
            // Sanitized native operation names identify a category rather than a retry target.
            if (correlateRetriesByOperation && isRecoveredClientAttempt(span, spans)) {
                retryRecovered = true;
                continue;
            }
            return new TraceStatusProjection("ERROR", false);
        }
        if (root == null || !isBlank(root.getParentSpanId()))
            return new TraceStatusProjection("UNSET", retryRecovered);
        var workflow = parseAttributes(root.getAttributes()).getOrDefault("workflow.status", "");
        if ("WAITING_USER".equalsIgnoreCase(workflow) || "CANCELLED".equalsIgnoreCase(workflow))
            return new TraceStatusProjection(workflow.toUpperCase(java.util.Locale.ROOT), retryRecovered);
        if ("disconnected".equalsIgnoreCase(workflow))
            return new TraceStatusProjection("UNSET", retryRecovered);
        // Business outcomes are resolved independently from exact turns / registered facts.
        boolean confirmed = "OK".equalsIgnoreCase(root.getStatusCode()) || rootHttpStatus != null;
        return new TraceStatusProjection(confirmed ? "OK" : "UNSET", retryRecovered);
    }

    private SpanEntity findTraceRootSpan(List<SpanEntity> spans) {
        for (SpanEntity span : spans) {
            if (isBlank(span.getParentSpanId()) && "SERVER".equalsIgnoreCase(span.getKind())) {
                return span;
            }
        }
        for (SpanEntity span : spans) {
            if (isBlank(span.getParentSpanId())) {
                return span;
            }
        }
        return spans.isEmpty() ? null : spans.get(0);
    }

    private boolean isRecoveredClientAttempt(SpanEntity failed, List<SpanEntity> spans) {
        if (!"CLIENT".equalsIgnoreCase(failed.getKind()) || isBlank(failed.getParentSpanId())) {
            return false;
        }
        for (SpanEntity candidate : spans) {
            if (candidate == failed
                    || !failed.getParentSpanId().equals(candidate.getParentSpanId())
                    || !Objects.equals(failed.getOperationName(), candidate.getOperationName())
                    || !startsAfter(failed, candidate)) {
                continue;
            }
            if (isSuccessfulClientAttempt(candidate)) {
                return true;
            }
        }
        return false;
    }

    private boolean isSuccessfulClientAttempt(SpanEntity span) {
        if (!"CLIENT".equalsIgnoreCase(span.getKind()) || isErrorStatus(span.getStatusCode())) {
            return false;
        }
        Integer httpStatus = httpResponseStatus(span);
        if (httpStatus != null) {
            return isSuccessHttpStatus(httpStatus);
        }
        return "OK".equalsIgnoreCase(span.getStatusCode());
    }

    private boolean startsAfter(SpanEntity failed, SpanEntity candidate) {
        if (failed.getEndTime() != null && candidate.getStartTime() != null) {
            return !candidate.getStartTime().isBefore(failed.getEndTime());
        }
        return failed.getStartTime() != null && candidate.getStartTime() != null
                && candidate.getStartTime().isAfter(failed.getStartTime());
    }

    private Integer httpResponseStatus(SpanEntity span) {
        if (span == null) {
            return null;
        }
        Map<String, String> attrs = parseAttributes(span.getAttributes());
        for (String key : List.of("http.response.status_code", "http.status_code", "http.response.status")) {
            String value = attrs.get(key);
            if (value == null || value.isBlank()) {
                continue;
            }
            try {
                return Integer.valueOf(value.trim());
            } catch (NumberFormatException ignored) {
                // Continue through the compatible attribute names.
            }
        }
        return null;
    }

    private boolean isSuccessHttpStatus(int status) {
        return status >= 200 && status < 300;
    }

    private boolean isErrorStatus(String status) {
        return "ERROR".equalsIgnoreCase(status);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String extractSessionIdFromUrl(String attributesJson) {
        if (attributesJson == null || attributesJson.isBlank()) return null;
        try {
            Map<String, String> attrs = parseAttributes(attributesJson);
            String query = firstNonBlank(
                    attrs.get("url.query"),
                    attrs.get("http.query"),
                    queryOf(attrs.get("url.full")),
                    queryOf(attrs.get("http.url")),
                    queryOf(attrs.get("http.target")),
                    queryOf(attrs.get("url.path")));
            if (query == null || query.isBlank()) {
                return firstNonBlank(
                        attrs.get("session.id"),
                        attrs.get("session_id"),
                        attrs.get("sessionId"));
            }

            // 解析 query string 中的 sessionId
            for (String pair : query.split("&")) {
                int idx = pair.indexOf("=");
                if (idx > 0) {
                    String key = pair.substring(0, idx);
                    String value = pair.substring(idx + 1);
                    if ("sessionId".equals(key) || "session_id".equals(key) || "session.id".equals(key)) {
                        try { return java.net.URLDecoder.decode(value, "UTF-8").trim(); } catch (Exception ex) { return value.trim(); }
                    }
                }
            }
            return firstNonBlank(
                    attrs.get("session.id"),
                    attrs.get("session_id"),
                    attrs.get("sessionId"));
        } catch (Exception e) {
            log.debug("[TraceQuery] Failed to extract sessionId from url.query: {}", e.getMessage());
        }
        return null;
    }

    private static String queryOf(String urlOrPath) {
        if (urlOrPath == null || urlOrPath.isBlank()) {
            return null;
        }
        int queryAt = urlOrPath.indexOf('?');
        if (queryAt < 0 || queryAt >= urlOrPath.length() - 1) {
            return null;
        }
        return urlOrPath.substring(queryAt + 1);
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    // ==================== 业务属性跨 Span 提取 ====================

    /**
     * 跨所有 Span 提取业务属性（userId / sessionId / intent / token 等）。
     *
     * OTel 自动 Span（根 Span）通常由 Micrometer Bridge 生成，不含业务
     * 属性。业务属性由 Agent 层在自己创建的 Span 上注入。此方法先检查
     * rootSpan 的 attributes，对于缺失的 key 再从所有子 Span 中补齐。
     *
     * @param traceId         Trace ID
     * @param rootAttributes  根 Span 的 attributes JSON 字符串（可为 null）
     * @return 聚合后的业务属性 Map
     */
    private Map<String, String> extractBusinessAttributes(List<SpanEntity> authorizedSpans,
                                                          String rootAttributes) {
        // 第一步：解析根 Span 属性
        Map<String, String> merged = new HashMap<>();
        if (rootAttributes != null && !rootAttributes.isBlank()) {
            merged.putAll(parseAttributes(rootAttributes));
        }

        // 第二步：补齐缺失的关键属性
        // 定义需要跨 Span 搜索的关键属性
        String[] keyAttrs = {"user_id", "userId", "session_id", "sessionId",
                "intent", "domain", "ai.token.system", "ai.token.context",
                "ai.token.output", "llm.first_token_time",
                "ai.io.prompt", "ai.io.response"};

        boolean needSearch = false;
        for (String key : keyAttrs) {
            if (!merged.containsKey(key)) {
                needSearch = true;
                break;
            }
        }

        if (!needSearch) return merged;

        // 第三步：从所有子 Span 中查找缺失属性
        try {
            for (SpanEntity span : authorizedSpans) {
                if (span.getAttributes() == null || span.getAttributes().isBlank()) continue;

                // 只跳过「已经解析过的那一个 span」，不能按「无 parent」判定：真正的 trace 根恰好没有
                // parent（jiuwen 的 workflow.input 就是这种根），跳过它等于把唯一带 session/user 的
                // span 一起丢掉 —— 详情曾因此显示「未采集」，而同一份属性在列表/详情里明明可读。
                if (rootAttributes != null && rootAttributes.equals(span.getAttributes())) continue;

                Map<String, String> childAttrs = parseAttributes(span.getAttributes());
                for (String key : keyAttrs) {
                    if (!merged.containsKey(key) && childAttrs.containsKey(key)) {
                        merged.put(key, childAttrs.get(key));
                    }
                }

                // 如果所有关键属性都齐了，提前退出
                boolean allFound = true;
                for (String key : keyAttrs) {
                    if (!merged.containsKey(key)) { allFound = false; break; }
                }
                if (allFound) break;
            }
        } catch (Exception e) {
            log.debug("[TraceQuery] Failed to search child spans for attributes: {}", e.getMessage());
        }

        return merged;
    }

    // ==================== Agent 链构建 ====================

    private String buildAgentChain(String traceId) {
        try {
            List<SpanEntity> spans = spanRepository.findByTraceIdOrderByStartTimeAsc(traceId);
            List<String> layers = new ArrayList<>();
            for (var s : spans) {
                String name = s.getOperationName();
                if (name != null) {
                    if (name.contains("DomainRouter") || name.contains("L0")) {
                        if (!layers.contains("L0")) layers.add("L0");
                    } else if (name.contains("L1") || name.contains("Intent")) {
                        if (!layers.contains("L1")) layers.add("L1");
                    } else if (name.contains("L2") || name.contains("Service") || name.contains("Graph")) {
                        if (!layers.contains("L2")) layers.add("L2");
                    }
                }
            }
            return layers.isEmpty() ? "N/A" : String.join("→", layers);
        } catch (Exception e) {
            return "N/A";
        }
    }

    // ==================== IO 数据查找 ====================

    /**
     * 在 Span 树中递归查找第一个包含 IO 数据的节点（ioPrompt 或 ioResponse）
     */
    /**
     * Enrich business spans with userMessage/aiResponse from SessionTurn table,
     * since OTel span attributes may be empty (生产端按安全策略不写 Prompt).
     *
     * <p>v1.2（0826）：回填范围在旧版 {@code L0:/L1-/L2:} 业务 span 基础上扩展
     * {@code GRAPH_RUN} 根 span —— Graph Run 代表整轮业务执行，其 IO 即该轮
     * 用户输入与最终回答。GRAPH_NODE / 原子调用 span 不做轮次级回填，其 IO
     * 仅来自 {@code ai.io.prompt} / {@code ai.io.response} 受控投影。</p>
     */
    private void enrichBusinessSpans(List<SpanNodeVO> spans, com.observability.model.SessionTurn turn) {
        for (var span : spans) {
            if (isTurnLevelBusinessSpan(span)) {
                if (span.getIoPrompt() == null || span.getIoPrompt().isBlank()) {
                    span.setIoPrompt(maybeMaskIo(turn.getUserMessage()));
                }
                if (span.getIoResponse() == null || span.getIoResponse().isBlank()) {
                    span.setIoResponse(maybeMaskIo(turn.getAiResponse()));
                }
            }
            if (span.getChildren() != null) {
                enrichBusinessSpans(span.getChildren(), turn);
            }
        }
    }

    /**
     * 判定 span 是否为「轮次级业务 span」——其 IO 可用 SessionTurn 回填：
     * 旧版 L0:/L1-/L2: 命名，或语义 kind = GRAPH_RUN（Graph Run 根）。
     */
    private boolean isTurnLevelBusinessSpan(SpanNodeVO span) {
        String name = span.getOperationName();
        if (name != null && (name.startsWith("L0:") || name.startsWith("L1-") || name.startsWith("L2:"))) {
            return true;
        }
        return "GRAPH_RUN".equals(span.getSpanKind());
    }


    // ==================== 瀑布图构建 ====================

    /**
     * 将 Span 树展平为瀑布图格式的列表。
     * 每个元素为 Map，包含 spanId, parentSpanId, operationName, durationMs,
     * startOffsetMs（相对于 trace 起始的偏移）, layer（L0/L1/L2）, spanKind,
     * label（语义标签）, color。业务判定见 {@link #WATERFALL_SPAN_KINDS}。
     */
    private List<Object> buildWaterfallSpans(List<SpanNodeVO> spanTree,
                                              Map<String, SpanEntity> spanMap,
                                              long traceStartEpochMs) {
        List<Object> waterfall = new ArrayList<>();
        for (SpanNodeVO node : spanTree) {
            flattenForWaterfall(node, spanMap, traceStartEpochMs, 0, waterfall);
        }
        return waterfall;
    }

    /** 瀑布图展示的语义 span 集合（v1.2 §4.4）：Graph 骨架 + AI 语义原子调用（含独立辅助模型）。 */
    private static final java.util.Set<String> WATERFALL_SPAN_KINDS = java.util.Set.of(
            "GRAPH_RUN", "GRAPH_NODE", "AGENT", "GEN_AI",
            "EMBEDDING", "RERANK", "RECOMMENDATION",
            "RAG", "MCP", "SKILL", "TOOL");

    private void flattenForWaterfall(SpanNodeVO node,
                                      Map<String, SpanEntity> spanMap,
                                      long traceStartEpochMs,
                                      int depth,
                                      List<Object> result) {
        String opName = node.getOperationName();
        String spanKind = node.getSpanKind();

        // v1.2（0826）：业务判定由旧版 operationName 前缀（L0:/L1/L2:/llm:）改为
        // 语义 spanKind 集合 —— 修复 agent.graph.* 真实数据被排除导致瀑布图为空。
        // 旧版前缀 span 经 normalizeSpanKind 归入 GEN_AI/AGENT，天然兼容。
        // NOTE: the HTTP root span (SERVER /api/bank/chat) is intentionally excluded here.
        // The E2E 总耗时 bar is rendered by the frontend WaterfallChart from totalMs,
        // so including the HTTP root would create a duplicate, mislabeled E2E row.
        boolean isBusiness = spanKind != null && WATERFALL_SPAN_KINDS.contains(spanKind);
        if (!isBusiness) {
            // Still recurse into children to find business spans
            if (node.getChildren() != null) {
                for (SpanNodeVO child : node.getChildren()) {
                    flattenForWaterfall(child, spanMap, traceStartEpochMs, depth, result);
                }
            }
            return;
        }

        SpanEntity entity = spanMap.get(node.getSpanId());
        long startOffsetMs = 0;
        if (entity != null && entity.getStartTime() != null) {
            startOffsetMs = entity.getStartTime().toEpochMilli() - traceStartEpochMs;
        }

        String layer = determineLayer(opName);
        String color = getLayerColor(layer);

        // Build a readable label for the waterfall
        String label = buildWaterfallLabel(opName, layer, node);

        Map<String, Object> ws = new LinkedHashMap<>();
        ws.put("spanId", node.getSpanId());
        ws.put("parentSpanId", node.getParentSpanId());
        if (node.getOrphanReason() != null) ws.put("orphanReason", node.getOrphanReason());
        ws.put("operationName", opName);
        ws.put("label", label);
        ws.put("durationMs", node.getDurationMs());
        ws.put("startOffsetMs", startOffsetMs);
        ws.put("layer", layer);
        ws.put("spanKind", spanKind);
        ws.put("color", color);
        // v1.3 D4：嵌套深度（根 = 0），前端按 depth 做行缩进
        ws.put("depth", depth);
        result.add(ws);

        if (node.getChildren() != null) {
            for (SpanNodeVO child : node.getChildren()) {
                flattenForWaterfall(child, spanMap, traceStartEpochMs, depth + 1, result);
            }
        }
    }

    /**
     * Build a human-readable label for waterfall rows.
     *
     * <p>v1.3 D4（0827）通用化：行标签 = operation name，仅剥离埋点约定前缀
     * （agent.graph.run / agent.graph.node / agent.router / rag: / mcp: / skill: / llm:），
     * 得到裸 span 名称（如 {@code bank.transfer}、{@code route}、{@code qwen3-8b}）。
     * 删除 v1.2 的「L0 领域路由 · LLM选L1」「L2 业务执行」等定制文案——业界瀑布图
     * （Jaeger/Tempo/Langfuse）行即 span 名称，语义由 spanKind chip + 色条表达。</p>
     */
    private String buildWaterfallLabel(String opName, String layer, SpanNodeVO node) {
        if (opName == null || opName.isBlank()) return "unknown";
        String label = opName
                .replaceFirst("(?i)^agent\\.graph\\.run[:\\s]*", "")
                .replaceFirst("(?i)^agent\\.graph\\.node[:\\s]*", "")
                .replaceFirst("(?i)^agent\\.router[:\\s]*", "")
                .replaceFirst("(?i)^(rag|mcp|skill|llm)[:\\s]*", "")
                .trim();
        return label.isEmpty() ? opName : label;
    }

    /**
     * 根据 operationName 判断 Agent 层级
     */
    private String determineLayer(String operationName) {
        if (operationName == null) return "L0";
        if (operationName.contains("L1-LLM1")) return "L1-LLM1";
        if (operationName.contains("L1-LLM2")) return "L1-LLM2";
        if (operationName.contains("L0") || isL0EnvelopeName(operationName)) return "L0";
        if (operationName.contains("L1") || operationName.contains("Intent")) return "L1";
        if (operationName.contains("L2") || operationName.contains("Service") || operationName.contains("Graph")) return "L2";
        return "L0";
    }

    /**
     * 产品语义 span_kind 规范化（契约 02-接口与事件契约 §5.1）。
     *
     * 优先取上游显式声明的 ai.span.kind（目前仅 Graph listener 声明 GRAPH_RUN/GRAPH_NODE），
     * 其余 span 按上游埋点约定的 operation_name 前缀与安全属性推导：
     * <pre>
     * agent.graph.run*   → GRAPH_RUN   （GraphTraceLifecycleListener）
     * agent.graph.node*  → GRAPH_NODE  （GraphTraceLifecycleListener）
     * agent.router*      → AGENT       （DomainRouter 路由决策）
     * RAG:retrieve/rerank→ RAG         （ObsDocumentRetriever / ObsReRanker，rag.* 属性）
     * MCP:&lt;tool&gt;         → MCP         （McpToolCallback，mcp.tool.name 属性）
     * skill:&lt;name&gt;        → SKILL       （ReactAgent 执行 SKILL.md 方法论，skill.name 属性）
     * L0:模型 / llm:* 等 → GEN_AI      （ObsChatModel "&lt;layer&gt;:&lt;model&gt;"、Spring AI gen_ai.* 属性）
     * tool.*             → TOOL
     * http.*             → HTTP；db.* → DB
     * 其余               → OTHER
     * </pre>
     * 枚举对齐业界（OpenInference/OpenTelemetry GenAI 语义约定）：LLM↔GEN_AI、
     * CHAIN/AGENT↔AGENT、RETRIEVER↔RAG、TOOL/MCP、SKILL 为本项目业务扩展
     * （L2 业务能力单元，语义上是 AGENT/CHAIN 的具名子类型）。
     */
    private String normalizeSpanKind(String operationName, Map<String, String> attrs) {
        return classifySpanKind(operationName, attrs);
    }

    /**
     * Shared semantic span kind classifier used by both {@link TraceQueryService} and
     * {@link AuxModelSummaryService}. Auxiliary model namespace ({@code ai.aux.*} or
     * explicit auxiliary {@code ai.span.kind}) is evaluated strictly BEFORE generic
     * {@code GEN_AI} inference so auxiliary spans never pollute generation LLM counts.
     */
    static String classifySpanKind(String operationName, Map<String, String> attrs) {
        String auxKind = AuxModelSummaryService.resolveAuxKind(attrs);
        if (auxKind != null) {
            return auxKind;
        }
        Map<String, String> safeAttrs = attrs == null ? Map.of() : attrs;
        String declared = safeAttrs.get("ai.span.kind");
        if (declared != null && !declared.isBlank()) {
            return normalizeLegacySpanKind(declared.trim().toUpperCase(java.util.Locale.ROOT));
        }
        String genAiKind = genAiSemanticKind(safeAttrs);
        if (genAiKind != null) {
            return genAiKind;
        }
        String op = operationName == null ? "" : operationName.trim();
        String lower = op.toLowerCase(java.util.Locale.ROOT);

        if (lower.startsWith("agent.graph.run")) return "GRAPH_RUN";
        if (lower.startsWith("agent.graph.node")) return "GRAPH_NODE";
        // RAG：上游 ObsDocumentRetriever/ObsReRanker（RAG:retrieve / RAG:rerank + rag.* 属性）
        if (lower.startsWith("rag:") || safeAttrs.containsKey("rag.retriever") || safeAttrs.containsKey("rag.doc.count")) {
            return "RAG";
        }
        // MCP：上游 McpToolCallback（MCP:<tool> + mcp.tool.name 属性）
        if (lower.startsWith("mcp:") || safeAttrs.containsKey("mcp.tool.name")) return "MCP";
        // SKILL：ReactAgent 执行 SKILL.md（skill:<name> + skill.name 属性）
        if (lower.startsWith("skill:") || safeAttrs.containsKey("skill.name")) return "SKILL";
        // GEN_AI：ObsChatModel 的 "<layer>:<model>"（如 L0:qwen-plus）、Spring AI gen_ai.* span
        if (safeAttrs.containsKey("gen_ai.request.model") || safeAttrs.containsKey("gen_ai.response.model")
                || safeAttrs.containsKey("model.name") || safeAttrs.containsKey("ai.token.input")
                || safeAttrs.containsKey("ai.token.output")) {
            return "GEN_AI";
        }
        if (lower.contains("-llm:") || lower.startsWith("llm:") || lower.contains("chatmodel") || lower.contains("genai")) return "GEN_AI";
        if (op.matches("(?i)^L[012][^:]*:.*")) return "GEN_AI";
        // AGENT：路由/编排决策（DomainRouter：agent.router L0）
        if (lower.startsWith("agent.router")) return "AGENT";
        if (op.matches("(?i)^L\\d+-[A-Za-z0-9_]+$")) return "AGENT";
        // TOOL / HTTP / DB
        if (lower.startsWith("tool") || lower.contains("tool.") || safeAttrs.containsKey("tool.name")) return "TOOL";
        if (safeAttrs.containsKey("http.request.method") || safeAttrs.containsKey("http.response.status_code")
                || lower.startsWith("http")) return "HTTP";
        if (safeAttrs.containsKey("db.system") || lower.startsWith("db")) return "DB";
        return "OTHER";
    }

    /**
     * Shared GenAI semantic keys. openJiuwen / LangSmith / Dify all write these;
     * the mapping is by attribute KEY PRESENCE + VALUE DOMAIN, never by framework name.
     *
     * <p>Two span-kind keys coexist and must not misfire on each other:
     * <ul>
     *   <li>{@code gen_ai.span.kind} — Dify. Value domain is pinned to
     *       {@code LLM / RETRIEVER / TOOL / TASK} (57 §1 LangChain uses a different key).</li>
     *   <li>{@code gen_ai.span.type} — LangSmith. Value domain is
     *       {@code chat / execute_tool / agent / retriever / llm …}.</li>
     * </ul>
     * When both keys are present the Dify key wins and a warning is logged: that combination
     * is not expected from any single exporter, so it means a key collision upstream.
     * A token outside every known domain falls through so the span stays on the tree as OTHER.
     */
    private static String genAiSemanticKind(Map<String, String> attrs) {
        if (attrs == null || attrs.isEmpty()) {
            return null;
        }
        // Dify key: only the four documented tokens are honoured, so a LangSmith value
        // (chat/execute_tool/agent) written into this key cannot be misread.
        String fromDifyKind = mapDifySpanKindToken(attrs.get("gen_ai.span.kind"));
        String fromType = mapGenAiToken(attrs.get("gen_ai.span.type"));
        boolean bothKeysPresent = isNotBlank(attrs.get("gen_ai.span.kind"))
                && isNotBlank(attrs.get("gen_ai.span.type"));
        if (fromDifyKind != null && bothKeysPresent) {
            log.warn("[TraceQuery] Both gen_ai.span.kind and gen_ai.span.type present (kind={}, type={}); "
                            + "preferring gen_ai.span.kind. This combination is unexpected.",
                    attrs.get("gen_ai.span.kind"), attrs.get("gen_ai.span.type"));
        }
        if (fromDifyKind != null) {
            return fromDifyKind;
        }
        if (fromType != null) {
            return fromType;
        }
        String fromOperation = mapGenAiToken(attrs.get("gen_ai.operation.name"));
        if (fromOperation != null) {
            return fromOperation;
        }
        String toolName = attrs.get("gen_ai.tool.name");
        if (toolName != null && !toolName.isBlank()) {
            return "TOOL";
        }
        return null;
    }

    private static boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * Dify {@code gen_ai.span.kind} value domain (74 §B / 73 §1a).
     * Deliberately narrow: anything else returns null so an unrelated framework cannot be
     * coerced into a Dify mapping. {@code RETRIEVER} joins the RAG bucket and {@code TASK}
     * joins the workflow-node bucket, matching the profile's span_kind.map.
     */
    private static String mapDifySpanKindToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "LLM" -> "GEN_AI";
            case "RETRIEVER" -> "RAG";
            case "TOOL" -> "TOOL";
            case "TASK" -> "GRAPH_NODE";
            default -> null;
        };
    }

    private static String mapGenAiToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "model", "llm", "chat", "generate_content", "text_completion" -> "GEN_AI";
            case "tool", "execute_tool" -> "TOOL";
            case "agent", "invoke_agent", "chain" -> "AGENT";
            // semconv-wide tokens shared by any exporter that writes gen_ai.span.type.
            // Kept deliberately minimal: only tokens that map onto an existing v1.2 enum value.
            case "retriever", "retrieve" -> "RAG";
            case "task" -> "GRAPH_NODE";
            default -> null;
        };
    }

    /**
     * 旧版 span_kind 枚举 → v1.2 语义枚举（11 值）映射。
     *
     * 历史/演示数据通过 ai.span.kind 显式声明了旧枚举（BUSINESS_NODE、SPRING_AI_CALL 等），
     * 显式声明优先路径原样返回旧值，会导致：Span 树徽章缺失、瀑布图语义过滤漏行。
     * 统一在出口处把旧枚举折算到 v1.2 契约值，保证 11 值口径闭合。
     */
    private static String normalizeLegacySpanKind(String kind) {
        switch (kind) {
            case "BUSINESS_NODE": return "GRAPH_NODE";
            case "SPRING_AI_CALL":
            case "LLM":
            case "LLM_CALL": return "GEN_AI";
            case "BUSINESS_RUN": return "GRAPH_RUN";
            default: return kind;
        }
    }

    /**
     * 根据层级返回对应的颜色
     */
    private String getLayerColor(String layer) {
        switch (layer) {
            case "L0": return "#1677ff";  // blue
            case "L1-LLM1": return "#722ed1";  // purple
            case "L1-LLM2": return "#722ed1";  // purple
            case "L1": return "#722ed1";  // purple
            case "L2": return "#52c41a";  // green
            case "HTTP": return "#8c8c8c";  // gray
            default:   return "#1677ff";
        }
    }

}
