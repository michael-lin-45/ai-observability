package com.observability.dto;

import java.util.List;

/**
 * Trace 详情视图对象 — 包含 Span 树
 * 对应 GET /api/v1/traces/{traceId} 响应
 */
public class TraceDetailVO {
    private java.util.Map<String, Object> fieldEvidence = java.util.Map.of();
    public java.util.Map<String, Object> getFieldEvidence() { return fieldEvidence; }
    public void setFieldEvidence(java.util.Map<String, Object> value) { fieldEvidence = value; }
    // ── 核心字段 ──
    private String traceId;
    /** Stored span attribution; independent of optional Session/producer enrichment. */
    private String systemKey;
    private List<String> systemKeys;
    private List<SpanNodeVO> spanTree;
    /** Flat raw spans for the collected-call canvas. Not a flatten of spanTree. */
    private List<SpanNodeVO> collectedSpans;
    private List<BusinessRunVO> businessRuns;
    private Long totalDurationMs;
    private String durationStatus = "UNAVAILABLE";
    private String durationReason = "WAITING_SOURCE";
    private String rootServiceName;

    // ── 业务属性（跨 Span 提取） ──
    private String userId;
    private String sessionId;
    private String intent;
    private String agentChain;
    private boolean difyWorkflow;
    private String workflowName;
    private String workflowStatus;

    // ── 性能指标 ──
    /** TTFT 首Token时延 (ms) */
    private Long ttft;
    private Long tokenTotal;
    /** 与 ttft 同值，前端兼容 */
    private Long ttftMs;
    /** Actual model dispatch to first effective output; distinct from request-root TTFT. */
    private Long modelFirstOutputMs;
    private java.util.Map<String,Object> firstOutputTiming;
    public Long getModelFirstOutputMs() { return modelFirstOutputMs; }
    public void setModelFirstOutputMs(Long value) { modelFirstOutputMs = value; }
    public java.util.Map<String,Object> getFirstOutputTiming() { return firstOutputTiming; }
    public void setFirstOutputTiming(java.util.Map<String,Object> value) { firstOutputTiming = value; }

    // ── 状态 ──
    /** 状态展示字符串："🟢正常" / "🔴异常" */
    private String status;
    /** 状态码："OK" / "ERROR" */
    private String statusCode;
    /** Separate business projection, never inferred from a successful transport span. */
    private String businessStatus = "UNKNOWN";
    private String businessStatusSource = "WAITING_SOURCE";
    private String telemetryCompleteness = "NOT_PROVEN";
    private int missingParentCount;

    // ── 时长别名 ──
    /** 与 totalDurationMs 同值 */
    private Long durationMs;

    // ── IO 卡片数据 ──
    /** 输入卡片对象 {type, content} */
    private Object ioInput;
    /** 输出卡片对象 {type, content} */
    private Object ioOutput;
    /** 输入文本（纯文本） */
    private String inputText;
    /** 输出文本（纯文本） */
    private String outputText;

    // ── 瀑布图 Span ──
    /** 展平后的瀑布图 Span 列表 */
    private List<Object> waterfallSpans;

    // ── 首响口径（RUN-003 对齐，0905 Trace 详情 UI 升级） ──
    /** 整条 trace 最早开始时间（HTTP 根 span 收到外部请求）epoch ms；前端据此换算 span 级相对时延 */
    private Long traceStartEpochMs;
    /** E2E 首响（RUN-003）：JSON=L0 整轮；SSE=首个用户可见 chunk。取 L0 `e2e.first_visible_time` 相对 trace 起点；无属性则为 null */
    private Long e2eFirstMs;
    /** 图定义快照（0906 P1：Agent 随 GRAPH_RUN span 上报的 graph.definition JSON），无则前端降级执行链 */
    private String graphDefinition;
    /** 图定义不可用的固定原因码；不含原始图身份。 */
    private String graphDefinitionUnavailableReason;

    /** A 轨推理过程 typed 结果；仅在 includeProcess=true 且授权/审计/期限均通过时存在。 */
    private ProcessEvidenceVO processEvidence;

    public ProcessEvidenceVO getProcessEvidence() { return processEvidence; }
    public void setProcessEvidence(ProcessEvidenceVO value) { this.processEvidence = value; }

    // ── 重路由 (reRoute) ──
    /** 是否发生重路由：一条 trace 内出现 >1 个 L0（领域路由）span */
    private boolean reRouted;
    /** 重路由分层路径，如 "L0 → L1 → L2 ↻ L0 → L1 → L2" */
    private String reRoutePath;

    // ── 辅助模型观测（独立于正文 GEN_AI，零污染） ──
    /** Deduplicated logical auxiliary model calls (EMBEDDING / RERANK / RECOMMENDATION). */
    private List<AuxModelCallVO> auxModelCalls = List.of();
    /** Optional separated summary across model kinds (null when trace has zero aux calls). */
    private java.util.Map<String, Long> modelTokenSplit;
    public java.util.Map<String, Long> getModelTokenSplit() { return modelTokenSplit; }
    public void setModelTokenSplit(java.util.Map<String, Long> value) { modelTokenSplit = value; }
    private AuxModelSummaryVO auxModelSummary;

    public TraceDetailVO() {}

    public TraceDetailVO(String traceId, List<SpanNodeVO> spanTree,
                         Long totalDurationMs, String rootServiceName) {
        this.traceId = traceId;
        this.spanTree = spanTree;
        this.totalDurationMs = totalDurationMs;
        this.rootServiceName = rootServiceName;
    }

