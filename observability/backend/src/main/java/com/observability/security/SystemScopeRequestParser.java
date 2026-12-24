package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Strict multi-system scope request parser for GET query parameters and POST JSON bodies (Topic 87 §4.1, B02, B06).
 *
 * <p>Enforces:
 * <ul>
 *   <li>No mixing of {@code systemKey} and {@code systemKeys} (400 {@code SCOPE_PARAMS_CONFLICT}).</li>
 *   <li>No duplicate {@code systemKey} parameters (400 {@code DUPLICATE_SYSTEM_KEY_PARAM}).</li>
 *   <li>No empty arrays, blank strings, literal {@code "null"}, non-string elements, or wildcard/regex characters.</li>
 *   <li>Maximum {@value #MAX_EXPLICIT_SYSTEM_KEYS} distinct explicit keys; excess is rejected (400), never truncated.</li>
 *   <li>Valid multi-key lists are deduplicated and sorted canonically.</li>
 * </ul>
 */
public final class SystemScopeRequestParser {

    public static final int MAX_EXPLICIT_SYSTEM_KEYS = 50;
    public static final Pattern VALID_SYSTEM_KEY = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$");

    private SystemScopeRequestParser() {
    }

    public enum ScopeSelectionKind {
        AUTHORIZED_SET,
        SYSTEM,
        SUBSET
    }

    public record ParsedScopeRequest(ScopeSelectionKind kind, List<String> requestedKeys) {

        public ParsedScopeRequest {
            kind = kind == null ? ScopeSelectionKind.AUTHORIZED_SET : kind;
            requestedKeys = requestedKeys == null ? List.of() : List.copyOf(requestedKeys);
        }

        public static ParsedScopeRequest authorizedSet() {
            return new ParsedScopeRequest(ScopeSelectionKind.AUTHORIZED_SET, List.of());
        }

        public static ParsedScopeRequest singleSystem(String systemKey) {
            return new ParsedScopeRequest(ScopeSelectionKind.SYSTEM, List.of(systemKey));
        }

        public static ParsedScopeRequest subset(List<String> keys) {
            return new ParsedScopeRequest(ScopeSelectionKind.SUBSET, keys);
        }

        public String legacySingleKey() {
            return kind == ScopeSelectionKind.SYSTEM && requestedKeys.size() == 1
                    ? requestedKeys.get(0)
                    : null;
        }
    }

    /**
     * Parses GET query parameters directly from {@link HttpServletRequest#getParameterValues(String)}
     * so repeated {@code systemKeys=A&systemKeys=B} and duplicate {@code systemKey=A&systemKey=B}
     * are never collapsed by a {@code Map<String, String>}.
     */
    public static ParsedScopeRequest parseGetRequest(HttpServletRequest request) {
        if (request == null) {
            return ParsedScopeRequest.authorizedSet();
        }
        String[] singleValues = request.getParameterValues("systemKey");
        String[] multiValues = request.getParameterValues("systemKeys");
        if (singleValues != null && multiValues != null) {
            throw new ScopeRequestException("SCOPE_PARAMS_CONFLICT",
                    "Cannot specify both systemKey and systemKeys");
        }
        if (singleValues != null) {
            if (singleValues.length > 1) {
                throw new ScopeRequestException("DUPLICATE_SYSTEM_KEY_PARAM",
                        "systemKey parameter must not be repeated");
            }
            String key = validateKey(singleValues[0], "INVALID_SYSTEM_KEY_PARAM");
            return ParsedScopeRequest.singleSystem(key);
        }
        if (multiValues != null) {
            if (multiValues.length == 0) {
                throw new ScopeRequestException("INVALID_SYSTEM_KEYS_PARAM",
                        "systemKeys must not be empty");
            }
            Set<String> normalized = new TreeSet<>();
            for (String raw : multiValues) {
                String key = validateKey(raw, "INVALID_SYSTEM_KEYS_PARAM");
                normalized.add(key);
                if (normalized.size() > MAX_EXPLICIT_SYSTEM_KEYS) {
                    throw new ScopeRequestException("SYSTEM_KEYS_LIMIT_EXCEEDED",
                            "systemKeys cannot exceed " + MAX_EXPLICIT_SYSTEM_KEYS + " distinct systems");
                }
            }
            if (normalized.isEmpty()) {
                throw new ScopeRequestException("INVALID_SYSTEM_KEYS_PARAM",
                        "systemKeys must not be empty");
            }
            return ParsedScopeRequest.subset(List.copyOf(normalized));
        }
        return ParsedScopeRequest.authorizedSet();
    }

    /**
     * Legacy fallback when no {@link HttpServletRequest} is available (e.g. direct unit-test invocation).
     * Null means AUTHORIZED_SET; non-null is validated strictly.
     */
    public static ParsedScopeRequest parseLegacySingleKey(String systemKey) {
        if (systemKey == null) {
            return ParsedScopeRequest.authorizedSet();
        }
        return ParsedScopeRequest.singleSystem(validateKey(systemKey, "INVALID_SYSTEM_KEY_PARAM"));
    }

    /**
     * Parses POST JSON body fields without explicit presence flags (non-null indicates presence).
     */
    public static ParsedScopeRequest parsePostBody(String systemKey, Object rawSystemKeys) {
        return parsePostBody(systemKey != null, systemKey, rawSystemKeys != null, rawSystemKeys);
    }

    /**
     * Parses POST JSON body fields with explicit field-presence flags so explicit {@code "systemKeys": null}
     * or {@code "systemKey": null} is rejected with HTTP 400 rather than silently treated as omitted.
     */
    public static ParsedScopeRequest parsePostBody(boolean hasSystemKeyField,
                                                   Object rawSystemKey,
                                                   boolean hasSystemKeysField,
                                                   Object rawSystemKeys) {
        if (hasSystemKeyField && hasSystemKeysField) {
            throw new ScopeRequestException("SCOPE_PARAMS_CONFLICT",
                    "Cannot specify both systemKey and systemKeys");
        }
        if (hasSystemKeyField) {
            if (rawSystemKey == null) {
                throw new ScopeRequestException("INVALID_SYSTEM_KEY_PARAM",
                        "systemKey must not be null");
            }
            if (!(rawSystemKey instanceof String s)) {
                throw new ScopeRequestException("INVALID_SYSTEM_KEY_PARAM",
                        "systemKey must be a string");
            }
            return ParsedScopeRequest.singleSystem(validateKey(s, "INVALID_SYSTEM_KEY_PARAM"));
        }
        if (hasSystemKeysField) {
            return parseRawSystemKeys(rawSystemKeys);
        }
        return ParsedScopeRequest.authorizedSet();
    }

    private static ParsedScopeRequest parseRawSystemKeys(Object rawSystemKeys) {
        if (rawSystemKeys == null) {
            throw new ScopeRequestException("INVALID_SYSTEM_KEYS_PARAM",
                    "systemKeys must not be null");
        }
        if (rawSystemKeys instanceof JsonNode node) {
            if (node.isNull() || !node.isArray()) {
                throw new ScopeRequestException("INVALID_SYSTEM_KEYS_PARAM",
                        "systemKeys must be a JSON array of strings");
            }
            if (node.isEmpty()) {
                throw new ScopeRequestException("INVALID_SYSTEM_KEYS_PARAM",
                        "systemKeys must not be empty");
            }
            Set<String> normalized = new TreeSet<>();
            for (JsonNode element : node) {
                if (element == null || !element.isTextual()) {
                    throw new ScopeRequestException("INVALID_SYSTEM_KEYS_PARAM",
                            "Every element of systemKeys must be a string");
                }
                String key = validateKey(element.asText(), "INVALID_SYSTEM_KEYS_PARAM");
                normalized.add(key);
                if (normalized.size() > MAX_EXPLICIT_SYSTEM_KEYS) {
                    throw new ScopeRequestException("SYSTEM_KEYS_LIMIT_EXCEEDED",
                            "systemKeys cannot exceed " + MAX_EXPLICIT_SYSTEM_KEYS + " distinct systems");
                }
            }
            return ParsedScopeRequest.subset(List.copyOf(normalized));
        }
        if (rawSystemKeys instanceof Collection<?> collection) {
            if (collection.isEmpty()) {
                throw new ScopeRequestException("INVALID_SYSTEM_KEYS_PARAM",
                        "systemKeys must not be empty");
            }
            Set<String> normalized = new TreeSet<>();
            for (Object element : collection) {
                if (!(element instanceof String s)) {
                    throw new ScopeRequestException("INVALID_SYSTEM_KEYS_PARAM",
                            "Every element of systemKeys must be a string");
                }
                String key = validateKey(s, "INVALID_SYSTEM_KEYS_PARAM");
                normalized.add(key);
                if (normalized.size() > MAX_EXPLICIT_SYSTEM_KEYS) {
                    throw new ScopeRequestException("SYSTEM_KEYS_LIMIT_EXCEEDED",
                            "systemKeys cannot exceed " + MAX_EXPLICIT_SYSTEM_KEYS + " distinct systems");
                }
            }
            return ParsedScopeRequest.subset(List.copyOf(normalized));
        }
        throw new ScopeRequestException("INVALID_SYSTEM_KEYS_PARAM",
                "systemKeys must be an array of strings");
    }

    public static String validateKey(String raw, String errorCode) {
        if (raw == null || raw.isBlank()) {
            throw new ScopeRequestException(errorCode, "System key must not be blank");
        }
        if (!raw.equals(raw.trim())) {
            throw new ScopeRequestException(errorCode, "System key must not contain leading or trailing whitespace");
        }
        if ("null".equalsIgnoreCase(raw)) {
            throw new ScopeRequestException(errorCode, "System key must not be literal 'null'");
        }
        if (!VALID_SYSTEM_KEY.matcher(raw).matches()) {
            throw new ScopeRequestException(errorCode,
                    "System key contains invalid characters or wildcard syntax");
        }
        return raw;
    }
}
