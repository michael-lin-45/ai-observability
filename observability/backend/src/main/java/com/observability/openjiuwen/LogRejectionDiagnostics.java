package com.observability.openjiuwen;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.AbstractMap;
import java.util.Map;
import java.util.Set;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Request-local fixed log rejection categories. Never retains payloads or exception text. */
public final class LogRejectionDiagnostics {
    public static final String PROTECTED_IDENTITY_PREFLIGHT = "PROTECTED_IDENTITY_PREFLIGHT";
    public static final String NORMALIZATION_QUARANTINE = "NORMALIZATION_QUARANTINE";
    public static final String PARSER_UNMATERIALIZED = "PARSER_UNMATERIALIZED";
    public static final String OTHER = "OTHER";

    private static final String PREFLIGHT_KEY = "diagnosticPreflightRejected";
    private static final String NORMALIZATION_KEY = "diagnosticNormalizationQuarantined";
    private static final String PARSED_KEY = "parsed";

    private LogRejectionDiagnostics() { }

    /** Map entries preserve the legacy JSON shape; diagnostic counters stay internal. */
    public static Map<String, Object> outcome(long parsed, long quarantined,
                                              long preflightRejected, long normalizationQuarantined) {
        return new OutcomeMap(parsed, quarantined, preflightRejected, normalizationQuarantined);
    }

    public static final class OutcomeMap extends AbstractMap<String, Object> {
        private final Map<String, Object> visible;
        private final long preflightRejected;
        private final long normalizationQuarantined;

        private OutcomeMap(long parsed, long quarantined, long preflightRejected,
                           long normalizationQuarantined) {
            this.visible = Map.of("parsed", parsed, "quarantined", quarantined);
            this.preflightRejected = preflightRejected;
            this.normalizationQuarantined = normalizationQuarantined;
        }

        @Override public Set<Entry<String, Object>> entrySet() { return visible.entrySet(); }
        public long preflightRejected() { return preflightRejected; }
        public long normalizationQuarantined() { return normalizationQuarantined; }
    }

    public static String sha256(byte[] requestBody) {
        byte[] input = requestBody == null ? new byte[0] : requestBody;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    public static Map<String, Long> summarize(long originalCount, long ackRejected,
                                               Map<String, ?> outcome) {
        long total = Math.max(0L, originalCount);
        long rejected = Math.min(total, Math.max(0L, ackRejected));
        long remaining = rejected;

        long preflightInput = count(outcome, PREFLIGHT_KEY);
        long normalizationInput = count(outcome, NORMALIZATION_KEY);
        long parsedInput = count(outcome, PARSED_KEY);

        long preflight = bounded(preflightInput, remaining);
        remaining -= preflight;
        long normalization = bounded(normalizationInput, remaining);
        remaining -= normalization;

        long parser = 0L;
        if (preflightInput >= 0L && normalizationInput >= 0L && parsedInput >= 0L) {
            long parsed = Math.min(total, parsedInput);
            long residual = Math.max(0L, total - preflight - normalization - parsed);
            parser = bounded(residual, remaining);
            remaining -= parser;
        }

        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put(PROTECTED_IDENTITY_PREFLIGHT, preflight);
        counts.put(NORMALIZATION_QUARANTINE, normalization);
        counts.put(PARSER_UNMATERIALIZED, parser);
        counts.put(OTHER, remaining);
        return Collections.unmodifiableMap(counts);
    }

    private static long count(Map<String, ?> outcome, String key) {
        if (outcome == null) return -1L;
        if (outcome instanceof OutcomeMap diagnostic) {
            if (PREFLIGHT_KEY.equals(key)) return diagnostic.preflightRejected();
            if (NORMALIZATION_KEY.equals(key)) return diagnostic.normalizationQuarantined();
        }
        Object value = outcome.get(key);
        if (!(value instanceof Number number)) return -1L;
        long count = number.longValue();
        return count < 0L ? -1L : count;
    }

    private static long bounded(long value, long remaining) {
        return Math.min(Math.max(0L, value), Math.max(0L, remaining));
    }
}
