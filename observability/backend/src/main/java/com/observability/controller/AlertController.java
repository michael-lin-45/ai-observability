package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.service.AlertService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 告警控制器
 *
 * GET    /api/v1/alerts/rules       — 规则列表
 * POST   /api/v1/alerts/rules       — 创建规则
 * PUT    /api/v1/alerts/rules/{id}  — 更新规则
 * DELETE /api/v1/alerts/rules/{id}  — 删除规则
 * GET    /api/v1/alerts/events      — 事件列表
 */
@RestController
@RequestMapping("/api/v1/alerts")
public class AlertController {

    private final AlertService alertService;
    @org.springframework.beans.factory.annotation.Autowired private com.observability.security.SystemScopeService systemScopeService;

    public AlertController(AlertService alertService) {
        this.alertService = alertService;
    }

    // ==================== 规则 CRUD ====================

    /** 规则列表 */
    @GetMapping("/rules")
    @PreAuthorize("hasAuthority('OBS_ALERT_READ')")
    public ApiResponse<List<AlertRule>> listRules() {
        try {
            return configurationResponse(alertService.listRules().stream().map(this::configurationView).toList(),null);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to list alert rules: " + e.getMessage());
        }
    }

    /** 获取单条规则 */
    @GetMapping("/rules/{id}")
    @PreAuthorize("hasAuthority('OBS_ALERT_READ')")
    public ApiResponse<AlertRule> getRule(@PathVariable Long id) {
        try {
            AlertRule rule = alertService.getRule(id);
            if (rule == null) {
                return ApiResponse.error(404, "Alert rule not found: " + id);
            }
            return configurationResponse(configurationView(rule),null);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to get alert rule: " + e.getMessage());
        }
    }

    /** 创建规则 */
    @PostMapping("/rules")
    @PreAuthorize("hasAuthority('OBS_ALERT_WRITE')")
    public ApiResponse<AlertRule> createRule(@RequestBody AlertRule rule) {
        try {
            AlertRule created = alertService.createRule(rule);
            return configurationResponse(configurationView(created), "Alert rule created");
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to create alert rule: " + e.getMessage());
        }
    }

    /** 更新规则 */
    @PutMapping("/rules/{id}")
    @PreAuthorize("hasAuthority('OBS_ALERT_WRITE')")
    public ApiResponse<AlertRule> updateRule(@PathVariable Long id, @RequestBody AlertRule rule) {
        try {
            AlertRule updated = alertService.updateRule(id, rule);
            if (updated == null) {
                return ApiResponse.error(404, "Alert rule not found: " + id);
            }
            return configurationResponse(configurationView(updated), "Alert rule updated");
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to update alert rule: " + e.getMessage());
        }
    }

    /** 删除规则 */
    @DeleteMapping("/rules/{id}")
    @PreAuthorize("hasAuthority('OBS_ALERT_WRITE')")
    public ApiResponse<Void> deleteRule(@PathVariable Long id) {
        try {
            boolean deleted = alertService.deleteRule(id);
            if (!deleted) {
                return ApiResponse.error(404, "Alert rule not found: " + id);
            }
            return ApiResponse.ok(null, "Alert rule deleted");
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to delete alert rule: " + e.getMessage());
        }
    }

    /** Detached configuration only: never clear evaluation state on the managed entity. */
    private AlertRule configurationView(AlertRule entity) {
        AlertRule view=new AlertRule();
        org.springframework.beans.BeanUtils.copyProperties(entity,view);
        view.setCurrentValue(null);view.setLastEvaluatedAt(null);view.setBreachStartedAt(null);
        view.setDataSourceStatus("UNAVAILABLE");return view;
    }
    private <T> ApiResponse<T> configurationResponse(T view,String message) {
        ApiResponse<T> response=message==null?ApiResponse.ok(view):ApiResponse.ok(view,message);
        response.setMeta(Map.of("runtime_state","UNAVAILABLE","reason","ALERT_RULE_RUNTIME_HAS_NO_SYSTEM_ATTRIBUTION",
                "unavailable_fields",List.of("currentValue","lastEvaluatedAt","breachStartedAt","dataSourceStatus")));
        return response;
    }

    // ==================== 事件 ====================

    /** 告警事件列表 */
    @GetMapping("/events")
    @PreAuthorize("hasAuthority('OBS_ALERT_READ')")
    public ApiResponse<Map<String, Object>> listEvents(
            @RequestParam(required = false) Long ruleId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "20") int size,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope=com.observability.security.ScopedReadResponse.scope(systemScopeService,systemKey,principal);
        return com.observability.security.ScopedReadResponse.unavailable(scope,"ALERT_EVENT_HAS_NO_SYSTEM_ATTRIBUTION","scoped alert event projection required");
    }

    /** 告警事件详情 */
    @GetMapping("/events/{id}")
    @PreAuthorize("hasAuthority('OBS_ALERT_READ')")
    public ApiResponse<AlertEvent> getEvent(@PathVariable Long id,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope=com.observability.security.ScopedReadResponse.scope(systemScopeService,systemKey,principal);
        return com.observability.security.ScopedReadResponse.unavailable(scope,"ALERT_EVENT_HAS_NO_SYSTEM_ATTRIBUTION","scoped alert event projection required");
    }

    /** T-B 状态机：人工确认事件（FIRING/ACKED → ACKED） */
    @PostMapping("/events/{id}/ack")
    @PreAuthorize("hasAuthority('OBS_ALERT_WRITE')")
    public ApiResponse<AlertEvent> ackEvent(@PathVariable Long id,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope=com.observability.security.ScopedReadResponse.scope(systemScopeService,systemKey,principal);
        return com.observability.security.ScopedReadResponse.unavailable(scope,"ALERT_EVENT_HAS_NO_SYSTEM_ATTRIBUTION","scoped alert event projection required");
    }
}
