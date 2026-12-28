package com.observability.repository;

import com.observability.ingest.BankInputExecutionIdentity;
import com.observability.model.SpanEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * Span Repository - Trace 查询核心
 *
 * <p><strong>系统可见范围（R-41 / I-14）</strong>：凡是被人的列表/详情读路径消费的查询，
 * 都必须带 {@code :systemKeys} 谓词（{@code system_key IN (:systemKeys)}），由
 * {@code TraceQueryService} 用服务端解析出的授权集合收窄，请求参数只能进一步收窄、不能放宽。
 * 调用方保证集合非空（空授权在服务层短路返回空页，不下发到 SQL），因此不存在 {@code IN ()} 语法风险。
 *
 * <p>刻意<strong>不带</strong>该谓词的查询，逐条说明理由（不得新增无谓词的用户读路径）：
 * <ul>
 *   <li>{@link #findDistinctSystemKeysByTraceId}、{@link #existsByTraceIdAndSpanId}：摄入侧对账
 *       （{@code OtlpParserService} 的 CROSS_SYSTEM_TRACE 判定与幂等去重），不是用户查询；
 *       按调用者授权收窄会让跨系统串链这一被检测对象本身看不见。</li>
 *   <li>{@link #findRootSpansByTimeRange}、{@link #findDistinctOperationNames}：只服务
 *       {@code /api/v1/traces/debug/span-stats}（{@code OBS_ADMIN_DIAGNOSTICS}）的存储形状探针，
 *       输出的是计数与操作名分布，不回显任何系统的数据行。</li>
 *   <li>{@link #findBusinessRootSpansByTimeRange}、{@link #countDistinctTracesByOpNameLike}、
 *       {@link #findOperationNameDistribution}、{@link #countByOperationNamePrefixSince}：当前无调用方
 *       （旧列表口径遗留，仅在注释中被提及）。</li>
 *   <li>{@link #findAnySpanSince}：健康角标探针，{@code SELECT 1}，不返回业务数据。</li>
 *   <li>{@link #deleteByStartTimeBefore}：保留期清理，跨系统全量删除本就是管理动作。</li>
 *   <li>{@link #findDistinctTraceIdsSince}、{@link #findRootSpanStartTimesSince}、
 *       {@link #countByTimeRange}、{@link #countErrorsByTimeRange}、
 *       {@link #countDistinctTraceByOpNamePrefixSince}、{@link #findLlmCallSamplesBetween}：
 *       指标纵切面（{@code MetricsQueryService}）的读数来源，属于另一条线（L-1 指标部分），
 *       在本切面改动它们会与并行的指标施工冲突。</li>
 * </ul>
 */
@Repository
public interface SpanRepository extends JpaRepository<SpanEntity, Long> {
    // Ingest-only check for immutable Dify replay. Scope crossing is evaluated by the caller.
    List<SpanEntity> findTop2ByTraceIdAndSpanId(String traceId, String spanId);

    // Keep semantic keys case-sensitive and match their values case-insensitively, as InsightActivity does.
    @Query("""
            select new com.observability.model.SpanEntity(s.id, s.traceId, s.spanId, s.parentSpanId,
                s.serviceName, s.systemKey, s.operationName, s.kind, s.startTime, s.endTime,
                s.durationMs, s.clockSkewReason, s.statusCode, s.attributes)
            FROM SpanEntity s
            WHERE s.systemKey IN :systems AND s.startTime >= :from AND s.startTime < :to
              AND (lower(s.operationName) like 'rag:%' or lower(s.operationName) like 'tool.%'
                or lower(s.operationName) like 'tool:%' or lower(s.operationName) like 'skill:%'
                or lower(s.operationName) like 'mcp:%' or s.kind in ('RAG', 'TOOL', 'SKILL', 'MCP')
                or s.attributes like '%"rag.retriever"%' or s.attributes like '%"rag.doc.count"%'
                or s.attributes like '%"mcp.tool.name"%' or s.attributes like '%"tool.name"%'
                or s.attributes like '%"skill.name"%'
                or ((s.attributes like '%"ai.span.kind"%' or s.attributes like '%"gen_ai.span.kind"%'
                    or s.attributes like '%"gen_ai.span.type"%' or s.attributes like '%"gen_ai.operation.name"%')
                    and function('regexp_like' as Boolean, s.attributes,
                    '[{,]\\s*("ai[.]span[.]kind"\\s*:\\s*"(?i:rag|tool|skill|mcp)"|"gen_ai[.](span[.](kind|type)|operation[.]name)"\\s*:\\s*"(?i:tool|execute_tool|retriever)")') = true))
            ORDER BY s.startTime DESC
            """)
    List<SpanEntity> insightInvocationCandidates(@Param("systems") List<String> systems,
            @Param("from") Instant from, @Param("to") Instant to, org.springframework.data.domain.Pageable limit);

    List<SpanEntity> findByTraceIdAndSystemKeyOrderByStartTimeAsc(String traceId,String systemKey);

    @Query("""
            SELECT s.systemKey, s.traceId, s.attributes FROM SpanEntity s
            WHERE s.systemKey IN :systems AND s.traceId IN :traces
              AND s.attributes LIKE '%"agent.layer"%' AND s.attributes LIKE '%"agent.name"%'
            """)
    List<Object[]> insightRouteAgentSpans(@Param("systems") List<String> systems,
            @Param("traces") List<String> traces, org.springframework.data.domain.Pageable limit);
    @Query("""
            select new com.observability.model.SpanEntity(s.id, s.traceId, s.spanId, s.parentSpanId,
                s.serviceName, s.systemKey, s.operationName, s.kind, s.startTime, s.endTime,
                s.durationMs, s.clockSkewReason, s.statusCode, s.attributes)
            from SpanEntity s where s.systemKey in :systems and s.startTime between :from and :to
            order by s.startTime desc
            """)
    List<SpanEntity> findModelAnalyticsSpans(@Param("systems") Collection<String> systems,
            @Param("from") Instant from, @Param("to") Instant to);

    List<SpanEntity> findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(Collection<String> systems,Instant from,Instant to);

    @Query(value="SELECT start_time, operation_name, status_code, attributes, system_key FROM spans "
            + "WHERE system_key IN (:systems) AND start_time >= :from AND start_time <= :to "
            + "AND (operation_name LIKE '%-LLM:%' OR operation_name LIKE 'llm:%') ORDER BY start_time ASC", nativeQuery=true)
    List<Object[]> findLlmCallSamplesBetweenScoped(@Param("from") Instant from,@Param("to") Instant to,
            @Param("systems") Collection<String> systems);

    /**
     * Candidate spans using the same shared semantic vocabulary as TraceQueryService.
     * Attributes are serialized as compact JSON by the OTLP parser. Every supported
     * key contains literal "ai."; CASE excludes transport noise before H2 recompiles
     * the regex per row. Noise reads the CLOB once, not 33 times. The exact matcher
     * pattern preserves the previous LIKE vocabulary, case sensitivity and '_' single
     * UTF-16 unit wildcard in H2 (not regex '.', which also consumes surrogate pairs).
     * Literal key dots use [.] instead. Tool's trailing '_%' only requires nonempty
     * content, so that final wildcard may accept a complete supplementary code point.
     * This is a read-only optimization, not a new JSON classifier or data migration.
     */
    String LIKE_ONE_UTF16_UNIT = SpanBusinessCandidate.ONE;
    String BUSINESS_SEMANTIC_CANDIDATE_CLAUSE = SpanBusinessCandidate.SEMANTIC_SQL;

    /**
     * 按 traceId 查询所有 span
     */
    List<SpanEntity> findByTraceIdOrderByStartTimeAsc(String traceId);

    boolean existsByTraceIdAndSpanId(String traceId, String spanId);

    @Query("select distinct s.systemKey from SpanEntity s where s.traceId = :traceId")
    List<String> findDistinctSystemKeysByTraceId(@Param("traceId") String traceId);

    /**
     * 按时间范围查询根 span（parentSpanId IS NULL 或空字符串），分页
     *
     * 使用原生 SQL 绕开 Hibernate 6 JPQL 空字符串字面量解析问题。
     */
    @Query(value = "SELECT * FROM spans WHERE (parent_span_id IS NULL OR parent_span_id = '') AND start_time >= :from ORDER BY start_time DESC",
           countQuery = "SELECT COUNT(*) FROM spans WHERE (parent_span_id IS NULL OR parent_span_id = '') AND start_time >= :from",
           nativeQuery = true)
    Page<SpanEntity> findRootSpansByTimeRange(@Param("from") Instant from, Pageable pageable);

    /**
     * Find business root spans (SERVER kind with HTTP-like operation name).
     * Used as fallback when no true root spans (parentSpanId IS NULL) exist,
     * because OTel auto-instrumentation sometimes assigns parentSpanId to the
     * HTTP SERVER span that should be the trace root.
     */
    @Query(value = "SELECT * FROM spans WHERE kind = 'SERVER' " +
           "AND (operation_name LIKE 'GET %' OR operation_name LIKE 'POST %' OR operation_name LIKE 'PUT %' OR operation_name LIKE 'DELETE %') " +
           "AND start_time >= :from ORDER BY start_time DESC",
           countQuery = "SELECT COUNT(*) FROM spans WHERE kind = 'SERVER' " +
           "AND (operation_name LIKE 'GET %' OR operation_name LIKE 'POST %' OR operation_name LIKE 'PUT %' OR operation_name LIKE 'DELETE %') " +
           "AND start_time >= :from",
           nativeQuery = true)
    Page<SpanEntity> findBusinessRootSpansByTimeRange(@Param("from") Instant from, Pageable pageable);

    /**
     * 获取时间范围内所有 span
     */
    List<SpanEntity> findByStartTimeBetweenOrderByStartTimeDesc(Instant from, Instant to);

    /**
     * 按 traceId 列表批量查询（用于组装 TraceListVO）
     */
    List<SpanEntity> findByTraceIdIn(List<String> traceIds);

    /**
     * B1-R03：范围内按 traceId 列表批量查询 —— 人类根因分析（独占时间计算）只读
     * 授权系统内的 span；他域 trace 与「不存在」同形（空结果）。
     */
    List<SpanEntity> findByTraceIdInAndSystemKeyIn(List<String> traceIds,
                                                   java.util.Collection<String> systemKeys);

    /**
     * 按 traceId 前缀查找（列表精确查询：UI 可能只贴了截断后的 hex）。
     *
     * <p>列表读路径 ⇒ 必须落在授权集合内，否则前缀命中会把越权系统的 traceId 枚举出来。
     */
    @Query(value = "SELECT s.trace_id FROM spans s WHERE s.trace_id LIKE CONCAT(:prefix, '%') "
            + "AND s.system_key IN (:systemKeys) "
            + "AND NOT EXISTS (SELECT 1 FROM spans foreign_s WHERE foreign_s.trace_id = s.trace_id "
            + "AND (foreign_s.system_key IS NULL OR foreign_s.system_key NOT IN (:systemKeys))) "
            + "GROUP BY s.trace_id ORDER BY MAX(s.start_time) DESC, s.trace_id ASC LIMIT :cap",
            nativeQuery = true)
    List<String> findTraceIdsByPrefix(@Param("prefix") String prefix, @Param("cap") int cap,
                                      @Param("systemKeys") Collection<String> systemKeys);

    /**
     * 获取时间范围内所有不重复的 traceId
     */
    @Query("SELECT DISTINCT s.traceId FROM SpanEntity s WHERE s.startTime >= :from")
    List<String> findDistinctTraceIdsSince(@Param("from") Instant from);

    /**
     * 获取时间范围内含业务 span 的去重 traceId，按最近开始时间倒序，最多 cap 条。
     *
     * 必须与 {@code TraceQueryService#isListBusinessSpan} 同口径：现名是
     * {@code L0-DomainRouter} / {@code *-LLM:} / {@code agent.graph.*}，不再只有旧前缀
     * {@code L0:} / {@code llm:}。编排 trace 通常没有 L1，旧 SQL 会把它们整条挤出列表。
     *
     * 背景：OTel Java Agent 会为 @Scheduled 方法（如 SessionOutboxDispatcher.dispatchOnce 每 2s 一次）
     * 以及 OTLP 导出自身创建大量无业务语义的噪声 trace。旧逻辑 findDistinctTraceIdsSince
     * 无序枚举后才在内存过滤，噪声超过 cap 时业务 trace 被挤出 → 列表为空。
     *
     * <p>列表读路径 ⇒ 追加 {@code system_key IN (:systemKeys)}，只枚举授权系统内的业务 trace。
     */
    @Query(value = "SELECT trace_id FROM (" + SpanBusinessCandidate.PROJECTED_ROWS + ") candidates "
            + "WHERE NOT EXISTS (SELECT 1 FROM spans foreign_s WHERE foreign_s.trace_id = candidates.trace_id "
            + "AND (foreign_s.system_key IS NULL OR foreign_s.system_key NOT IN (:systemKeys))) "
            + "GROUP BY trace_id ORDER BY MAX(start_time) DESC, trace_id ASC LIMIT :cap",
            nativeQuery = true)
    List<String> findBusinessTraceIdsSince(@Param("from") Instant from, @Param("cap") int cap,
                                           @Param("systemKeys") Collection<String> systemKeys);

    /**
     * 无筛选列表快路径：一条查询同时取「一页业务 traceId + 总数」（COUNT(*) OVER() 在
     * GROUP BY 结果上计算总组数），避免 COUNT 与取页各扫一遍。
     * 排序用 MIN(start_time) 倒序，与列表 VO 按 trace 首个 span 开始时间倒序的展示口径一致
     * （findBusinessTraceIdsSince 的 MAX 口径只作枚举预排序，最终仍会在内存按 VO 时间戳重排）。
     *
     * <p>0910 性能整改：WHERE 口径与 {@link #findBusinessTraceIdsSince} 相同，但此前该形状的
     * 查询走 idx_spans_time 范围扫全行（含大 attributes TEXT 列），实测 COUNT 3.4s；新增覆盖索引
     * {@code idx_spans_time_trace_op(start_time, trace_id, operation_name)} 后只扫紧凑索引项，
     * 单次扫描（含页切片与总数）降到 ~0.8s。索引在 schema.sql 维护。</p>
     *
     * <p>★ 无筛选快路径同样是列表读路径 ⇒ 必须带 {@code system_key IN (:systemKeys)}。
     * 若漏掉，「不带任何筛选条件的默认进页」就会绕过授权交集把全表 trace 端出去（本条判据的来源）。
     * 现有覆盖索引 {@code idx_spans_time_trace_op} 不含 system_key，但
     * {@code idx_spans_system_time(system_key, start_time)} 可承接收窄，实测影响由主会话跑测确认。</p>
     *
     * @return 每行 [trace_id(String), total_cnt(Long)]
     */
    @Query(value = "SELECT trace_id, COUNT(*) OVER() AS total_cnt FROM (" + SpanBusinessCandidate.PROJECTED_ROWS + ") candidates "
            + "WHERE NOT EXISTS (SELECT 1 FROM spans foreign_s WHERE foreign_s.trace_id = candidates.trace_id "
            + "AND (foreign_s.system_key IS NULL OR foreign_s.system_key NOT IN (:systemKeys))) "
            + "GROUP BY trace_id ORDER BY MIN(start_time) DESC, trace_id ASC LIMIT :limit OFFSET :offset",
            nativeQuery = true)
    List<Object[]> findBusinessTracePageSince(@Param("from") Instant from,
                                              @Param("limit") int limit,
                                              @Param("offset") int offset,
                                              @Param("systemKeys") Collection<String> systemKeys);

    @Query(value = "SELECT DISTINCT trace_id FROM spans WHERE system_key=:system AND dify_native_registration=:registration "
            + "AND start_time >= :from ORDER BY trace_id", nativeQuery = true)
    List<String> findNativeTraceCandidates(@Param("system") String system,
                                            @Param("registration") String registration, @Param("from") Instant from);

    String NATIVE_LIST_ROWS = " UNION ALL SELECT trace_id,start_time FROM spans "
            + "WHERE system_key=:nativeSystem AND dify_native_registration=:registration "
            + "AND trace_id IN (:nativeIds) AND start_time >= :from";
    String LIST_SCOPE = "WHERE NOT EXISTS (SELECT 1 FROM spans foreign_s WHERE foreign_s.trace_id = candidates.trace_id "
            + "AND (foreign_s.system_key IS NULL OR foreign_s.system_key NOT IN (:systemKeys))) ";
    String NATIVE_PAGE_END = " AND candidates.trace_id NOT IN (:excluded) "
            + "GROUP BY trace_id ORDER BY MIN(start_time) DESC, trace_id ASC LIMIT :limit OFFSET :offset";
    String NATIVE_FILTER_END = "GROUP BY trace_id ORDER BY MAX(start_time) DESC, trace_id ASC LIMIT :cap";

    @Query(value = "SELECT trace_id, COUNT(*) OVER() FROM (" + SpanBusinessCandidate.PROJECTED_ROWS + NATIVE_LIST_ROWS
            + ") candidates " + LIST_SCOPE + NATIVE_PAGE_END, nativeQuery = true)
    List<Object[]> findProjectedTracePageWithNative(@Param("from") Instant from, @Param("limit") int limit,
            @Param("offset") int offset, @Param("systemKeys") Collection<String> systemKeys,
            @Param("nativeSystem") String nativeSystem, @Param("registration") String registration,
            @Param("nativeIds") Collection<String> nativeIds, @Param("excluded") Collection<String> excluded);

    @Query(value = "SELECT trace_id, COUNT(*) OVER() FROM (" + SpanBusinessCandidate.SCOPED_LEGACY_ROWS + NATIVE_LIST_ROWS
            + ") candidates " + LIST_SCOPE + NATIVE_PAGE_END, nativeQuery = true)
    List<Object[]> findLegacyTracePageWithNative(@Param("from") Instant from, @Param("limit") int limit,
            @Param("offset") int offset, @Param("systemKeys") Collection<String> systemKeys,
            @Param("nativeSystem") String nativeSystem, @Param("registration") String registration,
            @Param("nativeIds") Collection<String> nativeIds, @Param("excluded") Collection<String> excluded);

    @Query(value = "SELECT trace_id FROM (" + SpanBusinessCandidate.PROJECTED_ROWS + NATIVE_LIST_ROWS
            + ") candidates " + LIST_SCOPE + NATIVE_FILTER_END, nativeQuery = true)
    List<String> findProjectedTraceIdsWithNative(@Param("from") Instant from, @Param("cap") int cap,
            @Param("systemKeys") Collection<String> systemKeys, @Param("nativeSystem") String nativeSystem,
            @Param("registration") String registration, @Param("nativeIds") Collection<String> nativeIds);

    @Query(value = "SELECT trace_id FROM (" + SpanBusinessCandidate.SCOPED_LEGACY_ROWS + NATIVE_LIST_ROWS
            + ") candidates " + LIST_SCOPE + NATIVE_FILTER_END, nativeQuery = true)
    List<String> findLegacyTraceIdsWithNative(@Param("from") Instant from, @Param("cap") int cap,
            @Param("systemKeys") Collection<String> systemKeys, @Param("nativeSystem") String nativeSystem,
            @Param("registration") String registration, @Param("nativeIds") Collection<String> nativeIds);

    /** Explicit rollback ignores the projection, while retaining the same ACL and source facts. */
    @Query(value = "SELECT trace_id FROM (" + SpanBusinessCandidate.SCOPED_LEGACY_ROWS + ") candidates "
            + "WHERE NOT EXISTS (SELECT 1 FROM spans foreign_s WHERE foreign_s.trace_id = candidates.trace_id "
            + "AND (foreign_s.system_key IS NULL OR foreign_s.system_key NOT IN (:systemKeys))) "
            + "GROUP BY trace_id ORDER BY MAX(start_time) DESC, trace_id ASC LIMIT :cap", nativeQuery = true)
    List<String> findBusinessTraceIdsSinceLegacy(@Param("from") Instant from, @Param("cap") int cap,
                                                @Param("systemKeys") Collection<String> systemKeys);

    @Query(value = "SELECT trace_id, COUNT(*) OVER() AS total_cnt FROM (" + SpanBusinessCandidate.SCOPED_LEGACY_ROWS + ") candidates "
            + "WHERE NOT EXISTS (SELECT 1 FROM spans foreign_s WHERE foreign_s.trace_id = candidates.trace_id "
            + "AND (foreign_s.system_key IS NULL OR foreign_s.system_key NOT IN (:systemKeys))) "
            + "GROUP BY trace_id ORDER BY MIN(start_time) DESC, trace_id ASC LIMIT :limit OFFSET :offset", nativeQuery = true)
    List<Object[]> findBusinessTracePageSinceLegacy(@Param("from") Instant from, @Param("limit") int limit,
                                                   @Param("offset") int offset, @Param("systemKeys") Collection<String> systemKeys);

    /**
     * D8 reconciliation candidate lookup: scoped strictly to the registered bank systemKey and
     * workflow.input entry operation; caller only invokes this when {@code systemKeys} already grants
     * {@link BankInputExecutionIdentity#SYSTEM}.
     */
    @Query(value = "SELECT DISTINCT trace_id FROM spans WHERE start_time >= :from "
            + "AND system_key = '" + BankInputExecutionIdentity.SYSTEM + "' "
            + "AND operation_name = '" + SpanBusinessCandidate.TRUSTED_ENTRY_OPERATION + "' "
            + "AND (business_candidate_v1 = TRUE OR business_candidate_v1 IS NULL)",
            nativeQuery = true)
    List<String> findProjectedTrustedEntryCandidateTraceIdsSince(@Param("from") Instant from);

    @Query(value = "SELECT DISTINCT trace_id FROM spans WHERE start_time >= :from "
            + "AND " + SpanBusinessCandidate.TRUSTED_ENTRY_ROOT_SQL,
            nativeQuery = true)
    List<String> findLegacyTrustedEntryCandidateTraceIdsSince(@Param("from") Instant from);

    @Query(value = "SELECT trace_id, COUNT(*) OVER() AS total_cnt FROM (" + SpanBusinessCandidate.PROJECTED_ROWS + ") candidates "
            + "WHERE candidates.trace_id NOT IN (:excludedTraceIds) "
            + "AND NOT EXISTS (SELECT 1 FROM spans foreign_s WHERE foreign_s.trace_id = candidates.trace_id "
            + "AND (foreign_s.system_key IS NULL OR foreign_s.system_key NOT IN (:systemKeys))) "
            + "GROUP BY trace_id ORDER BY MIN(start_time) DESC, trace_id ASC LIMIT :limit OFFSET :offset",
            nativeQuery = true)
    List<Object[]> findBusinessTracePageSinceExcluding(@Param("from") Instant from,
                                                       @Param("limit") int limit,
                                                       @Param("offset") int offset,
                                                       @Param("systemKeys") Collection<String> systemKeys,
                                                       @Param("excludedTraceIds") Collection<String> excludedTraceIds);

    @Query(value = "SELECT trace_id, COUNT(*) OVER() AS total_cnt FROM (" + SpanBusinessCandidate.SCOPED_LEGACY_ROWS + ") candidates "
            + "WHERE candidates.trace_id NOT IN (:excludedTraceIds) "
            + "AND NOT EXISTS (SELECT 1 FROM spans foreign_s WHERE foreign_s.trace_id = candidates.trace_id "
            + "AND (foreign_s.system_key IS NULL OR foreign_s.system_key NOT IN (:systemKeys))) "
            + "GROUP BY trace_id ORDER BY MIN(start_time) DESC, trace_id ASC LIMIT :limit OFFSET :offset",
            nativeQuery = true)
    List<Object[]> findBusinessTracePageSinceLegacyExcluding(@Param("from") Instant from,
                                                             @Param("limit") int limit,
                                                             @Param("offset") int offset,
                                                             @Param("systemKeys") Collection<String> systemKeys,
                                                             @Param("excludedTraceIds") Collection<String> excludedTraceIds);

    /**
     * 轻量链路探针：只读取索引列并在命中第一条 span 后立即返回，供健康角标使用。
     * 不复用分页列表查询，避免 COUNT(*) OVER、GROUP BY 和 attributes 大字段组装与
     * Trace 列表首屏争用数据库连接。
     */
    @Query(value = "SELECT 1 FROM spans WHERE start_time >= :from LIMIT 1", nativeQuery = true)
    List<Integer> findAnySpanSince(@Param("from") Instant from);

    /**
     * 统计 trace 下的 span 数量
     */
    long countByTraceId(String traceId);

    /**
     * 删除过期 span（超过保留天数）。
     * 使用 @Modifying 批量 DELETE：避免 Spring Data JPA 派生删除先 SELECT 全表加载实体再逐条删除，
     * 在 2.2GB 大表上会 OOM 导致 HTTP 500。
     */
    @Transactional
    @Modifying
    @Query("DELETE FROM SpanEntity s WHERE s.startTime < :before")
    int deleteByStartTimeBefore(@Param("before") Instant before);

    /**
     * 按 operationName 模糊匹配统计去重 traceId 数量（用于 Agent 分层调用数回退）
     * 匹配任意一个 pattern 即计入，同一 trace 只计一次。
     */
    @Query("SELECT COUNT(DISTINCT s.traceId) FROM SpanEntity s WHERE s.startTime >= :from "
            + "AND (s.operationName LIKE %:pattern1% OR s.operationName LIKE %:pattern2% OR s.operationName LIKE %:pattern3%)")
    long countDistinctTracesByOpNameLike(@Param("from") Instant from,
                                          @Param("pattern1") String pattern1,
                                          @Param("pattern2") String pattern2,
                                          @Param("pattern3") String pattern3);

    /**
     * 获取所有不重复的 operationName（用于 H2 回退时按名称匹配分层）
     */
    @Query("SELECT DISTINCT s.operationName FROM SpanEntity s")
    List<String> findDistinctOperationNames();

    /**
     * DEBUG: operation_name distribution with root/non-root breakdown
     */
    @Query(value = "SELECT operation_name, COUNT(*) as cnt, " +
           "SUM(CASE WHEN parent_span_id IS NULL OR parent_span_id = '' THEN 1 ELSE 0 END) as root_cnt " +
           "FROM spans GROUP BY operation_name ORDER BY cnt DESC", nativeQuery = true)
    List<Object[]> findOperationNameDistribution();

    /**
     * 获取时间范围内所有根 span 的 start_time（仅投影时间列，用于趋势图请求量分桶统计，
     * 避免加载完整 SpanEntity 实体导致 attributes 大字段内存膨胀）
     */
    @Query(value = "SELECT start_time FROM spans WHERE (parent_span_id IS NULL OR parent_span_id = '') AND start_time >= :from", nativeQuery = true)
    List<Instant> findRootSpanStartTimesSince(@Param("from") Instant from);

    /**
     * 统计时间范围内的 span 总数（错误率分母：请求/操作数）。命中 idx_spans_time 索引。
     */
    @Query("SELECT COUNT(*) FROM SpanEntity s WHERE s.startTime BETWEEN :from AND :to")
    long countByTimeRange(@Param("from") Instant from, @Param("to") Instant to);

    /**
     * 统计时间范围内 statusCode = 'ERROR' 的 span 数（错误率分子）。
     */
    @Query("SELECT COUNT(*) FROM SpanEntity s WHERE s.statusCode = 'ERROR' AND s.startTime BETWEEN :from AND :to")
    long countErrorsByTimeRange(@Param("from") Instant from, @Param("to") Instant to);

    /**
     * 统计时间范围内 operation_name 以指定前缀开头的 span 数（Agent 分层调用数，真实计数）。
     * prefix 形如 'L0:%' / 'L1:%' / 'L2:%'（LIKE 前缀匹配，'L1:' 天然排除 L1-LLM1/L1-LLM2 子调用）。
     * 取代旧的「按 OTLP 指标导出次数 +1」Redis 计数器（第十五轮诊断：累积计数器反复导出导致放大失真且 L1 反超 L0）。
     */
    @Query(value = "SELECT COUNT(*) FROM spans WHERE operation_name LIKE :prefix AND start_time >= :from", nativeQuery = true)
    long countByOperationNamePrefixSince(@Param("prefix") String prefix, @Param("from") Instant from);

    /**
     * 统计时间范围内 operation_name 以指定前缀开头的「去重 trace 数」（Agent 分层调用数，按 agent 视角计 1 次/请求）。
     * 关键：用 COUNT(DISTINCT trace_id) 而非 COUNT(*)，使每个请求（每 trace）在 L1/L2 只计 1 次，
     * 即使该层内部展开多个 LLM 子 span（如 L1-LLM1/L1-LLM2、L2 多 step），也只算 1 个 agent。
     * prefix 形如 'L0:%' / 'L1%' / 'L2:%'（'L1%' 覆盖 L1: / L1-LLM1: / L1-LLM2: 全部 L1 变体）。
     * 取代原始 span 条数统计（第十八轮决策：用户确认 agent 统计应为 1，不数子 span）。
     */
    @Query(value = "SELECT COUNT(DISTINCT trace_id) FROM spans WHERE operation_name LIKE :prefix AND start_time >= :from", nativeQuery = true)
    long countDistinctTraceByOpNamePrefixSince(@Param("prefix") String prefix, @Param("from") Instant from);

    /**
     * Lightweight projection of LLM call spans used by the SQL fallback for
     * REL-018.  ObsChatModel names one span per provider call as
     * {@code <agent>-LLM:<model>} and marks provider errors/empty answers with
     * statusCode=ERROR and/or an {@code error.type} attribute.  Selecting only
     * the four required columns avoids loading unrelated trace payloads.
     */
    @Query(value = "SELECT start_time, operation_name, status_code, attributes FROM spans "
            + "WHERE start_time >= :from AND start_time <= :to "
            + "AND (operation_name LIKE '%-LLM:%' OR operation_name LIKE 'llm:%') "
            + "ORDER BY start_time ASC", nativeQuery = true)
    List<Object[]> findLlmCallSamplesBetween(
            @Param("from") Instant from,
            @Param("to") Instant to);

}
