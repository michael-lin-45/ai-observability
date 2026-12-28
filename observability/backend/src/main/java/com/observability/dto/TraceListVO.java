package com.observability.dto;

import java.time.Instant;

/**
 * Trace 列表视图对象 — 对应 GET /api/v1/traces 响应
 */
public class TraceListVO {
    private String traceId;
    private String userId;
    private String sessionId;
    private String intent;
    private String intentSequence;
    private String finalIntent;
    public String getFinalIntent() { return finalIntent; }
    public void setFinalIntent(String finalIntent) { this.finalIntent = finalIntent; }
    private String agentChain;
    private boolean difyWorkflow;
    private String workflowName;
    private String workflowStatus;
    private int llmCalls;
    private Long durationMs;
    private String durationStatus;
    private String durationReason;
    private String statusCode;
    private Instant timestamp;

    /** 合并多系统列表时，每一行必须说清自己属于哪个系统（不变式 I-14）。 */
    private String systemKey;

    /** TTFT 首Token时延 (ms) */
    private Long ttftMs;

    /** 总Token消耗 */
    private Long tokenTotal;

    /** 状态圆点: 🟢正常 / 🔴异常 */
    private String statusDot;

    /** 子调用曾失败但后续重试成功；不改变最终 Trace 状态。 */
    private boolean retryRecovered;

    public TraceListVO() {}

    public TraceListVO(String traceId, String userId, String sessionId, String intent,
                       String agentChain, int llmCalls, long durationMs,
                       String statusCode, Instant timestamp) {
        this.traceId = traceId;
        this.userId = userId;
        this.sessionId = sessionId;
        this.intent = intent;
        this.agentChain = agentChain;
        this.llmCalls = llmCalls;
        this.durationMs = durationMs;
        this.statusCode = statusCode;
        this.timestamp = timestamp;
    }

    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getSystemKey() { return systemKey; }
    /** Same authorized identity, additive wire alias only. */
    @com.fasterxml.jackson.annotation.JsonProperty(value = "system_key", access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public String getSystemKeyWire() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }
    public String getIntentSequence() { return intentSequence; }
    public void setIntentSequence(String intentSequence) { this.intentSequence = intentSequence; }
    public boolean isDifyWorkflow() { return difyWorkflow; }
    public void setDifyWorkflow(boolean difyWorkflow) { this.difyWorkflow = difyWorkflow; }
    public String getWorkflowName() { return workflowName; }
    public void setWorkflowName(String workflowName) { this.workflowName = workflowName; }
    public String getWorkflowStatus() { return workflowStatus; }
    public void setWorkflowStatus(String workflowStatus) { this.workflowStatus = workflowStatus; }
    public String getAgentChain() { return agentChain; }
    public void setAgentChain(String agentChain) { this.agentChain = agentChain; }
    public int getLlmCalls() { return llmCalls; }
    public void setLlmCalls(int llmCalls) { this.llmCalls = llmCalls; }
    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }
    public String getDurationStatus() { return durationStatus; }
    public void setDurationStatus(String durationStatus) { this.durationStatus = durationStatus; }
    public String getDurationReason() { return durationReason; }
    public void setDurationReason(String durationReason) { this.durationReason = durationReason; }
    public String getStatusCode() { return statusCode; }
    public void setStatusCode(String statusCode) { this.statusCode = statusCode; }
    public Instant getTimestamp() { return timestamp; }
    public void setTimestamp(Instant timestamp) { this.timestamp = timestamp; }

    public Long getTtftMs() { return ttftMs; }
    public void setTtftMs(Long ttftMs) { this.ttftMs = ttftMs; }
    public Long getTokenTotal() { return tokenTotal; }
    public void setTokenTotal(Long tokenTotal) { this.tokenTotal = tokenTotal; }
    public String getStatusDot() { return statusDot; }
    public void setStatusDot(String statusDot) { this.statusDot = statusDot; }
    public boolean isRetryRecovered() { return retryRecovered; }
    public void setRetryRecovered(boolean retryRecovered) { this.retryRecovered = retryRecovered; }
}
