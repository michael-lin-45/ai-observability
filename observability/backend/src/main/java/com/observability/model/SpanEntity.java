package com.observability.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * JPA Entity — Span 记录
 * 对应 H2 表 spans
 */
@Entity
@Table(name = "spans", indexes = {
    @Index(name = "idx_spans_trace", columnList = "traceId"),
    @Index(name = "idx_spans_time", columnList = "startTime"),
    @Index(name = "idx_spans_opname", columnList = "operationName"),
    @Index(name = "idx_spans_candidate_system_time_trace", columnList = "business_candidate_v1,system_key,start_time,trace_id")
})
public class SpanEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trace_id", nullable = false, length = 64)
    private String traceId;

    @Column(name = "span_id", nullable = false, length = 64)
    private String spanId;

    @Column(name = "parent_span_id", length = 64)
    private String parentSpanId;

    @Column(name = "dify_native_registration", length = 64)
    private String difyNativeRegistration;

    public String getDifyNativeRegistration() { return difyNativeRegistration; }
    public void setDifyNativeRegistration(String value) { difyNativeRegistration = value; }

    @Column(name = "service_name", length = 64)
    private String serviceName;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "operation_name", length = 256)
    private String operationName;

    /** INTERNAL / SERVER / CLIENT */
    @Column(length = 16)
    private String kind;

    @Column(name = "start_time", nullable = false)
    private Instant startTime;

    @Column(name = "end_time")
    private Instant endTime;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "clock_skew_reason", length = 64)
    private String clockSkewReason;

    /** OK / ERROR */
    @Column(name = "status_code", length = 16)
    private String statusCode;

    /**
     * JSON 自定义属性
     * 含 ai.io.prompt / ai.io.response / ai.token.* 等
     * 20260828: 4096 → TEXT（治理通道完整 prompt 含 [SYSTEM] 系统提示词 6KB+，
     * VARCHAR(4096) 会 22001 拒写；schema.sql 已同步 ALTER TABLE）
     */
    @Column(columnDefinition = "CLOB")
    private String attributes;

    @Column(name = "business_candidate_v1")
    private Boolean businessCandidateV1;

    @PrePersist
    @PreUpdate
    void refreshBusinessCandidateProjection() {
        businessCandidateV1 = com.observability.repository.SpanBusinessCandidate.matches(
                systemKey, parentSpanId, operationName, attributes);
    }

    public Boolean getBusinessCandidateV1() { return businessCandidateV1; }

    @Lob
    @Column(name = "io_prompt_masked")
    private String ioPromptMasked;

    @Lob
    @Column(name = "io_response_masked")
    private String ioResponseMasked;

    @Lob
    @Column(name = "graph_node_input")
    private String graphNodeInput;

    @Lob
    @Column(name = "graph_node_output")
    private String graphNodeOutput;

    public SpanEntity() {}

    /** Detached projection for model analytics. Never fetch prompt, response or graph IO here. */
    public SpanEntity(Long id, String traceId, String spanId, String parentSpanId, String serviceName,
                      String systemKey, String operationName, String kind, Instant startTime, Instant endTime,
                      Long durationMs, String clockSkewReason, String statusCode, String attributes) {
        this.id = id;
        this.traceId = traceId;
        this.spanId = spanId;
        this.parentSpanId = parentSpanId;
        this.serviceName = serviceName;
        this.systemKey = systemKey;
        this.operationName = operationName;
        this.kind = kind;
        this.startTime = startTime;
        this.endTime = endTime;
        this.durationMs = durationMs;
        this.clockSkewReason = clockSkewReason;
        this.statusCode = statusCode;
        this.attributes = attributes;
    }

    // ── Getters / Setters ──

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }

    public String getSpanId() { return spanId; }
    public void setSpanId(String spanId) { this.spanId = spanId; }

    public String getParentSpanId() { return parentSpanId; }
    public void setParentSpanId(String parentSpanId) { this.parentSpanId = parentSpanId; }

    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }

    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }

    public String getOperationName() { return operationName; }
    public void setOperationName(String operationName) { this.operationName = operationName; }

    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }

    public Instant getStartTime() { return startTime; }
    public void setStartTime(Instant startTime) { this.startTime = startTime; }

    public Instant getEndTime() { return endTime; }
    public void setEndTime(Instant endTime) { this.endTime = endTime; }

    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }
    public String getClockSkewReason() { return clockSkewReason; }
    public void setClockSkewReason(String clockSkewReason) { this.clockSkewReason = clockSkewReason; }

    public String getStatusCode() { return statusCode; }
    public void setStatusCode(String statusCode) { this.statusCode = statusCode; }

    public String getAttributes() { return attributes; }
    public void setAttributes(String attributes) { this.attributes = attributes; }

    public String getIoPromptMasked() { return ioPromptMasked; }
    public void setIoPromptMasked(String ioPromptMasked) { this.ioPromptMasked = ioPromptMasked; }
    public String getIoResponseMasked() { return ioResponseMasked; }
    public void setIoResponseMasked(String ioResponseMasked) { this.ioResponseMasked = ioResponseMasked; }
    public String getGraphNodeInput() { return graphNodeInput; }
    public void setGraphNodeInput(String graphNodeInput) { this.graphNodeInput = graphNodeInput; }
    public String getGraphNodeOutput() { return graphNodeOutput; }
    public void setGraphNodeOutput(String graphNodeOutput) { this.graphNodeOutput = graphNodeOutput; }
}
