package com.observability.metrics;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Mutate only identity attributes on the decoded original SDK samples (design 86). */
final class WireResourceIdentity {
    private WireResourceIdentity() {}

    static void replace(ObjectNode wire, String key, String value) {
        int updated = 0;
        for (var resource : wire.path("resourceMetrics")) {
            for (var attribute : resource.path("resource").path("attributes")) {
                if (key.equals(attribute.path("key").asText())) {
                    ((ObjectNode) attribute.path("value")).put("stringValue", value);
                    updated++;
                }
            }
        }
        assertThat(updated).as("original wire contains %s", key).isPositive();
    }

    static void keepOnlyUnregisteredService(ObjectNode wire) {
        replace(wire, "service.name", "unregistered-service");
        var identities = Set.of("producer.id", "system_key", "obs.system.key", "system_code");
        for (var resource : wire.path("resourceMetrics")) {
            var attributes = (ArrayNode) resource.path("resource").path("attributes");
            for (int i = attributes.size() - 1; i >= 0; i--) {
                if (identities.contains(attributes.get(i).path("key").asText())) attributes.remove(i);
            }
        }
    }
}
