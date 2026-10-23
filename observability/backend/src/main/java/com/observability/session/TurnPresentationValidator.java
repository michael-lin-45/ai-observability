/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 */
package com.observability.session;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Governs the optional {@code presentation} object of a 1.1 safe projection
 * (79 supplement §4.2): closed field set, THINK summaries limited to the fixed
 * factual whitelist (never raw reasoning text), bounded segments, whole finite
 * offsets, and the shared event byte cap.
 */
public final class TurnPresentationValidator {

    /** Presentation objects live inside the shared 64KiB event cap. */
    public static final int MAX_PRESENTATION_BYTES = 8 * 1024;

    private static final Set<String> TOP = Set.of("schema_version", "capture_state", "first_body_ms",
            "segments", "truncated", "think_events");
    private static final Set<String> SEGMENT = Set.of("kind", "offset_ms", "summary");
    private static final Set<String> THINK_SUMMARIES = Set.of("已收到独立思考事件");
    private static final Set<String> KINDS = Set.of("THINK", "BODY");

    private TurnPresentationValidator() { }

    /**
     * Validate and canonicalize a presentation object.
     *
     * @param raw candidate object
     * @return immutable canonical copy
     * @throws IllegalArgumentException on any contract violation
     */
    public static Map<String, Object> validate(Object raw) {
        if (!(raw instanceof Map<?, ?> body) || !TOP.containsAll(body.keySet())) {
            throw invalid();
        }
        if (!"1".equals(body.get("schema_version")) || !"CAPTURED".equals(body.get("capture_state"))) {
            throw invalid();
        }
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("schema_version", "1");
        canonical.put("capture_state", "CAPTURED");
        if (body.containsKey("first_body_ms")) {
            canonical.put("first_body_ms", whole(body.get("first_body_ms")));
        }
        if (!(body.get("segments") instanceof List<?> segments) || segments.isEmpty() || segments.size() > 32) {
            throw invalid();
        }
        List<Map<String, Object>> frozen = new ArrayList<>();
        for (Object item : segments) {
            if (!(item instanceof Map<?, ?> segment) || !SEGMENT.containsAll(segment.keySet())) {
                throw invalid();
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("kind", member(segment.get("kind"), KINDS));
            row.put("offset_ms", whole(segment.get("offset_ms")));
            if (segment.containsKey("summary")) {
                if (!"THINK".equals(segment.get("kind"))) {
                    throw invalid();
                }
                row.put("summary", member(segment.get("summary"), THINK_SUMMARIES));
            }
            frozen.add(Collections.unmodifiableMap(row));
        }
        canonical.put("segments", List.copyOf(frozen));
        if (!(body.get("truncated") instanceof Boolean truncated)) {
            throw invalid();
        }
        canonical.put("truncated", truncated);
        if (body.containsKey("think_events")) {
            if (!truncated) {
                throw invalid();
            }
            canonical.put("think_events", whole(body.get("think_events")));
        }
        Map<String, Object> frozenAll = Collections.unmodifiableMap(canonical);
        try {
            byte[] encoded = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(frozenAll);
            if (encoded.length > MAX_PRESENTATION_BYTES) {
                throw new IllegalArgumentException("PRESENTATION_TOO_LARGE");
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw invalid();
        }
        return frozenAll;
    }

    private static long whole(Object raw) {
        if (!(raw instanceof Number number)) {
            throw invalid();
        }
        try {
            long value = new BigDecimal(number.toString()).longValueExact();
            if (value < 0) {
                throw invalid();
            }
            return value;
        } catch (NumberFormatException | ArithmeticException failure) {
            throw invalid();
        }
    }

    private static String member(Object raw, Set<String> choices) {
        if (!(raw instanceof String text) || !choices.contains(text)) {
            throw invalid();
        }
        return text;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("PRESENTATION_INVALID");
    }
}
