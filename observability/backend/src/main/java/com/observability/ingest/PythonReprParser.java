package com.observability.ingest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Restricted Python repr reader. Accepts tuples, lists and scalars only.
 * Never evaluates expressions.
 */
public final class PythonReprParser {

    private PythonReprParser() {
    }

    public record ParseResult(boolean fallback, Map<String, String> fields, String raw) {
        public ParseResult {
            fields = fields == null ? Map.of() : Map.copyOf(fields);
        }
    }

    public static ParseResult parse(String raw) {
        if (raw == null) {
            return new ParseResult(true, Map.of(), "");
        }
        String text = raw.trim();
        try {
            Cursor cursor = new Cursor(text);
            Object value = cursor.readValue();
            cursor.skipSpace();
            if (!cursor.done()) {
                return fallback(raw);
            }
            return new ParseResult(false, flatten(value), raw);
        } catch (IllegalArgumentException e) {
            return fallback(raw);
        }
    }

    public static Map<String, String> parseRepr(String raw) {
        return parse(raw).fields();
    }

    private static ParseResult fallback(String raw) {
        return new ParseResult(true, Map.of("value", raw), raw);
    }

    private static Map<String, String> flatten(Object value) {
        if (value instanceof List<?> list) {
            Map<String, String> fields = new java.util.LinkedHashMap<>();
            for (int i = 0; i < list.size(); i++) {
                Object item = list.get(i);
                fields.put(Integer.toString(i), item == null ? "" : String.valueOf(item));
            }
            return Map.copyOf(fields);
        }
        return Map.of("value", value == null ? "" : String.valueOf(value));
    }

    private static final class Cursor {
        private final String text;
        private int index;

        private Cursor(String text) {
            this.text = text;
        }

        private Object readValue() {
            skipSpace();
            if (done()) {
                throw new IllegalArgumentException("empty");
            }
            char ch = text.charAt(index);
            if (ch == '(' || ch == '[') {
                return readSequence(ch == '(' ? ')' : ']');
            }
            if (ch == '\'' || ch == '"') {
                return readString(ch);
            }
            return readScalar();
        }

        private List<Object> readSequence(char closing) {
            index++;
            List<Object> items = new ArrayList<>();
            skipSpace();
            if (!done() && text.charAt(index) == closing) {
                index++;
                return items;
            }
            while (!done()) {
                items.add(readValue());
                skipSpace();
                if (done()) {
                    throw new IllegalArgumentException("unclosed");
                }
                char ch = text.charAt(index);
                if (ch == ',') {
                    index++;
                    skipSpace();
                    if (!done() && text.charAt(index) == closing) {
                        index++;
                        return items;
                    }
                    continue;
                }
                if (ch == closing) {
                    index++;
                    return items;
                }
                throw new IllegalArgumentException("expected comma");
            }
            throw new IllegalArgumentException("unclosed");
        }

        private String readString(char quote) {
            index++;
            StringBuilder out = new StringBuilder();
            while (!done()) {
                char ch = text.charAt(index++);
                if (ch == '\\') {
                    if (done()) {
                        throw new IllegalArgumentException("bad escape");
                    }
                    out.append(text.charAt(index++));
                    continue;
                }
                if (ch == quote) {
                    return out.toString();
                }
                out.append(ch);
            }
            throw new IllegalArgumentException("unclosed string");
        }

        private String readScalar() {
            int start = index;
            while (!done()) {
                char ch = text.charAt(index);
                if (ch == ',' || ch == ')' || ch == ']' || Character.isWhitespace(ch)) {
                    break;
                }
                if (!isScalarChar(ch)) {
                    throw new IllegalArgumentException("rejected scalar");
                }
                index++;
            }
            if (start == index) {
                throw new IllegalArgumentException("empty scalar");
            }
            return text.substring(start, index);
        }

        private static boolean isScalarChar(char ch) {
            return Character.isLetterOrDigit(ch) || ch == '_' || ch == '.' || ch == '-' || ch == '+';
        }

        private void skipSpace() {
            while (!done() && Character.isWhitespace(text.charAt(index))) {
                index++;
            }
        }

        private boolean done() {
            return index >= text.length();
        }
    }
}
