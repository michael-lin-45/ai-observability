package com.observability.display;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Restricted cockpit card expression: catalog IDs, P50/P95/P99, + - * /, WINDOW_SECONDS. */
public final class DisplayFormula {

    private static final Pattern METRIC_ID = Pattern.compile("[A-Z]{2,8}-\\d{3}");
    private static final Pattern ALIAS = Pattern.compile("COCKPIT\\.[A-Z][A-Z0-9_]*");
    public static final String WINDOW_SECONDS = "WINDOW_SECONDS";
    public static final String BUSINESS_COMPLETION = "COCKPIT.BUSINESS_COMPLETION";

    private DisplayFormula() {}

    public record Sample(Double value, Double p50, Double p95, Double p99) {
        public static Sample value(double value) {
            return new Sample(value, null, null, null);
        }

        public static Sample percentiles(double p50, double p95, double p99) {
            return new Sample(p95, p50, p95, p99);
        }
    }

    public record Result(double value, Set<String> metricIds) {
        public Result {
            metricIds = Set.copyOf(metricIds);
        }
    }

    public static Set<String> metricIds(String expression) {
        Parser parser = new Parser(expression, Map.of(), 0, true);
        parser.parseExpression();
        parser.expectEnd();
        return parser.ids;
    }

    public static Result evaluate(String expression, Map<String, Sample> samples, long windowSeconds) {
        Parser parser = new Parser(expression, samples == null ? Map.of() : samples, windowSeconds, false);
        double value = parser.parseExpression();
        parser.expectEnd();
        return new Result(value, parser.ids);
    }

    private static final class Parser {
        private final String src;
        private final Map<String, Sample> samples;
        private final long windowSeconds;
        private final boolean collectOnly;
        private final LinkedHashSet<String> ids = new LinkedHashSet<>();
        private int i;

        Parser(String expression, Map<String, Sample> samples, long windowSeconds, boolean collectOnly) {
            if (expression == null || expression.isBlank()) {
                throw new IllegalArgumentException("empty formula");
            }
            this.src = expression.trim();
            this.samples = samples;
            this.windowSeconds = windowSeconds;
            this.collectOnly = collectOnly;
        }

        double parseExpression() {
            double left = parseTerm();
            while (true) {
                skipWs();
                if (peek('+')) {
                    i++;
                    left += parseTerm();
                } else if (peek('-')) {
                    i++;
                    left -= parseTerm();
                } else {
                    return left;
                }
            }
        }

        private double parseTerm() {
            double left = parseUnary();
            while (true) {
                skipWs();
                if (peek('*')) {
                    i++;
                    left *= parseUnary();
                } else if (peek('/')) {
                    i++;
                    double right = parseUnary();
                    if (!collectOnly && right == 0.0) {
                        throw new IllegalArgumentException("division by zero");
                    }
                    left = collectOnly ? left : left / right;
                } else {
                    return left;
                }
            }
        }

        private double parseUnary() {
            skipWs();
            if (peek('-')) {
                i++;
                return -parseUnary();
            }
            return parsePrimary();
        }

        private double parsePrimary() {
            skipWs();
            if (peek('(')) {
                i++;
                double inner = parseExpression();
                skipWs();
                if (!peek(')')) {
                    throw new IllegalArgumentException("missing )");
                }
                i++;
                return inner;
            }
            if (Character.isDigit(peekChar()) || peekChar() == '.') {
                return parseNumber();
            }
            String ident = parseIdent();
            skipWs();
            if (peek('(')) {
                if (!Set.of("P50", "P95", "P99").contains(ident)) {
                    throw new IllegalArgumentException("unknown function: " + ident);
                }
                i++;
                String metricId = parseIdent();
                skipWs();
                if (!peek(')')) {
                    throw new IllegalArgumentException("missing ) after percentile");
                }
                i++;
                requireMetric(metricId);
                ids.add(metricId);
                if (collectOnly) {
                    return 0;
                }
                Sample sample = samples.get(metricId);
                if (sample == null) {
                    throw new IllegalArgumentException("missing sample: " + metricId);
                }
                return switch (ident) {
                    case "P50" -> requireFinite(sample.p50(), ident);
                    case "P95" -> requireFinite(sample.p95(), ident);
                    case "P99" -> requireFinite(sample.p99(), ident);
                    default -> throw new IllegalArgumentException("unknown function: " + ident);
                };
            }
            if (WINDOW_SECONDS.equals(ident)) {
                return collectOnly ? 0 : windowSeconds;
            }
            requireMetric(ident);
            ids.add(ident);
            if (collectOnly) {
                return 0;
            }
            Sample sample = samples.get(ident);
            if (sample == null || sample.value() == null || !Double.isFinite(sample.value())) {
                throw new IllegalArgumentException("missing sample: " + ident);
            }
            return sample.value();
        }

        private void requireMetric(String ident) {
            if (WINDOW_SECONDS.equals(ident)) {
                return;
            }
            if (!METRIC_ID.matcher(ident).matches() && !ALIAS.matcher(ident).matches()) {
                throw new IllegalArgumentException("unknown identifier: " + ident);
            }
        }

        private static double requireFinite(Double value, String label) {
            if (value == null || !Double.isFinite(value)) {
                throw new IllegalArgumentException("missing " + label);
            }
            return value;
        }

        private String parseIdent() {
            skipWs();
            int start = i;
            while (i < src.length()) {
                char c = src.charAt(i);
                if (Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '-') {
                    i++;
                } else {
                    break;
                }
            }
            if (start == i) {
                throw new IllegalArgumentException("expected identifier");
            }
            return src.substring(start, i).toUpperCase(Locale.ROOT);
        }

        private double parseNumber() {
            int start = i;
            while (i < src.length() && (Character.isDigit(src.charAt(i)) || src.charAt(i) == '.')) {
                i++;
            }
            try {
                return Double.parseDouble(src.substring(start, i));
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("bad number");
            }
        }

        private void skipWs() {
            while (i < src.length() && Character.isWhitespace(src.charAt(i))) {
                i++;
            }
        }

        private boolean peek(char c) {
            return i < src.length() && src.charAt(i) == c;
        }

        private char peekChar() {
            return i < src.length() ? src.charAt(i) : '\0';
        }

        void expectEnd() {
            skipWs();
            if (i != src.length()) {
                throw new IllegalArgumentException("unexpected trailing input");
            }
        }
    }
}