    // ── 核心 Getters/Setters ──

    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public List<String> getSystemKeys() { return systemKeys; }
    public void setSystemKeys(List<String> systemKeys) { this.systemKeys = systemKeys; }
    public List<SpanNodeVO> getSpanTree() { return spanTree; }
    public void setSpanTree(List<SpanNodeVO> spanTree) { this.spanTree = spanTree; }
    public Long getTotalDurationMs() { return totalDurationMs; }
    public void setTotalDurationMs(Long totalDurationMs) { this.totalDurationMs = totalDurationMs; }
    public String getDurationStatus() { return durationStatus; }
    public void setDurationStatus(String value) { this.durationStatus = value; }
    public String getDurationReason() { return durationReason; }
    public void setDurationReason(String value) { this.durationReason = value; }
    public String getRootServiceName() { return rootServiceName; }
    public void setRootServiceName(String rootServiceName) { this.rootServiceName = rootServiceName; }

    // ── 业务属性 Getters/Setters ──

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }
    public boolean isDifyWorkflow() { return difyWorkflow; }
    public void setDifyWorkflow(boolean difyWorkflow) { this.difyWorkflow = difyWorkflow; }
    public String getWorkflowName() { return workflowName; }
    public void setWorkflowName(String workflowName) { this.workflowName = workflowName; }
    public String getWorkflowStatus() { return workflowStatus; }
    public void setWorkflowStatus(String workflowStatus) { this.workflowStatus = workflowStatus; }
    public String getAgentChain() { return agentChain; }
    public void setAgentChain(String agentChain) { this.agentChain = agentChain; }

    // ── 性能指标 Getters/Setters ──

    public Long getTokenTotal() { return tokenTotal; }
    public void setTokenTotal(Long tokenTotal) { this.tokenTotal = tokenTotal; }
    public Long getTtft() { return ttft; }
    public void setTtft(Long ttft) { this.ttft = ttft; }
    public Long getTtftMs() { return ttftMs; }
    public void setTtftMs(Long ttftMs) { this.ttftMs = ttftMs; }

    // ── 状态 Getters/Setters ──

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getStatusCode() { return statusCode; }
    public void setStatusCode(String statusCode) { this.statusCode = statusCode; }
    public String getBusinessStatus() { return businessStatus; }
    public void setBusinessStatus(String businessStatus) { this.businessStatus = businessStatus; }
    public String getBusinessStatusSource() { return businessStatusSource; }
    public void setBusinessStatusSource(String businessStatusSource) { this.businessStatusSource = businessStatusSource; }
    public String getTelemetryCompleteness() { return telemetryCompleteness; }
    public void setTelemetryCompleteness(String telemetryCompleteness) { this.telemetryCompleteness = telemetryCompleteness; }
    public int getMissingParentCount() { return missingParentCount; }
    public void setMissingParentCount(int missingParentCount) { this.missingParentCount = missingParentCount; }

    // ── 时长别名 ──

    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }

    // ── IO 卡片 Getters/Setters ──

    public Object getIoInput() { return ioInput; }
    public void setIoInput(Object ioInput) { this.ioInput = ioInput; }
    public Object getIoOutput() { return ioOutput; }
    public void setIoOutput(Object ioOutput) { this.ioOutput = ioOutput; }
    public String getInputText() { return inputText; }
    public void setInputText(String inputText) { this.inputText = inputText; }
    public String getOutputText() { return outputText; }
    public void setOutputText(String outputText) { this.outputText = outputText; }

    // ── 瀑布图 Getters/Setters ──

    public List<Object> getWaterfallSpans() { return waterfallSpans; }
    public void setWaterfallSpans(List<Object> waterfallSpans) { this.waterfallSpans = waterfallSpans; }

    // ── 首响口径 Getters/Setters ──

    public Long getTraceStartEpochMs() { return traceStartEpochMs; }
    public void setTraceStartEpochMs(Long traceStartEpochMs) { this.traceStartEpochMs = traceStartEpochMs; }
    public Long getE2eFirstMs() { return e2eFirstMs; }
    public void setE2eFirstMs(Long e2eFirstMs) { this.e2eFirstMs = e2eFirstMs; }
    public List<SpanNodeVO> getCollectedSpans() { return collectedSpans; }
    public void setCollectedSpans(List<SpanNodeVO> collectedSpans) { this.collectedSpans = collectedSpans; }
    public List<BusinessRunVO> getBusinessRuns() { return businessRuns; }
    public void setBusinessRuns(List<BusinessRunVO> businessRuns) { this.businessRuns = businessRuns; }
    public String getGraphDefinition() { return graphDefinition; }
    public void setGraphDefinition(String graphDefinition) { this.graphDefinition = graphDefinition; }
    public String getGraphDefinitionUnavailableReason() { return graphDefinitionUnavailableReason; }
    public void setGraphDefinitionUnavailableReason(String value) { this.graphDefinitionUnavailableReason = value; }

    // ── 重路由 Getters/Setters ──

    public boolean isRerouted() { return reRouted; }
    public void setRerouted(boolean reRouted) { this.reRouted = reRouted; }
    public String getReRoutePath() { return reRoutePath; }
    public void setReRoutePath(String reRoutePath) { this.reRoutePath = reRoutePath; }

    public List<AuxModelCallVO> getAuxModelCalls() { return auxModelCalls; }
    public void setAuxModelCalls(List<AuxModelCallVO> auxModelCalls) {
        this.auxModelCalls = auxModelCalls == null ? List.of() : auxModelCalls;
    }
    public AuxModelSummaryVO getAuxModelSummary() { return auxModelSummary; }
    public void setAuxModelSummary(AuxModelSummaryVO auxModelSummary) { this.auxModelSummary = auxModelSummary; }
}
