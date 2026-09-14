package com.observability.service;

import com.observability.controller.SettingsController;
import com.observability.dto.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 「AI 洞察」显隐开关（系统设置页可切，内存态）的契约测试。
 *
 * 约定：
 *   - 默认 true（缺省/未配置一律显示，保持现状，不误隐藏）；
 *   - 只有显式配置 obs.ai-insights-enabled=false 才是关闭；
 *   - GET /api/v1/settings 顶层回传 aiInsightsEnabled，PATCH 可把它改回去。
 */
class SettingsAiInsightsTest {

    /**
     * 手工 new 出来的 SettingsService 没有 Spring 注入，@Value 字段为空；
     * GET /settings 会连带读存储配置（依赖 datasourceUrl），这里显式补上，避免 NPE 掩盖真实断言。
     */
    private static SettingsService newSettings() {
        SettingsService settings = new SettingsService(mock(Environment.class));
        try {
            Field url = SettingsService.class.getDeclaredField("datasourceUrl");
            url.setAccessible(true);
            url.set(settings, "jdbc:h2:file:./data/observability");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return settings;
    }

    @Test
    void aiInsightsEnabledDefaultsTrueAndRoundTrips() {
        SettingsService settings = newSettings();

        assertThat(settings.isAiInsightsEnabled()).isTrue();

        settings.setAiInsightsEnabled(false);
        assertThat(settings.isAiInsightsEnabled()).isFalse();

        settings.setAiInsightsEnabled(true);
        assertThat(settings.isAiInsightsEnabled()).isTrue();
    }

    @Test
    void ymlExplicitFalseDisablesAiInsights() {
        Environment env = mock(Environment.class);
        when(env.getProperty("obs.ai-insights-enabled", Boolean.class, Boolean.TRUE))
                .thenReturn(Boolean.FALSE);

        SettingsService settings = new SettingsService(env);

        assertThat(settings.isAiInsightsEnabled()).isFalse();
    }

    @Test
    void ymlExplicitTrueKeepsAiInsightsVisible() {
        Environment env = mock(Environment.class);
        when(env.getProperty("obs.ai-insights-enabled", Boolean.class, Boolean.TRUE))
                .thenReturn(Boolean.TRUE);

        SettingsService settings = new SettingsService(env);

        assertThat(settings.isAiInsightsEnabled()).isTrue();
    }

    @Test
    void settingsEndpointsExposeAndAcceptAiInsightsEnabled() {
        SettingsService settings = newSettings();
        SettingsController controller = new SettingsController(settings);

        ApiResponse<Map<String, Object>> initial = controller.getSettings();
        assertThat(initial.getCode()).isZero();
        assertThat(initial.getData().get("aiInsightsEnabled")).isEqualTo(true);

        Map<String, Object> body = new HashMap<>();
        body.put("aiInsightsEnabled", false);
        ApiResponse<Map<String, Object>> patched = controller.patchSettings(body);

        assertThat(patched.getCode()).isZero();
        assertThat(patched.getData().get("aiInsightsEnabled")).isEqualTo(false);
        assertThat(settings.isAiInsightsEnabled()).isFalse();
    }

    @Test
    void patchAcceptsStringBooleanLikeOtherSwitches() {
        SettingsService settings = newSettings();
        SettingsController controller = new SettingsController(settings);

        Map<String, Object> body = new HashMap<>();
        body.put("aiInsightsEnabled", "false");

        ApiResponse<Map<String, Object>> patched = controller.patchSettings(body);

        assertThat(patched.getData().get("aiInsightsEnabled")).isEqualTo(false);
    }

    @Test
    void patchWithoutTheKeyLeavesAiInsightsUntouched() {
        SettingsService settings = newSettings();
        SettingsController controller = new SettingsController(settings);

        Map<String, Object> body = new HashMap<>();
        body.put("redactUserData", true);

        controller.patchSettings(body);

        assertThat(settings.isAiInsightsEnabled()).isTrue();
        assertThat(settings.isRedactUserData()).isTrue();
    }
}
