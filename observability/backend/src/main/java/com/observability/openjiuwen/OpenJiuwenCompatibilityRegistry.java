package com.observability.openjiuwen;

import com.observability.metrics.catalog.SemanticMappingRepository;
import org.springframework.stereotype.Component;
import java.util.Set;

/** Explicit current wire schemas, not a claim that all target B2 profiles already exist. */
@Component
public class OpenJiuwenCompatibilityRegistry {
    static final Set<String> SCHEMAS = Set.of("otlp-json-v1", "java-http-v1");
    static final Set<String> FLAVORS = Set.of("oj-python-highcode", "oj-java-develop");
    static final Set<String> LANGUAGES = Set.of("python", "java");
    private final SemanticMappingRepository profiles;
    public OpenJiuwenCompatibilityRegistry(SemanticMappingRepository profiles) { this.profiles = profiles; }

    public String rejection(String flavor, String language, String schema, String registeredProfile) {
        if (!SCHEMAS.contains(schema)) return "UNSUPPORTED_SOURCE_SCHEMA";
        if (flavor == null && language == null && "otlp-json-v1".equals(schema)) return null; // legacy wire only
        boolean python = "oj-python-highcode".equals(flavor) && "python".equals(language)
                && "otlp-json-v1".equals(schema);
        boolean java = "oj-java-develop".equals(flavor) && "java".equals(language);
        if ((!python && !java) || !"openjiuwen-v1".equals(registeredProfile)) {
            return "UNSUPPORTED_PRODUCER_COMBINATION";
        }
        profiles.require("openjiuwen-v1"); // never active(), which silently falls back
        return null;
    }

    public Set<String> aliases(String schema) {
        return "java-http-v1".equals(schema)
                ? Set.of("session.id", "openjiuwen.session.id", "conversation_id")
                : Set.of("session.id", "openjiuwen.session.id");
    }
}
