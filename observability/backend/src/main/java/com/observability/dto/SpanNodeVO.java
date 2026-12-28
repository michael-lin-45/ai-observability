package com.observability.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Span 节点视图对象 — 递归 Span 树节点
 */
public class SpanNodeVO {
    private String spanId;
    private String parentSpanId;
    private String orphanReason;
    private String operationName;
    private String kind;
    private long durationMs;
    // Raw start for every recorded kind. Absent timestamps must not imply offset zero.
    private Long startEpochMs;
    public Long getStartEpochMs() { return startEpochMs; }
    public void setStartEpochMs(Long value) { startEpochMs = value; }
    private String clockSkewReason;
    private String statusCode;
    private Map<String, String> attributes;
    private List<SpanNodeVO> children = new ArrayList<>();
    private String ioPrompt;
    private String ioResponse;
    private TokenBreakdownVO tokenBreakdown;
    /** 产品语义粒度：GRAPH_RUN / GRAPH_NODE / GEN_AI / TOOL / HTTP / ... */
    private String spanKind;
    private String graphId;
    private String graphRunId;
    private String nodeId;
    private String outcome;

    // ── SpanTree 组件扩展字段 ──
    /** Agent 显示名称（取 operationName） */
    private String agentName;
    /** Agent 简要描述 */
    private String agentDesc;

    /** 归一化原始错误摘要（仅 statusCode=ERROR 的 span 可能携带；可为 null）。 */
    private ErrorSummaryVO errorSummary;
    /** Agent 层级：L0 / L1 / L2 */
    private String agentType;
    /** LLM 调用列表（占位，后续从真实数据填充） */
    private List<Object> llmCalls;

    public SpanNodeVO() {}

    public String getSpanId() { return spanId; }
    public ErrorSummaryVO getErrorSummary() { return errorSummary; }
    public void setErrorSummary(ErrorSummaryVO errorSummary) { this.errorSummary = errorSummary; }
    public void setSpanId(String spanId) { this.spanId = spanId; }
    public String getParentSpanId() { return parentSpanId; }
    public String getOrphanReason() { return orphanReason; }
    public void setOrphanReason(String orphanReason) { this.orphanReason = orphanReason; }
    public void setParentSpanId(String parentSpanId) { this.parentSpanId = parentSpanId; }
    public String getOperationName() { return operationName; }
    public void setOperationName(String operationName) { this.operationName = operationName; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public long getDurationMs() { return durationMs; }
    public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
    public String getClockSkewReason() { return clockSkewReason; }
    public void setClockSkewReason(String clockSkewReason) { this.clockSkewReason = clockSkewReason; }
    public String getStatusCode() { return statusCode; }
    public void setStatusCode(String statusCode) { this.statusCode = statusCode; }
    public Map<String, String> getAttributes() { return attributes; }
    public void setAttributes(Map<String, String> attributes) { this.attributes = attributes; }
    public List<SpanNodeVO> getChildren() { return children; }
    public void setChildren(List<SpanNodeVO> children) { this.children = children; }
    public String getIoPrompt() { return ioPrompt; }
    public void setIoPrompt(String ioPrompt) { this.ioPrompt = ioPrompt; }
    public String getIoResponse() { return ioResponse; }
    public void setIoResponse(String ioResponse) { this.ioResponse = ioResponse; }
    public TokenBreakdownVO getTokenBreakdown() { return tokenBreakdown; }
    public void setTokenBreakdown(TokenBreakdownVO tokenBreakdown) { this.tokenBreakdown = tokenBreakdown; }
    public String getSpanKind() { return spanKind; }
    public void setSpanKind(String spanKind) { this.spanKind = spanKind; }
    public String getGraphId() { return graphId; }
    public void setGraphId(String graphId) { this.graphId = graphId; }
    public String getGraphRunId() { return graphRunId; }
    public void setGraphRunId(String graphRunId) { this.graphRunId = graphRunId; }
    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }
    public String getOutcome() { return outcome; }
    public void setOutcome(String outcome) { this.outcome = outcome; }

    // ── SpanTree 扩展 Getters/Setters ──

    public String getAgentName() { return agentName; }
    public void setAgentName(String agentName) { this.agentName = agentName; }
    public String getAgentDesc() { return agentDesc; }
    public void setAgentDesc(String agentDesc) { this.agentDesc = agentDesc; }
    public String getAgentType() { return agentType; }
    public void setAgentType(String agentType) { this.agentType = agentType; }
    public List<Object> getLlmCalls() { return llmCalls; }
    public void setLlmCalls(List<Object> llmCalls) { this.llmCalls = llmCalls; }
}
