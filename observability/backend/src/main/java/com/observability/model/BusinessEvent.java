package com.observability.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * 业务埋点事件实体 — 映射 {@code business_events} 表。
 *
 * <p>受控移动端事件包括：
 * <ul>
 *   <li>{@code mbank_card_click} — 业务引导办理次数（必传 card_type）</li>
 *   <li>{@code mbank_human_click} — 旧版转人工入口点击次数（必传 source；不等同 BUS-001）</li>
 * </ul>
 *
 * <p>时间以 {@link Instant} 入库；展示层按所需业务时区格式化。
 */
@Entity
@Table(name = "business_events")
public class BusinessEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Client-generated idempotency key. Legacy events may leave it null. */
    @Column(name = "event_id", unique = true, length = 128)
    private String eventId;

    /** Trusted composite attribution; only bound interactions fill it, legacy rows stay NULL. */
    @Column(name = "system_key", length = 64)
    private String systemKey;

    @Column(name = "producer", length = 64)
    private String producer;

    @Column(name = "session_id", length = 64)
    private String sessionId;

    @Column(name = "trace_id", length = 64)
    private String traceId;

    @Column(name = "user_id", length = 64)
    private String userId;

    @Column(name = "agent", length = 64)
    private String agent;

    /** Controlled mobile event type (non-null). */
    @Column(name = "event_type", nullable = false, length = 32)
    private String eventType;

    /** 仅 mbank_card_click：卡片业务类型 */
    @Column(name = "card_type", length = 32)
    private String cardType;

    /** 仅 mbank_human_click：chat_bar|card_menu|timeout（可 groupBy） */
    @Column(name = "source", length = 32)
    private String source;

    @Column(name = "channel", length = 32)
    private String channel;

    @Column(name = "page", length = 64)
    private String page;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "result", length = 16)
    private String result;

    @Column(name = "app_version", length = 32)
    private String appVersion;

    @Column(name = "endpoint", length = 128)
    private String endpoint;

    @Column(name = "turn_id", length = 128)
    private String turnId;

    @Column(name = "suggestion_id", length = 128)
    private String suggestionId;

    @Column(name = "exposure_id", length = 128)
    private String exposureId;

    @Column(name = "position_index")
    private Integer position;

    @Column(name = "search_id", length = 128)
    private String searchId;

    @Column(name = "card_id", length = 128)
    private String cardId;

    @Column(name = "flow_id", length = 128)
    private String flowId;

    @Column(name = "product_code", length = 128)
    private String productCode;

    @Column(name = "purchase_order_key", length = 64, unique = true)
    private String purchaseOrderKey;

    @Column(name = "business_type", length = 64)
    private String businessType;

    @Column(name = "action_type", length = 32)
    private String actionType;

    @Column(name = "outcome_reason", length = 32)
    private String outcomeReason;

    /** Settled-turn push: server-side admission instant of the turn (never the client clock). */
    @Column(name = "admitted_at")
    private Instant admittedAt;

    /** Settled-turn push: SUCCESS / FAILURE / CANCELLED technical terminal. */
    @Column(name = "technical_outcome", length = 16)
    private String technicalOutcome;

    /** Settled-turn push: NOT_ENTERED / ENTERED / CONTEXT_LIMIT_FAILURE inference state. */
    @Column(name = "inference_status", length = 32)
    private String inferenceStatus;

    @Column(name = "created_at")
    private Instant createdAt;

    public BusinessEvent() {}

    public BusinessEvent(Long id, String sessionId, String traceId, String userId, String agent,
                         String eventType, String cardType, String source, String channel, Instant createdAt) {
        this.id = id;
        this.sessionId = sessionId;
        this.traceId = traceId;
        this.userId = userId;
        this.agent = agent;
        this.eventType = eventType;
        this.cardType = cardType;
        this.source = source;
        this.channel = channel;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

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
    public void setEventType(String eventType) { this.eventType = eventType; }

    public String getCardType() { return cardType; }
    public void setCardType(String cardType) { this.cardType = cardType; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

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

    public String getProductCode() { return productCode; }
    public void setProductCode(String productCode) { this.productCode = productCode; }

    public String getPurchaseOrderKey() { return purchaseOrderKey; }
    public void setPurchaseOrderKey(String purchaseOrderKey) { this.purchaseOrderKey = purchaseOrderKey; }

    public String getBusinessType() { return businessType; }
    public void setBusinessType(String businessType) { this.businessType = businessType; }

    public String getActionType() { return actionType; }
    public void setActionType(String actionType) { this.actionType = actionType; }

    public String getOutcomeReason() { return outcomeReason; }
    public void setOutcomeReason(String outcomeReason) { this.outcomeReason = outcomeReason; }

    public Instant getAdmittedAt() { return admittedAt; }
    public void setAdmittedAt(Instant admittedAt) { this.admittedAt = admittedAt; }

    public String getTechnicalOutcome() { return technicalOutcome; }
    public void setTechnicalOutcome(String technicalOutcome) { this.technicalOutcome = technicalOutcome; }

    public String getInferenceStatus() { return inferenceStatus; }
    public void setInferenceStatus(String inferenceStatus) { this.inferenceStatus = inferenceStatus; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public String getSystemKey() { return systemKey; }

    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }

    public String getProducer() { return producer; }

    public void setProducer(String producer) { this.producer = producer; }
}
