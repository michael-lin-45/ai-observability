package com.observability.ingest;

import com.observability.dto.OtlpMetricPayload.Attribute;
import com.observability.dto.OtlpMetricPayload.Value;
import java.util.*;

/**
 * Native Dify is a separate trust boundary. Never persist the producer's free-form
 * operation name, SQL, HTTP target, node inputs/outputs, or exception message.
 * Workflow ownership is still resolved by DifyNativeRunResolver after binding.
 */
public record DifySpanProjection(String operation, List<Attribute> attributes) {
    private static final Set<String> SQL = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "CONNECT",
            "COMMIT", "ROLLBACK", "BEGIN", "EXECUTE");
    private static final Set<String> REDIS = Set.of("GET", "SET", "DEL", "EXPIRE", "HGET", "HSET",
            "PUBLISH", "LPUSH", "RPUSH", "LPOP", "RPOP", "PING", "EVAL", "EVALSHA", "PIPELINE",
            "INCR", "DECR", "EXISTS", "SETEX", "TTL", "MGET", "MSET", "SUBSCRIBE", "UNSUBSCRIBE");
    private static final Set<String> HTTP = Set.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS");
    private static final Set<String> USAGE = Set.of("gen_ai.usage.input_tokens",
            "gen_ai.usage.output_tokens", "gen_ai.usage.total_tokens");
    private static final Set<String> KINDS = Set.of("LLM", "TASK", "RETRIEVER", "TOOL");
    private static final Set<String> MODEL_NODES = Set.of("llm", "agent", "question-classifier", "parameter-extractor");

    public static DifySpanProjection from(DifyNativeAdmission admission, String name, String kind,
                                          List<Attribute> raw) {
        List<Attribute> out = new ArrayList<>();
        Map<String, String> values = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (Attribute a : raw == null ? List.<Attribute>of() : raw) {
            if (a == null || a.getKey() == null) continue;
            String key = a.getKey();
            if (admission.retainAttribute(key)) out.add(a);
            if (!seen.add(key)) {
                values.remove(key);
                continue;
            }
            var v = a.getValue();
            if (v != null && !v.hasUnsupportedIdentity() && (v.hasExactStringValue() || v.getIntValue() != null))
                values.put(key, v.getStringValue());
        }
        String type = values.getOrDefault("node.type", "");
        boolean node = values.containsKey("node.id") && values.containsKey("node.execution_id") && !type.isBlank();
        boolean workflow = values.keySet().containsAll(DifyNativeAdmission.ROOT_FIELDS);
        if (workflow) {
            // A Celery message/conversation ID is not an application session.
            String user = unique(values, "gen_ai.user.id", "user.id");
            if (user != null && !user.isBlank() && user.length() <= 256)
                add(out, "user.id", IngestMaskingPolicy.stableUserToken(user));
            String session = values.get("session.id");
            if (session != null && session.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
                add(out, "session.id", session);
        }
        if (node) {
            String semantic = values.getOrDefault("gen_ai.span.kind", "");
            if (KINDS.contains(semantic)) add(out, "gen_ai.span.kind", semantic);
            if (MODEL_NODES.contains(type)) {
                for (String key : USAGE) {
                    String value = values.get(key);
                    if (value != null && value.matches("0|[1-9][0-9]{0,8}")) add(out, key, value);
                }
                String first = values.get("llm.first_token_time");
                if (first != null && first.matches("[1-9][0-9]{0,12}")) add(out, "llm.first_token_time", first);
                String model = values.get("gen_ai.request.model");
                if (model != null && model.matches("(?i)(?:gpt-[0-9.]+[o]?|o[134]|qwen[0-9.]*|deepseek|claude-[0-9.]+|gemini-[0-9.]+)(?:-(?:mini|nano|turbo|plus|max|flash|pro|chat|reasoner|sonnet|haiku|opus|[0-9]{1,4})){0,5}"))
                    add(out, "gen_ai.request.model", model);
            }
        }
        return new DifySpanProjection(operation(name, kind, values, node), List.copyOf(out));
    }

    private static String unique(Map<String, String> values, String a, String b) {
        String x = values.get(a), y = values.get(b);
        return x == null ? y : y == null || x.equals(y) ? x : null;
    }

    private static void add(List<Attribute> target, String key, String value) {
        Attribute a = new Attribute();
        a.setKey(key);
        Value v = new Value();
        v.setStringValue(value);
        a.setValue(v);
        target.add(a);
    }

    private static String verb(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        int end = raw.indexOf(' ');
        return raw.substring(0, Math.min(16, end < 0 ? raw.length() : end)).toUpperCase(Locale.ROOT);
    }

    private static String operation(String name, String kind, Map<String, String> v, boolean node) {
        if (node) return "Dify node execution";
        if ("PRODUCER".equals(kind)) return "Dify task publish";
        if ("CONSUMER".equals(kind)) return "Dify task consume";
        String db = v.getOrDefault("db.system", v.getOrDefault("db.system.name", ""));
        String op = verb(v.getOrDefault("db.operation", v.getOrDefault("db.operation.name", name)));
        if ("redis".equals(db)) return REDIS.contains(op) ? "Dify Redis " + op : "Dify Redis command";
        if (Set.of("postgresql", "mysql", "sqlite").contains(db))
            return SQL.contains(op) ? "Dify SQL " + op : "Dify SQL operation";
        String method = v.getOrDefault("http.request.method", v.getOrDefault("http.method", ""));
        if (HTTP.contains(method)) return "Dify HTTP " + method;
        return switch (kind) {
            case "SERVER" -> "Dify server request";
            case "CLIENT" -> "Dify client request";
            default -> "Dify internal operation";
        };
    }
}
