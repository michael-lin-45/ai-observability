package com.observability.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * 业务埋点事件实体 — 映射 {@code business_events} 表。
 *
 * <p>受控移动端事件包括：
 * <ul>
 *   <li>{@code mbank_card_click} — 业务引导办理次数（必传 card_type）</li>
 *   <li>{@code mbank_human_click} — 转人工次数（必传 source）</li>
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

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
