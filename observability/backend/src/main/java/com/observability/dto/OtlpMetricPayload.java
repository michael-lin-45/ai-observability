package com.observability.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;

/**
 * OTLP Metrics JSON Payload
 *
 * 标准 OTLP JSON 格式:
 * <pre>{@code
 * {
 *   "resourceMetrics": [{
 *     "resource": { "attributes": [...] },
 *     "scopeMetrics": [{
 *       "scope": { "name": "...", "version": "..." },
 *       "metrics": [{
 *         "name": "agent.intent.recognized",
 *         "description": "...",
 *         "unit": "1",
 *         "histogram": { "dataPoints": [{ "attributes": [...], "count": "10", ... }] }
 *         // 或 "sum": {...}, "gauge": {...}
 *       }]
 *     }]
 *   }]
 * }
 * }</pre>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OtlpMetricPayload {

    @JsonProperty("resourceMetrics")
    private List<ResourceMetric> resourceMetrics;

    public List<ResourceMetric> getResourceMetrics() { return resourceMetrics; }
    public void setResourceMetrics(List<ResourceMetric> resourceMetrics) { this.resourceMetrics = resourceMetrics; }

    // ── ResourceMetric ──

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ResourceMetric {
        private Resource resource;
        @JsonProperty("scopeMetrics")
        private List<ScopeMetric> scopeMetrics;

        public Resource getResource() { return resource; }
        public void setResource(Resource resource) { this.resource = resource; }
        public List<ScopeMetric> getScopeMetrics() { return scopeMetrics; }
        public void setScopeMetrics(List<ScopeMetric> scopeMetrics) { this.scopeMetrics = scopeMetrics; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Resource {
        private List<Attribute> attributes;
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        private long droppedAttributesCount;
        public long getDroppedAttributesCount() { return droppedAttributesCount; }
        public void setDroppedAttributesCount(long count) { this.droppedAttributesCount = count; }
        public List<Attribute> getAttributes() { return attributes; }
        public void setAttributes(List<Attribute> attributes) { this.attributes = attributes; }

        public String getServiceName() {
            if (attributes == null) return "unknown";
            return attributes.stream()
                    .filter(a -> a != null && "service.name".equals(a.key))
                    .map(a -> a.value != null ? a.value.getStringValue() : null)
                    .filter(java.util.Objects::nonNull)
                    .findFirst().orElse("unknown");
        }

        public Map<String, String> attributeMap() {
            if (attributes == null || attributes.isEmpty()) {
                return Map.of();
            }
            java.util.LinkedHashMap<String, String> map = new java.util.LinkedHashMap<>();
            for (Attribute attribute : attributes) {
                if (attribute == null || attribute.key == null || attribute.value == null) {
                    continue;
                }
                String value = attribute.value.getStringValue();
                if (value != null) {
                    map.put(attribute.key, value);
                }
            }
            return Map.copyOf(map);
        }
    }

    // ── ScopeMetric ──

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ScopeMetric {
        private Scope scope;
        private List<Metric> metrics;

        public Scope getScope() { return scope; }
        public void setScope(Scope scope) { this.scope = scope; }
        public List<Metric> getMetrics() { return metrics; }
        public void setMetrics(List<Metric> metrics) { this.metrics = metrics; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Scope {
        private String name;
        private String version;
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        private List<Attribute> attributes;
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        private long droppedAttributesCount;
        public List<Attribute> getAttributes() { return attributes; }
        public void setAttributes(List<Attribute> attributes) { this.attributes = attributes; }
        public long getDroppedAttributesCount() { return droppedAttributesCount; }
        public void setDroppedAttributesCount(long count) { this.droppedAttributesCount = count; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
    }

    // ── Metric ──

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Metric {
        private String name;
        private String description;
        private String unit;
        private Histogram histogram;
        private Sum sum;
        private Gauge gauge;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getUnit() { return unit; }
        public void setUnit(String unit) { this.unit = unit; }
        public Histogram getHistogram() { return histogram; }
        public void setHistogram(Histogram histogram) { this.histogram = histogram; }
        public Sum getSum() { return sum; }
        public void setSum(Sum sum) { this.sum = sum; }
        public Gauge getGauge() { return gauge; }
        public void setGauge(Gauge gauge) { this.gauge = gauge; }

        /** 返回第一个 dataPoint 的 attributes 解析为 tag-string */
        public String extractTags() {
            List<Attribute> attrs = null;
            if (histogram != null && histogram.dataPoints != null && !histogram.dataPoints.isEmpty()) {
                attrs = histogram.dataPoints.get(0).attributes;
            } else if (sum != null && sum.dataPoints != null && !sum.dataPoints.isEmpty()) {
                attrs = sum.dataPoints.get(0).attributes;
            } else if (gauge != null && gauge.dataPoints != null && !gauge.dataPoints.isEmpty()) {
                attrs = gauge.dataPoints.get(0).attributes;
            }
            if (attrs == null) return "{}";
            StringBuilder sb = new StringBuilder("{");
            for (int i = 0; i < attrs.size(); i++) {
                if (i > 0) sb.append(",");
                sb.append("\"").append(attrs.get(i).key).append("\":\"")
                  .append(attrs.get(i).value != null ? attrs.get(i).value.getStringValue() : "").append("\"");
            }
            sb.append("}");
            return sb.toString();
        }
    }

    // ── Histogram ──

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Histogram {
        @JsonProperty("dataPoints")
        private List<HistogramDataPoint> dataPoints;
        private String aggregationTemporality;

        public List<HistogramDataPoint> getDataPoints() { return dataPoints; }
        public void setDataPoints(List<HistogramDataPoint> dataPoints) { this.dataPoints = dataPoints; }
        public String getAggregationTemporality() { return aggregationTemporality; }
        public void setAggregationTemporality(String aggregationTemporality) { this.aggregationTemporality = aggregationTemporality; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class HistogramDataPoint {
        private List<Attribute> attributes;
        private String startTimeUnixNano;
        private String timeUnixNano;
        private String count;
        private double sum;
        @JsonProperty("bucketCounts")
        private List<Long> bucketCounts;
        @JsonProperty("explicitBounds")
        private List<Double> explicitBounds;
        private Double min;
        private Double max;

        public List<Attribute> getAttributes() { return attributes; }
        public void setAttributes(List<Attribute> attributes) { this.attributes = attributes; }
        public String getStartTimeUnixNano() { return startTimeUnixNano; }
        public void setStartTimeUnixNano(String startTimeUnixNano) { this.startTimeUnixNano = startTimeUnixNano; }
        public String getTimeUnixNano() { return timeUnixNano; }
        public void setTimeUnixNano(String timeUnixNano) { this.timeUnixNano = timeUnixNano; }
        public String getCount() { return count; }
        public void setCount(String count) { this.count = count; }
        public double getSum() { return sum; }
        public void setSum(double sum) { this.sum = sum; }
        public List<Long> getBucketCounts() { return bucketCounts; }
        public void setBucketCounts(List<Long> bucketCounts) { this.bucketCounts = bucketCounts; }
        public List<Double> getExplicitBounds() { return explicitBounds; }
        public void setExplicitBounds(List<Double> explicitBounds) { this.explicitBounds = explicitBounds; }
        public Double getMin() { return min; }
        public void setMin(Double min) { this.min = min; }
        public Double getMax() { return max; }
        public void setMax(Double max) { this.max = max; }
    }

    // ── Sum ──

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Sum {
        @JsonProperty("dataPoints")
        private List<SumDataPoint> dataPoints;
        private String aggregationTemporality;
        @JsonProperty("isMonotonic")
        private boolean monotonic;

        public List<SumDataPoint> getDataPoints() { return dataPoints; }
        public void setDataPoints(List<SumDataPoint> dataPoints) { this.dataPoints = dataPoints; }
        public String getAggregationTemporality() { return aggregationTemporality; }
        public void setAggregationTemporality(String aggregationTemporality) { this.aggregationTemporality = aggregationTemporality; }
        @JsonProperty("isMonotonic")
        public boolean isMonotonic() { return monotonic; }
        @JsonProperty("isMonotonic")
        public void setMonotonic(boolean monotonic) { this.monotonic = monotonic; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @com.fasterxml.jackson.annotation.JsonPropertyOrder({"attributes","startTimeUnixNano","timeUnixNano","valueAsDouble","asDouble","asInt"})
    public static class SumDataPoint {
        private List<Attribute> attributes;
        private String startTimeUnixNano;
        private String timeUnixNano;
        @JsonIgnore private Object asDouble;
        @JsonIgnore private Object asInt;
        @com.fasterxml.jackson.annotation.JsonSetter("asDouble")
        public void readAsDouble(Object value) { asDouble = value; }
        @com.fasterxml.jackson.annotation.JsonSetter("asInt")
        public void readAsInt(Object value) { asInt = value; }
        @com.fasterxml.jackson.annotation.JsonGetter("asDouble")
        public Double projectedAsDouble() { return legacyDouble(asDouble); }
        @com.fasterxml.jackson.annotation.JsonGetter("asInt")
        public Object projectedAsInt() { return asInt instanceof RawNumber raw ? raw.legacyProjection() : asInt instanceof java.math.BigDecimal number ? number.doubleValue() : asInt; }
        public double requireOtlpNumberValue() { return requireNumber(asInt, asDouble); }

        public List<Attribute> getAttributes() { return attributes; }
        public void setAttributes(List<Attribute> attributes) { this.attributes = attributes; }
        public String getStartTimeUnixNano() { return startTimeUnixNano; }
        public void setStartTimeUnixNano(String startTimeUnixNano) { this.startTimeUnixNano = startTimeUnixNano; }
        public String getTimeUnixNano() { return timeUnixNano; }
        public void setTimeUnixNano(String timeUnixNano) { this.timeUnixNano = timeUnixNano; }

        /** Strict native LongCounter only; legacy conversion below deliberately stays unchanged. */
        public double requireNativeLongCounterValue() {
            if (asDouble != null || asInt == null) throw new IllegalArgumentException("NATIVE_TOOL_COUNTER_ONEOF_REQUIRED");
            String text;
            if (asInt instanceof RawNumber raw && raw.integerToken()) text = raw.lexeme();
            else if (asInt instanceof String string) text = string;
            else if (asInt instanceof Byte || asInt instanceof Short || asInt instanceof Integer
                    || asInt instanceof Long || asInt instanceof java.math.BigInteger) text = asInt.toString();
            else throw new IllegalArgumentException("NATIVE_TOOL_COUNTER_INTEGER_REQUIRED");
            if (!text.matches("0|[1-9][0-9]{0,15}")) throw new IllegalArgumentException("NATIVE_TOOL_COUNTER_INTEGER_REQUIRED");
            java.math.BigInteger value = new java.math.BigInteger(text);
            if (value.compareTo(java.math.BigInteger.valueOf(9_007_199_254_740_991L)) > 0)
                throw new IllegalArgumentException("NATIVE_TOOL_COUNTER_RANGE_INVALID");
            return value.longValueExact();
        }

        public double getValueAsDouble() {
            if (asDouble != null) { Double projected = legacyDouble(asDouble); return projected == null ? 0d : projected; }
            if (asInt instanceof RawNumber raw) return legacyDouble(raw);
            if (asInt instanceof Number n) return n.doubleValue();
            if (asInt instanceof String s) {
                try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 0; }
            }
            return 0;
        }
    }

    // ── Gauge ──

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Gauge {
        @JsonProperty("dataPoints")
        private List<GaugeDataPoint> dataPoints;

        public List<GaugeDataPoint> getDataPoints() { return dataPoints; }
        public void setDataPoints(List<GaugeDataPoint> dataPoints) { this.dataPoints = dataPoints; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @com.fasterxml.jackson.annotation.JsonPropertyOrder({"attributes","startTimeUnixNano","timeUnixNano","valueAsDouble","asDouble","asInt"})
    public static class GaugeDataPoint {
        private List<Attribute> attributes;
        private String startTimeUnixNano;
        private String timeUnixNano;
        @JsonIgnore private Object asDouble;
        @JsonIgnore private Object asInt;
        @com.fasterxml.jackson.annotation.JsonSetter("asDouble")
        public void readAsDouble(Object value) { asDouble = value; }
        @com.fasterxml.jackson.annotation.JsonSetter("asInt")
        public void readAsInt(Object value) { asInt = value; }
        @com.fasterxml.jackson.annotation.JsonGetter("asDouble")
        public Double projectedAsDouble() { return legacyDouble(asDouble); }
        @com.fasterxml.jackson.annotation.JsonGetter("asInt")
        public Object projectedAsInt() { return asInt instanceof RawNumber raw ? raw.legacyProjection() : asInt instanceof java.math.BigDecimal number ? number.doubleValue() : asInt; }
        public double requireOtlpNumberValue() { return requireNumber(asInt, asDouble); }

        public List<Attribute> getAttributes() { return attributes; }
        public void setAttributes(List<Attribute> attributes) { this.attributes = attributes; }
        public String getStartTimeUnixNano() { return startTimeUnixNano; }
        public void setStartTimeUnixNano(String startTimeUnixNano) { this.startTimeUnixNano = startTimeUnixNano; }
        public String getTimeUnixNano() { return timeUnixNano; }
        public void setTimeUnixNano(String timeUnixNano) { this.timeUnixNano = timeUnixNano; }

        public double getValueAsDouble() {
            if (asDouble != null) { Double projected = legacyDouble(asDouble); return projected == null ? 0d : projected; }
            if (asInt instanceof RawNumber raw) return legacyDouble(raw);
            if (asInt instanceof Number n) return n.doubleValue();
            if (asInt instanceof String s) {
                try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 0; }
            }
            return 0;
        }
    }

    /** Only the raw-bytes reader creates this type; ordinary JSON objects bind as Maps and are rejected. */
    public record RawNumber(String lexeme, boolean integerToken) {
        @com.fasterxml.jackson.annotation.JsonValue
        public Number legacyProjection() {
            return integerToken ? new java.math.BigInteger(lexeme) : Double.valueOf(lexeme);
        }
        @Override public String toString() { return "[OTLP_NUMBER]"; }
    }

    /** Invalid point values are rejected by the parser, never by whole-batch DTO binding. */
    public static final class InvalidNumber extends IllegalArgumentException {
        private final String reason;
        private InvalidNumber(String reason) { super(reason); this.reason = reason; }
        public String reason() { return reason; }
    }

    private static InvalidNumber invalidNumber() { return new InvalidNumber("INVALID_METRIC_NUMBER"); }

    private static Double legacyDouble(Object raw) {
        try {
            if (raw instanceof RawNumber number) return number.legacyProjection().doubleValue();
            if (raw instanceof Number number) return number.doubleValue();
            if (raw instanceof String text) return Double.valueOf(text);
        } catch (NumberFormatException ignored) { }
        return null;
    }

    private static double requireNumber(Object integer, Object floating) {
        if ((integer == null) == (floating == null)) throw invalidNumber();
        Object raw = integer == null ? floating : integer;
        if (!(raw instanceof Number) && !(raw instanceof String) && !(raw instanceof RawNumber)) throw invalidNumber();
        String text = raw instanceof RawNumber number ? number.lexeme() : raw.toString();
        // Bound exponent/decimal parsing without echoing untrusted raw values in an exception.
        if (text.length() > 128 || !text.matches("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?"))
            throw invalidNumber();
        try {
            if (integer != null) {
                long value = new java.math.BigDecimal(text).longValueExact();
                double projected = (double)value;
                // Signed64 is a valid source type. Reject only unsupported storage precision, not a native range cap.
                if (!new java.math.BigDecimal(projected).toBigIntegerExact().equals(java.math.BigInteger.valueOf(value)))
                    throw new InvalidNumber("METRIC_NUMBER_STORAGE_PRECISION_UNSUPPORTED");
                return value == 0 ? Math.copySign(0d, legacyDouble(raw)) : projected;
            }
            double value = Double.parseDouble(text);
            if (!Double.isFinite(value)) throw invalidNumber();
            if (value == 0d && new java.math.BigDecimal(text).signum() != 0)
                throw new InvalidNumber("METRIC_NUMBER_STORAGE_PRECISION_UNSUPPORTED");
            return value == 0d ? Math.copySign(0d, legacyDouble(raw)) : value;
        } catch (NumberFormatException | ArithmeticException invalid) {
            throw invalidNumber();
        }
    }

    // ── Attribute ──

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Attribute {
        private String key;
        private Value value;

        public String getKey() { return key; }
        public void setKey(String key) { this.key = key; }
        public Value getValue() { return value; }
        public void setValue(Value value) { this.value = value; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Value {
        private String stringValue;
        @JsonIgnore private boolean stringValueWasText;
        private Long intValue;
        private Double doubleValue;
        private Boolean boolValue;
        private String bytesValue;
        @JsonIgnore
        private com.fasterxml.jackson.databind.JsonNode structuredValue;
        // Unknown future members retain presence only. Known composites are values, never identities.
        @JsonIgnore
        private boolean unsupportedIdentity;

        @JsonAnySetter
        public void unsupportedField(String name, Object ignoredValue) {
            unsupportedIdentity = true;
        }

        @JsonIgnore
        public boolean hasUnsupportedIdentity() {
            int scalarMembers = (stringValue != null ? 1 : 0) + (intValue != null ? 1 : 0)
                    + (doubleValue != null ? 1 : 0) + (boolValue != null ? 1 : 0);
            return unsupportedIdentity || structuredValue != null || bytesValue != null || scalarMembers > 1;
        }

        public String getStringValue() {
            if (stringValue != null) return stringValue;
            if (intValue != null) return String.valueOf(intValue);
            if (doubleValue != null) return String.valueOf(doubleValue);
            if (boolValue != null) return String.valueOf(boolValue);
            if (structuredValue != null) return structuredValue.toString();
            if (bytesValue != null) return bytesValue;
            return null;
        }

        @JsonIgnore
        public com.fasterxml.jackson.databind.JsonNode getStructuredValue() { return structuredValue; }

        @JsonProperty("arrayValue")
        public void setArrayValue(com.fasterxml.jackson.databind.JsonNode value) {
            structuredValue = projectComposite("arrayValue", value, 0);
        }
        @JsonProperty("kvlistValue")
        public void setKvlistValue(com.fasterxml.jackson.databind.JsonNode value) {
            structuredValue = projectComposite("kvlistValue", value, 0);
        }
        @JsonProperty("bytesValue")
        public void setBytesValue(String value) { bytesValue = value; }

        private static com.fasterxml.jackson.databind.JsonNode projectComposite(String kind,
                com.fasterxml.jackson.databind.JsonNode value, int depth) {
            if (depth > 64 || value == null || !value.isObject()
                    || (value.has("values") && !value.path("values").isArray()))
                throw new IllegalArgumentException("INVALID_OTLP_ANY_VALUE");
            var factory = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance;
            if ("arrayValue".equals(kind)) {
                var array = factory.arrayNode();
                for (var item : value.path("values")) array.add(projectValue(item, depth+1));
                return array;
            }
            var object = factory.objectNode();
            for (var item : value.path("values")) {
                if (!item.isObject() || !item.path("key").isTextual())
                    throw new IllegalArgumentException("INVALID_OTLP_ANY_VALUE");
                object.set(item.path("key").asText(), projectValue(item.path("value"), depth+1));
            }
            return object;
        }

        private static com.fasterxml.jackson.databind.JsonNode projectValue(
                com.fasterxml.jackson.databind.JsonNode value, int depth) {
            if (depth > 64 || !value.isObject()) throw new IllegalArgumentException("INVALID_OTLP_ANY_VALUE");
            if (value.has("arrayValue")) return projectComposite("arrayValue", value.get("arrayValue"), depth);
            if (value.has("kvlistValue")) return projectComposite("kvlistValue", value.get("kvlistValue"), depth);
            var factory = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance;
            if (value.has("stringValue")) return value.get("stringValue").deepCopy();
            if (value.has("intValue")) return factory.textNode(value.get("intValue").asText());
            if (value.has("doubleValue")) return value.get("doubleValue").deepCopy();
            if (value.has("boolValue")) return value.get("boolValue").deepCopy();
            if (value.has("bytesValue")) return value.get("bytesValue").deepCopy();
            return factory.nullNode();
        }

        /** Preserve the public Java setter while tracking raw JSON type for strict native identities. */
        public void setStringValue(String stringValue) { this.stringValue = stringValue; this.stringValueWasText = stringValue != null; }
        @com.fasterxml.jackson.annotation.JsonSetter("stringValue")
        public void readStringValue(Object raw) {
            if (raw != null && !(raw instanceof String || raw instanceof Number || raw instanceof Boolean))
                throw new IllegalArgumentException("INVALID_OTLP_STRING_VALUE");
            this.stringValueWasText = raw instanceof String;
            this.stringValue = raw == null ? null : String.valueOf(raw);
        }
        @JsonIgnore
        public boolean hasExactStringValue() {
            return stringValueWasText && stringValue != null && intValue == null && doubleValue == null && boolValue == null
                    && bytesValue == null && structuredValue == null && !unsupportedIdentity;
        }
        public Long getIntValue() { return intValue; }
        public void setIntValue(Long intValue) { this.intValue = intValue; }
        public Double getDoubleValue() { return doubleValue; }
        public void setDoubleValue(Double doubleValue) { this.doubleValue = doubleValue; }
        public Boolean getBoolValue() { return boolValue; }
        public void setBoolValue(Boolean boolValue) { this.boolValue = boolValue; }
    }

    // ── Helpers ──

    /** 获取此 payload 中所有 metric 的服务名 */
    public String extractServiceName() {
        if (resourceMetrics != null && !resourceMetrics.isEmpty()) {
            return resourceMetrics.get(0).getResource() != null
                    ? resourceMetrics.get(0).getResource().getServiceName() : "unknown";
        }
        return "unknown";
    }
}
