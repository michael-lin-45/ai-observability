package com.observability.display;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Idempotently migrates the {@code default} dashboard template from {@code display_config.id = 1} on startup (D01). */
@Component
@Order(50)
public class DashboardTemplateBootstrap implements ApplicationRunner {

    private final DashboardTemplateService templateService;

    public DashboardTemplateBootstrap(DashboardTemplateService templateService) {
        this.templateService = templateService;
    }

    @Override
    public void run(ApplicationArguments args) {
        templateService.ensureDefaultTemplateMigrated();
    }
}
