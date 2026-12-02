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
 * 约定（★ 0915 主人裁决后）：
 *   - **默认 false**（缺省/未配置 = 关闭）⇒ **服务重启后自动关闭**，不再「重启又被打开」；
 *   - 只有显式配置 obs.ai-insights-enabled=true 才是开启；
 *   - GET /api/v1/settings 顶层回传 aiInsightsEnabled，PATCH 可在本次运行内切换。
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
    void aiInsightsEnabledDefaultsFalseAndRoundTrips() {
        SettingsService settings = newSettings();

        // ★ 未配置（心跳里 getProperty 返回 null）也要判成「关闭」——这正是「重启后自动关闭」的保证。
        assertThat(settings.isAiInsightsEnabled()).isFalse();

        settings.setAiInsightsEnabled(true);
        assertThat(settings.isAiInsightsEnabled()).isTrue();

        settings.setAiInsightsEnabled(false);
        assertThat(settings.isAiInsightsEnabled()).isFalse();
    }

    @Test
    void ymlExplicitFalseDisablesAiInsights() {
        Environment env = mock(Environment.class);
        when(env.getProperty("obs.ai-insights-enabled", Boolean.class, Boolean.FALSE))
                .thenReturn(Boolean.FALSE);

        SettingsService settings = new SettingsService(env);

        assertThat(settings.isAiInsightsEnabled()).isFalse();
    }

    @Test
    void ymlExplicitTrueEnablesAiInsights() {
        Environment env = mock(Environment.class);
        when(env.getProperty("obs.ai-insights-enabled", Boolean.class, Boolean.FALSE))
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
        assertThat(initial.getData().get("aiInsightsEnabled")).isEqualTo(false);

        Map<String, Object> body = new HashMap<>();
        body.put("aiInsightsEnabled", true);
        ApiResponse<Map<String, Object>> patched = controller.patchSettings(body);

        assertThat(patched.getCode()).isZero();
        assertThat(patched.getData().get("aiInsightsEnabled")).isEqualTo(true);
        assertThat(settings.isAiInsightsEnabled()).isTrue();

        Map<String, Object> off = new HashMap<>();
        off.put("aiInsightsEnabled", false);
        ApiResponse<Map<String, Object>> patchedOff = controller.patchSettings(off);

        assertThat(patchedOff.getData().get("aiInsightsEnabled")).isEqualTo(false);
        assertThat(settings.isAiInsightsEnabled()).isFalse();
    }

    @Test
    void patchAcceptsStringBooleanLikeOtherSwitches() {
        SettingsService settings = newSettings();
        SettingsController controller = new SettingsController(settings);

        Map<String, Object> body = new HashMap<>();
        body.put("aiInsightsEnabled", "true");

        ApiResponse<Map<String, Object>> patched = controller.patchSettings(body);

        assertThat(patched.getData().get("aiInsightsEnabled")).isEqualTo(true);
        assertThat(settings.isAiInsightsEnabled()).isTrue();
    }

    @Test
    void patchWithoutTheKeyLeavesAiInsightsUntouched() {
        SettingsService settings = newSettings();
        SettingsController controller = new SettingsController(settings);

        Map<String, Object> body = new HashMap<>();
        body.put("redactUserData", true);

        controller.patchSettings(body);

        assertThat(settings.isAiInsightsEnabled()).isFalse();
        assertThat(settings.isRedactUserData()).isTrue();
    }
    @Test
    void displayOptionsDefaultOffAndPatchWithoutOverwritingOtherOptions() {
        SettingsService settings = newSettings();
        SettingsController controller = new SettingsController(settings);
        assertThat(controller.getSettings().getData().get("displayOptions")).isEqualTo(Map.of(
                "showDiagnostics", false, "showSessionBusinessResult", false, "showReasoningDiagnostics", false,
                "showQueryScope", false, "showInsightDiagnostics", false));

        controller.patchSettings(Map.of("displayOptions", Map.of("showDiagnostics", true)));
        var response = controller.patchSettings(Map.of("displayOptions", Map.of(
                "showSessionBusinessResult", true, "showReasoningDiagnostics", "true", "unknown", true,
                "showQueryScope", true, "showInsightDiagnostics", true)));
        assertThat(response.getData().get("displayOptions")).isEqualTo(Map.of(
                "showDiagnostics", true, "showSessionBusinessResult", true, "showReasoningDiagnostics", false,
                "showQueryScope", true, "showInsightDiagnostics", true));
        assertThat(settings.getFeatureFlags()).containsEntry("showSessionBusinessResult", true)
                .containsEntry("showQueryScope", true).containsEntry("showInsightDiagnostics", true);
    }
}
