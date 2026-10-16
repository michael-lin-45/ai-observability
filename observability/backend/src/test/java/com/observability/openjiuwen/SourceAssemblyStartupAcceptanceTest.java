package com.observability.openjiuwen;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.catalog.SemanticMappingRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.*;

class SourceAssemblyStartupAcceptanceTest {
    private final ApplicationContextRunner base = new ApplicationContextRunner()
            .withBean(BackendMetricCatalog.class)
            .withBean(SemanticMappingRepository.class)
            .withBean(OpenJiuwenCompatibilityRegistry.class)
            .withBean(OpenJiuwenSourceAssemblyGuard.class);
    @Test void bom04BothRealAssembliesStartAndMismatchesAndUnbuiltChannelsCannotFallback() {
        base.run(context -> assertThat(context).hasNotFailed());
        for (String[] valid : new String[][]{
                {"oj-python-highcode", "python", "otlp-json-v1"},
                {"oj-java-develop", "java", "java-http-v1"},
                {"oj-java-develop", "java", "otlp-json-v1"}}) {
            configured(valid[0], valid[1], valid[2], "openjiuwen-v1").run(context -> assertThat(context).hasNotFailed());
        }
        for (String[] bad : new String[][]{
                {"oj-python-highcode", "java", "otlp-json-v1", "openjiuwen-v1"},
                {"oj-java-develop", "python", "java-http-v1", "openjiuwen-v1"},
                {"oj-python-highcode", "python", "java-http-v1", "openjiuwen-v1"},
                {"oj-java-develop", "java", "unknown-schema", "openjiuwen-v1"},
                {"oj-java-develop", "java", "java-http-v1", "legacy-default-v1"}}) {
            configured(bad[0], bad[1], bad[2], bad[3]).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasStackTraceContaining("UNSUPPORTED_");
            });
        }
        base.withPropertyValues("observability.openjiuwen.source.flavor=oj-python-highcode").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("SOURCE_ASSEMBLY_INCOMPLETE");
        });
        for (String[] pending : new String[][]{{"oj-java-finance", "java", "finance-receipt-v1", "FINANCE"},
                {"oj-studio-db", "python", "studio-db-v1", "STUDIO"}}) {
            configured(pending[0], pending[1], pending[2], "openjiuwen-v1").run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasStackTraceContaining("CHANNEL_NOT_BUILT", pending[3]);
            });
        }
    }
    private ApplicationContextRunner configured(String flavor, String language, String schema, String profile) {
        return base.withPropertyValues("observability.openjiuwen.source.flavor=" + flavor,
                "observability.openjiuwen.source.language=" + language, "observability.openjiuwen.source.schema=" + schema,
                "observability.openjiuwen.source.profile=" + profile);
    }
}
