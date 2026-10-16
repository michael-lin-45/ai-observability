package com.observability.openjiuwen;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.util.List;

/** Optional explicit single-source assembly; absence keeps the unified multi-source platform mode. */
@Component
public final class OpenJiuwenSourceAssemblyGuard {
    public OpenJiuwenSourceAssemblyGuard(OpenJiuwenCompatibilityRegistry registry, Environment environment) {
        String prefix = "observability.openjiuwen.source.";
        String flavor = environment.getProperty(prefix + "flavor", "").trim();
        String language = environment.getProperty(prefix + "language", "").trim();
        String schema = environment.getProperty(prefix + "schema", "").trim();
        String profile = environment.getProperty(prefix + "profile", "").trim();
        var fields = List.of(flavor, language, schema, profile);
        if (fields.stream().allMatch(String::isEmpty)) return;
        if (fields.stream().anyMatch(String::isEmpty)) throw new IllegalStateException("SOURCE_ASSEMBLY_INCOMPLETE");
        if (flavor.equals("oj-java-finance")) throw new IllegalStateException("CHANNEL_NOT_BUILT: FINANCE_SOURCE");
        if (flavor.equals("oj-studio-db")) throw new IllegalStateException("CHANNEL_NOT_BUILT: STUDIO_PRODUCTION_SOURCE");
        String reason = registry.rejection(flavor, language, schema, profile);
        if (reason != null) throw new IllegalStateException(reason);
    }
}
