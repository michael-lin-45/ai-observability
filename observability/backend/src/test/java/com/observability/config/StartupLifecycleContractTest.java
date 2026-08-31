package com.observability.config;

import com.observability.service.DataCleanupService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class StartupLifecycleContractTest {

    @Test
    void schemaInitializationRunsBeforeStartupCleanup() {
        assertThat(ApplicationRunner.class).isAssignableFrom(SchemaInitializer.class);
        assertThat(ApplicationRunner.class).isAssignableFrom(DataCleanupService.class);

        Order schemaOrder = AnnotatedElementUtils.findMergedAnnotation(
                SchemaInitializer.class, Order.class);
        Order cleanupOrder = AnnotatedElementUtils.findMergedAnnotation(
                DataCleanupService.class, Order.class);

        assertThat(schemaOrder).isNotNull();
        assertThat(cleanupOrder).isNotNull();
        assertThat(schemaOrder.value()).isLessThan(cleanupOrder.value());
    }

    @Test
    void openInViewIsExplicitlyDisabled() throws Exception {
        String yaml = new ClassPathResource("application.yml")
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(yaml).contains("open-in-view: false");
    }
}
