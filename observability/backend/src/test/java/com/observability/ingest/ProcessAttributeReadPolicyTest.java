package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A 轨出口剥离：通用 attributes 投影与 otel.events 事件出口都必须无条件剔除过程内容。
 */
class ProcessAttributeReadPolicyTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 剔除任意层级的过程保留键并保留普通属性() throws Exception {
        String raw = """
                {
                  "http.method": "POST",
                  "obs.process.payload": "{\\"record_id\\":\\"r1\\"}",
                  "obs.process.server.v1": "{}",
                  "nested": {"obs.process.data": "x", "keep": 1},
                  "list": [{"obs.process.row": "y", "keep": 2}]
                }
                """;

        JsonNode projected = mapper.readTree(ProcessAttributeReadPolicy.project(raw, mapper));

        assertThat(projected.has("http.method")).isTrue();
        assertThat(projected.has("obs.process.payload")).isFalse();
        assertThat(projected.has("obs.process.server.v1")).isFalse();
        assertThat(projected.path("nested").has("obs.process.data")).isFalse();
        assertThat(projected.path("nested").path("keep").asInt()).isEqualTo(1);
        assertThat(projected.path("list").get(0).has("obs.process.row")).isFalse();
        assertThat(projected.path("list").get(0).path("keep").asInt()).isEqualTo(2);
        assertThat(ProcessAttributeReadPolicy.project(raw, mapper)).doesNotContain("obs.process.");
    }

    @Test
    void otel_events_数组只保留非过程事件并清除事件属性中的过程键() throws Exception {
        String raw = """
                {
                  "otel.events": [
                    {"name": "obs.process.record.v1", "attributes": {"obs.process.payload": "x"}},
                    {"name": "exception", "attributes": {"exception.type": "E", "obs.process.leak": "z"}},
                    {"name": "obs.process.mirror.v1"}
                  ]
                }
                """;

        JsonNode projected = mapper.readTree(ProcessAttributeReadPolicy.project(raw, mapper));
        JsonNode events = projected.path("otel.events");

        assertThat(events.isArray()).isTrue();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).path("name").asText()).isEqualTo("exception");
        assertThat(events.get(0).path("attributes").has("obs.process.leak")).isFalse();
        assertThat(events.get(0).path("attributes").path("exception.type").asText()).isEqualTo("E");
    }

    @Test
    void otel_events_字符串化数组同样过滤() throws Exception {
        String eventsJson = "[{\"name\":\"obs.process.record.v1\"},{\"name\":\"exception\",\"attributes\":{}}]";
        String raw = mapper.writeValueAsString(java.util.Map.of("otel.events", eventsJson));

        JsonNode projected = mapper.readTree(ProcessAttributeReadPolicy.project(raw, mapper));
        JsonNode events = projected.path("otel.events");

        assertThat(events.isArray()).isTrue();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).path("name").asText()).isEqualTo("exception");
    }

    @Test
    void otel_events_容器损坏时整键剔除() throws Exception {
        java.util.Map<String, Object> attrs = new java.util.HashMap<>();
        attrs.put("otel.events", "{broken");
        attrs.put("keep", 1);
        String raw = mapper.writeValueAsString(attrs);

        JsonNode projected = mapper.readTree(ProcessAttributeReadPolicy.project(raw, mapper));

        assertThat(projected.has("otel.events")).isFalse();
        assertThat(projected.path("keep").asInt()).isEqualTo(1);
    }

    @Test
    void 非法JSON返回空对象且不保留原文() {
        assertThat(ProcessAttributeReadPolicy.project("{not-json", mapper)).isEqualTo("{}");
        assertThat(ProcessAttributeReadPolicy.project("[1,2,3]", mapper)).isEqualTo("{}");
        assertThat(ProcessAttributeReadPolicy.project("", mapper)).isEmpty();
        assertThat(ProcessAttributeReadPolicy.project(null, mapper)).isNull();
    }

    @Test
    void 事件名与保留键判定使用闭集前缀() {
        assertThat(ProcessAttributeReadPolicy.isProcessKey("obs.process.payload")).isTrue();
        assertThat(ProcessAttributeReadPolicy.isProcessKey("obs.process")).isFalse();
        assertThat(ProcessAttributeReadPolicy.isProcessEventName("obs.process.record.v1")).isTrue();
        assertThat(ProcessAttributeReadPolicy.isProcessEventName("exception")).isFalse();
    }
}
