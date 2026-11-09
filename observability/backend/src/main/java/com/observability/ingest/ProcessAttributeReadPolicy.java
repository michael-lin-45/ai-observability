package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

/**
 * 过程内容通用出口剥离策略（A 轨）。
 *
 * <p>推理过程原文（{@code obs.process.*} 根键与 {@code obs.process.record.v1} 事件）
 * 只允许经 typed Reader 的授权、到期与批量约束后输出。本策略在通用 attributes 投影、
 * {@code otel.events} 事件出口之前无条件剔除这些内容，只保留非过程事件。</p>
 *
 * <p>无开关：即使过程采集关闭，已存过程内容也必须从通用出口剥离。</p>
 */
public final class ProcessAttributeReadPolicy {

    /** 过程保留键命名空间。任意层级出现即剔除。 */
    public static final String PROCESS_PREFIX = "obs.process.";

    /** OTLP 事件数组所在的保留键。 */
    public static final String OTEL_EVENTS = "otel.events";

    /** 过程记录事件名。 */
    public static final String PROCESS_RECORD_EVENT = "obs.process.record.v1";

    private ProcessAttributeReadPolicy() {
    }

    /**
     * 对原始 attributes JSON 做深度投影，返回新的 JSON 字符串。
     * 空输入原样返回；不可解析的 JSON 返回 {@code {}}（与既有解析失败口径一致，不泄露原文）。
     */
    public static String project(String rawJson, ObjectMapper mapper) {
        if (rawJson == null || rawJson.isBlank()) {
            return rawJson;
        }
        try {
            JsonNode root = mapper.readTree(rawJson);
            if (root == null || !root.isObject()) {
                return "{}";
            }
            return mapper.writeValueAsString(projectTree(root, mapper));
        } catch (Exception e) {
            return "{}";
        }
    }

    /** 返回深度拷贝并已剥离过程内容的属性树。 */
    public static JsonNode projectTree(JsonNode root, ObjectMapper mapper) {
        JsonNode copy = root.deepCopy();
        stripProcess(copy, mapper);
        return copy;
    }

    private static void stripProcess(JsonNode node, ObjectMapper mapper) {
        if (node instanceof ObjectNode obj) {
            List<String> names = new ArrayList<>();
            obj.fieldNames().forEachRemaining(names::add);
            for (String name : names) {
                if (isProcessKey(name)) {
                    obj.remove(name);
                    continue;
                }
                JsonNode child = obj.get(name);
                if (OTEL_EVENTS.equals(name)) {
                    JsonNode filtered = filterEvents(child, mapper);
                    if (filtered == null) {
                        obj.remove(name);
                    } else {
                        obj.set(name, filtered);
                    }
                    continue;
                }
                stripProcess(child, mapper);
            }
        } else if (node instanceof ArrayNode array) {
            for (JsonNode item : array) {
                stripProcess(item, mapper);
            }
        }
    }

    /** 事件容器可能是数组，也可能是被字符串化的 JSON 数组；损坏的容器整体剔除。 */
    private static JsonNode filterEvents(JsonNode node, ObjectMapper mapper) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isArray()) {
            return filterEventArray(node, mapper);
        }
        if (node.isTextual()) {
            String text = node.asText();
            if (text == null || text.isBlank()) {
                return node;
            }
            try {
                JsonNode inner = mapper.readTree(text);
                if (inner != null && inner.isArray()) {
                    return filterEventArray(inner, mapper);
                }
            } catch (Exception e) {
                return null;
            }
            return null;
        }
        return null;
    }

    private static ArrayNode filterEventArray(JsonNode events, ObjectMapper mapper) {
        ArrayNode out = mapper.createArrayNode();
        for (JsonNode event : events) {
            String name = event.path("name").asText("");
            if (isProcessEventName(name)) {
                continue;
            }
            JsonNode copy = event.deepCopy();
            // 非过程事件的 attributes 中若混入过程保留键，也在此清除。
            stripProcess(copy, mapper);
            out.add(copy);
        }
        return out;
    }

    public static boolean isProcessKey(String key) {
        return key != null && key.startsWith(PROCESS_PREFIX);
    }

    public static boolean isProcessEventName(String name) {
        return name != null && name.startsWith(PROCESS_PREFIX);
    }
}
