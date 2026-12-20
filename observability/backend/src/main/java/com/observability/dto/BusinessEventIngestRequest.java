package com.observability.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * 业务埋点入库请求 — POST /api/v1/business-events。
 *
 * <p>校验规则（错误码见 §7.3）：
 * <ul>
     *   <li>{@code event_type} 必填，且必须属于受控移动端事件集合（40001 无效）</li>
 *   <li>mbank_card_click 必传 {@code card_type}（40002 缺必传维度）</li>
 *   <li>mbank_human_click 必传 {@code source}（40002 缺必传维度）</li>
 * </ul>
 */
public class BusinessEventIngestRequest {

    @JsonAlias("event_id")
    private String eventId;
    @JsonAlias("session_id")
    private String sessionId;
    @JsonAlias("trace_id")
    private String traceId;
    @JsonAlias("user_id")
    private String userId;
    private String agent;

    @JsonAlias("event_type")
    private String eventType;

    @JsonAlias("card_type")
    private String cardType;
    private String source;
    /**
     * Trusted attribution. {@code system_key} is the snake_case spelling every bank stack and
     * local script already uses; without the alias Jackson binds NULL and the machine write
     * silently degrades into the anonymous (<em>unscoped</em>) branch — the event then lands
     * without system/producer and never reaches a governed funnel.
     */
    @JsonAlias("system_key")
    private String systemKey;
    private String producer;
    private String channel;
    private String page;
    @JsonAlias("duration_ms")
    private Long durationMs;
    private String result;
    @JsonAlias("app_version")
    private String appVersion;
    private String endpoint;

    @JsonAlias("turn_id")
    private String turnId;
    @JsonAlias("answer_id")
    private String answerId;
    private String intent;
    @JsonAlias("answer_status")
    private String answerStatus;
    @JsonAlias("presentation_version")
    private Integer presentationVersion;

    @JsonAlias("suggestion_id")
    private String suggestionId;
    @JsonAlias("exposure_id")
    private String exposureId;
    private Integer position;
    @JsonAlias("search_id")
    private String searchId;
    @JsonAlias("card_id")
    private String cardId;
    @JsonAlias("flow_id")
    private String flowId;
    @JsonAlias("business_type")
    private String businessType;
    @JsonAlias("action_type")
    private String actionType;
    @JsonAlias("outcome_reason")
    private String outcomeReason;

    /**
     * Settled-turn push closure triple (WP-6). {@code admitted_at} is the server-side
     * admission instant (ISO-8601 string, same convention as {@link #ts}).
     */
    @JsonAlias("admitted_at")
    private String admittedAt;
    @JsonAlias("technical_outcome")
    private String technicalOutcome;
    @JsonAlias("inference_status")
    private String inferenceStatus;

    /** ISO-8601 时间戳字符串（可带时区偏移）；为空则使用服务端接收时间。 */
    private String ts;

    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }

    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getAgent() { return agent; }
    public void setAgent(String agent) { this.agent = agent; }

    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = com.observability.ingest.BusinessEventNames.canonical(eventType); }

    public String getCardType() { return cardType; }
    public void setCardType(String cardType) { this.cardType = cardType; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getProducer() { return producer; }
    public void setProducer(String producer) { this.producer = producer; }

    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }

    public String getPage() { return page; }
    public void setPage(String page) { this.page = page; }

    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }

    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }

    public String getAppVersion() { return appVersion; }
    public void setAppVersion(String appVersion) { this.appVersion = appVersion; }

    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }

    public String getTurnId() { return turnId; }
    public void setTurnId(String turnId) { this.turnId = turnId; }

    public String getAnswerId() { return answerId; }
    public void setAnswerId(String answerId) { this.answerId = answerId; }

    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }

    public String getAnswerStatus() { return answerStatus; }
    public void setAnswerStatus(String answerStatus) { this.answerStatus = answerStatus; }

    public Integer getPresentationVersion() { return presentationVersion; }
    public void setPresentationVersion(Integer presentationVersion) {
        this.presentationVersion = presentationVersion;
    }

    public String getSuggestionId() { return suggestionId; }
    public void setSuggestionId(String suggestionId) { this.suggestionId = suggestionId; }

    public String getExposureId() { return exposureId; }
    public void setExposureId(String exposureId) { this.exposureId = exposureId; }

    public Integer getPosition() { return position; }
    public void setPosition(Integer position) { this.position = position; }

    public String getSearchId() { return searchId; }
    public void setSearchId(String searchId) { this.searchId = searchId; }

    public String getCardId() { return cardId; }
    public void setCardId(String cardId) { this.cardId = cardId; }

    public String getFlowId() { return flowId; }
    public void setFlowId(String flowId) { this.flowId = flowId; }

    public String getBusinessType() { return businessType; }
    public void setBusinessType(String businessType) { this.businessType = businessType; }

    public String getActionType() { return actionType; }
    public void setActionType(String actionType) { this.actionType = actionType; }

    public String getOutcomeReason() { return outcomeReason; }
    public void setOutcomeReason(String outcomeReason) { this.outcomeReason = outcomeReason; }

    public String getAdmittedAt() { return admittedAt; }
    public void setAdmittedAt(String admittedAt) { this.admittedAt = admittedAt; }

    public String getTechnicalOutcome() { return technicalOutcome; }
    public void setTechnicalOutcome(String technicalOutcome) { this.technicalOutcome = technicalOutcome; }

    public String getInferenceStatus() { return inferenceStatus; }
    public void setInferenceStatus(String inferenceStatus) { this.inferenceStatus = inferenceStatus; }

    public String getTs() { return ts; }
    public void setTs(String ts) { this.ts = ts; }
}
