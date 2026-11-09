package com.observability.process;

import com.observability.controller.AdminController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M00 公共准入的静态可判定子条件（不含任何清理执行）。
 *
 * <p>合同 0.2 M00 要求维护入口默认关，且 {@code /api/v1/admin/purge} 在 M 运行/恢复环境
 * 显式关闭（{@code obs.admin.destructive-endpoints=false}）。本类只核“默认值”与“配置文件是否已关”，
 * 不执行 purge，也不代替 SEC-PURGE-01 的越权/CSRF/审计故障验证。
 */
@DisplayName("M00 维护入口准入静态核对")
class MaintenanceAdmissionStaticContractTest {

    private static final String PROPERTY = "obs.admin.destructive-endpoints";

    @Test
    @DisplayName("M00-1a 破坏性入口由 obs.admin.destructive-endpoints=true 控制（关闭开关存在）")
    void destructiveEndpointIsGatedByProperty() {
        ConditionalOnProperty condition = AdminController.class.getAnnotation(ConditionalOnProperty.class);
        assertThat(condition).isNotNull();
        assertThat(condition.name()).containsExactly(PROPERTY);
        assertThat(condition.havingValue()).isEqualTo("true");
    }

    @Test
    @DisplayName("M00-1b 未显式配置时破坏性入口必须默认关闭")
    void destructiveEndpointIsClosedByDefault() {
        ConditionalOnProperty condition = AdminController.class.getAnnotation(ConditionalOnProperty.class);
        assertThat(condition.matchIfMissing())
                .as("M00 要求维护入口默认关；matchIfMissing=true 表示未配置即开放 purge")
                .isFalse();
    }

    @Test
    @DisplayName("M00-1c 演示配置未把破坏性入口显式打开")
    void demoConfigDoesNotEnableDestructiveEndpoint() throws IOException {
        String yml = Files.readString(resolve("observability/backend/src/main/resources/application.yml"),
                StandardCharsets.UTF_8);
        assertThat(yml).doesNotContain(PROPERTY + ": true");
        assertThat(yml).doesNotContain(PROPERTY + "=true");
    }

    private static Path resolve(String repoRelative) {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 4 && current != null; depth++) {
            Path candidate = current.resolve(repoRelative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("file not found from working dir: " + repoRelative);
    }
}
