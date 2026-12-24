package com.observability.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import com.observability.security.SystemScopeRequestParser;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Stable-ID batch query request; governance, multi-system scope parsing, and bounds are enforced by the controller/catalog.
 * Retains record-style accessors and constructors for pre-87 callers while tracking explicit JSON presence of
 * {@code systemKey} and {@code systemKeys} so malformed inputs (e.g. {@code "systemKeys": null}, {@code []},
 * non-string elements, or mixing both keys) are rejected with HTTP 400 (Topic 87 §4.1, B06).
 */
public final class MetricBatchQueryRequest {

    private List<String> metricIds = List.of();
    private Instant from;
    private Instant to;
    private String step;
    private String systemKey;
    private Object rawSystemKey;
    private boolean hasSystemKeyField;
    private Object rawSystemKeys;
    private boolean hasSystemKeysField;
    private String displayWindow;
    private String format;

    @JsonCreator
    public MetricBatchQueryRequest() {
    }

    public MetricBatchQueryRequest(List<String> metricIds, Instant from, Instant to, String step) {
        this(metricIds, from, to, step, null, null);
    }

    public MetricBatchQueryRequest(List<String> metricIds, Instant from, Instant to, String step, String systemKey) {
        this(metricIds, from, to, step, systemKey, null);
    }

    public MetricBatchQueryRequest(
            List<String> metricIds,
            Instant from,
            Instant to,
            String step,
            String systemKey,
            String displayWindow) {
        this.metricIds = metricIds == null ? List.of() : List.copyOf(metricIds);
        this.from = from;
        this.to = to;
        this.step = step;
        if (systemKey != null) {
            this.systemKey = systemKey;
            this.rawSystemKey = systemKey;
            this.hasSystemKeyField = true;
        }
        this.displayWindow = displayWindow;
    }

    public MetricBatchQueryRequest(
            List<String> metricIds,
            Instant from,
            Instant to,
            String step,
            List<String> systemKeys,
            String displayWindow,
            boolean multiSystem) {
        this.metricIds = metricIds == null ? List.of() : List.copyOf(metricIds);
        this.from = from;
        this.to = to;
        this.step = step;
        if (multiSystem) {
            this.rawSystemKeys = systemKeys;
            this.hasSystemKeysField = true;
        }
        this.displayWindow = displayWindow;
    }

    @JsonProperty("metricIds")
    public List<String> metricIds() {
        return metricIds;
    }

    @JsonSetter("metricIds")
    public void setMetricIds(List<String> metricIds) {
        this.metricIds = metricIds == null ? null : List.copyOf(metricIds);
    }

    @JsonProperty("from")
    public Instant from() {
        return from;
    }

    @JsonSetter("from")
    public void setFrom(Instant from) {
        this.from = from;
    }

    @JsonProperty("to")
    public Instant to() {
        return to;
    }

    @JsonSetter("to")
    public void setTo(Instant to) {
        this.to = to;
    }

    @JsonProperty("step")
    public String step() {
        return step;
    }

    @JsonSetter("step")
    public void setStep(String step) {
        this.step = step;
    }

    @JsonProperty("systemKey")
    public String systemKey() {
        return systemKey;
    }

    @JsonSetter("systemKey")
    public void setSystemKeyRaw(JsonNode node) {
        this.hasSystemKeyField = true;
        if (node == null || node.isNull()) {
            this.rawSystemKey = null;
            this.systemKey = null;
        } else if (node.isTextual()) {
            this.rawSystemKey = node.asText();
            this.systemKey = node.asText();
        } else {
            this.rawSystemKey = node;
            this.systemKey = null;
        }
    }

    @JsonProperty("systemKeys")
    public Object rawSystemKeys() {
        return rawSystemKeys;
    }

    @JsonSetter("systemKeys")
    public void setSystemKeysRaw(JsonNode node) {
        this.hasSystemKeysField = true;
        this.rawSystemKeys = (node == null || node.isNull()) ? null : node;
    }

    @JsonProperty("displayWindow")
    public String displayWindow() {
        return displayWindow;
    }

    @JsonSetter("displayWindow")
    public void setDisplayWindow(String displayWindow) {
        this.displayWindow = displayWindow;
    }

    @JsonProperty("format")
    public String format() {
        return format;
    }

    @JsonSetter("format")
    public void setFormat(String format) {
        this.format = format;
    }

    public boolean hasSystemKeyField() {
        return hasSystemKeyField;
    }

    public boolean hasSystemKeysField() {
        return hasSystemKeysField;
    }

    public SystemScopeRequestParser.ParsedScopeRequest parseScope() {
        return SystemScopeRequestParser.parsePostBody(
                hasSystemKeyField, rawSystemKey, hasSystemKeysField, rawSystemKeys);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MetricBatchQueryRequest that)) return false;
        return hasSystemKeyField == that.hasSystemKeyField
                && hasSystemKeysField == that.hasSystemKeysField
                && Objects.equals(metricIds, that.metricIds)
                && Objects.equals(from, that.from)
                && Objects.equals(to, that.to)
                && Objects.equals(step, that.step)
                && Objects.equals(systemKey, that.systemKey)
                && Objects.equals(rawSystemKeys, that.rawSystemKeys)
                && Objects.equals(displayWindow, that.displayWindow)
                && Objects.equals(format, that.format);
    }

    @Override
    public int hashCode() {
        return Objects.hash(metricIds, from, to, step, systemKey, rawSystemKeys, displayWindow, format);
    }
}
