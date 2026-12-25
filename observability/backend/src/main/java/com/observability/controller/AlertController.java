package com.observability.controller;

import com.observability.dto.AlertRuleListEntry;
import com.observability.dto.ApiResponse;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.ScopedReadResponse;
import com.observability.security.SecurityAuditService;
import com.observability.service.AlertCatalogSyncService;
import com.observability.service.AlertEngineService;
import com.observability.service.AlertService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 告警控制器
 *
 * GET    /api/v1/alerts/rules                  — 规则列表
 * POST   /api/v1/alerts/rules                  — 创建规则
 * PUT    /api/v1/alerts/rules/{id}             — 更新规则
 * DELETE /api/v1/alerts/rules/{id}             — 删除规则
 * POST   /api/v1/alerts/rules/sync-from-catalog — 从指标字典同步受管规则
 * POST   /api/v1/alerts/evaluate               — 立即评估当前账号已授权的系统
 * GET    /api/v1/alerts/events                 — 事件列表（按已授权系统范围过滤）
 * GET    /api/v1/alerts/events/{id}            — 事件详情
 * POST   /api/v1/alerts/events/{id}/ack        — 人工确认事件
 * POST   /api/v1/alerts/events/{id}/resolve    — 手动解决事件
 */
@RestController
@RequestMapping("/api/v1/alerts")
public class AlertController {

    private final AlertService alertService;
    @org.springframework.beans.factory.annotation.Autowired private com.observability.security.SystemScopeService systemScopeService;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private SecurityAuditService securityAuditService;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private AlertCatalogSyncService alertCatalogSyncService;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private AlertEngineService alertEngineService;

    public AlertController(AlertService alertService) {
        this.alertService = alertService;
    }

    // ==================== 规则 CRUD ====================

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<List<AlertRuleListEntry>> listRules(String systemKey, CurrentUserPrincipal principal) {
        return listRules(systemKey, principal, null);
    }

    /** 全局规则定义和当前账号在授权系统内的已评估状态。 */
    @GetMapping("/rules")
    @PreAuthorize("hasAuthority('OBS_ALERT_READ')")
    public ApiResponse<List<AlertRuleListEntry>> listRules(
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        var parsed = httpRequest != null
                ? com.observability.security.SystemScopeRequestParser.parseGetRequest(httpRequest)
                : com.observability.security.SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        var scope = ScopedReadResponse.scope(
                systemScopeService, parsed, com.observability.security.PermissionCodes.OBS_ALERT_READ,
                principal, httpRequest);
        try {
            List<AlertRule> rules = alertService.listRules();
            var states = alertService.listSystemStates(rules.stream().map(AlertRule::getId).toList(),
                    scope.readableSystemKeys());
            List<AlertRuleListEntry> entries = rules.stream()
                    .map(rule -> new AlertRuleListEntry(configurationView(rule),
                            states.getOrDefault(rule.getId(), List.of())))
                    .toList();
            return ScopedReadResponse.withScope(ApiResponse.ok(entries), scope);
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

    public record SyncModeRequest(AlertRule.SyncMode syncMode) {}

    @PutMapping("/rules/{id}/sync-mode")
    @PreAuthorize("hasAuthority('OBS_ALERT_WRITE')")
    public ApiResponse<AlertRule> updateRuleSyncMode(@PathVariable Long id, @RequestBody SyncModeRequest request) {
        AlertRule updated;
        try {
            updated = alertService.updateSyncMode(id, request.syncMode());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
        if (updated == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert rule not found");
        }
        return configurationResponse(configurationView(updated), "Alert rule sync mode updated");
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

    /** 按全局已发布指标字典同步受管规则；OBS_ALERT_WRITE 授权此配置操作。 */
    @PostMapping({"/rules/sync-from-catalog", "/rules/sync-from-dictionary"})
    @PreAuthorize("hasAuthority('OBS_ALERT_WRITE')")
    public ResponseEntity<ApiResponse<AlertCatalogSyncService.SyncResult>> syncFromCatalog(
            @RequestParam(defaultValue = "false") boolean dryRun,
            @RequestParam(required = false) String previewRevision) {
        if (alertCatalogSyncService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.error(503, "Alert catalog sync service unavailable"));
        }
        try {
            if (dryRun) {
                return ResponseEntity.ok(ApiResponse.ok(alertCatalogSyncService.previewFromCatalog(), "Alert rule sync preview"));
            }
            return ResponseEntity.ok(ApiResponse.ok(alertCatalogSyncService.syncFromCatalog(previewRevision),
                    "Alert rules synced from catalog"));
        } catch (AlertCatalogSyncService.PreviewConflict conflict) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(409, conflict.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(ApiResponse.error(500, "Failed to sync alert rules from catalog: " + e.getMessage()));
        }
    }

    /** 手动触发当前账号已授权系统的即时评估。 */
    @PostMapping("/evaluate")
    @PreAuthorize("hasAuthority('OBS_ALERT_WRITE')")
    public ApiResponse<AlertEngineService.EvaluationSummary> evaluateNow(
            @AuthenticationPrincipal CurrentUserPrincipal principal) {
        Set<String> authorizedSystems = systemScopeService.visibleSystemKeys(
                principal, com.observability.security.PermissionCodes.OBS_ALERT_WRITE);
        if (authorizedSystems.isEmpty()) {
            throw new AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        if (alertEngineService == null) {
            return ApiResponse.error(503, "Alert evaluation engine unavailable");
        }
        try {
            return ApiResponse.ok(alertEngineService.evaluateRulesForSystems(authorizedSystems),
                    "Alert evaluation completed");
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to evaluate alert rules: " + e.getMessage());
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

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<Map<String, Object>> listEvents(
            Long ruleId, String status, Instant from, Instant to, int page, int size,
            String systemKey, CurrentUserPrincipal principal) {
        return listEvents(ruleId, status, from, to, page, size, systemKey, principal, null);
    }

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
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        var parsed = httpRequest != null
                ? com.observability.security.SystemScopeRequestParser.parseGetRequest(httpRequest)
                : com.observability.security.SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        var scope = ScopedReadResponse.scope(
                systemScopeService, parsed, com.observability.security.PermissionCodes.OBS_ALERT_READ,
                principal, httpRequest);
        Map<String, Object> events = alertService.listEvents(
                scope.readableSystemKeys(), ruleId, status, from, to, page, size);
        return ScopedReadResponse.withScope(ApiResponse.ok(events), scope);
    }

    /** 告警事件详情 */
    @GetMapping("/events/{id}")
    @PreAuthorize("hasAuthority('OBS_ALERT_READ')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getEvent(@PathVariable Long id,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal,
            HttpServletRequest request) {
        var parsed = request != null
                ? com.observability.security.SystemScopeRequestParser.parseGetRequest(request)
                : com.observability.security.SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        var scope = ScopedReadResponse.scope(
                systemScopeService, parsed, com.observability.security.PermissionCodes.OBS_ALERT_READ,
                principal, request);
        AlertEvent event = alertService.getEvent(id);
        if (event == null || event.getSystemKey() == null
                || !scope.readableSystemKeys().contains(event.getSystemKey())) {
            if (event != null && event.getSystemKey() != null) {
                auditEventScopeDenial(principal, request, id, event.getSystemKey());
            }
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(404, "Alert event not found: " + id));
        }
        return ResponseEntity.ok(ScopedReadResponse.withScope(
                ApiResponse.ok(alertService.toEventVO(event)), scope));
    }

    /** T-B 状态机：人工确认事件（FIRING/ACKED → ACKED） */
    @PostMapping("/events/{id}/ack")
    @PreAuthorize("hasAuthority('OBS_ALERT_WRITE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> ackEvent(@PathVariable Long id,
            @RequestParam(required=false) String systemKey,
            @RequestBody(required = false) AckEventRequest body,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal,
            HttpServletRequest request) {
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error(401, "Authentication required"));
        }
        var scope = ScopedReadResponse.scope(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_ALERT_WRITE, principal);
        AlertEvent existing = alertService.getEvent(id);
        if (existing == null || existing.getSystemKey() == null
                || !scope.readableSystemKeys().contains(existing.getSystemKey())) {
            if (existing != null && existing.getSystemKey() != null) {
                auditEventScopeDenial(principal, request, id, existing.getSystemKey());
            }
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(404, "Alert event not found: " + id));
        }
        AlertEvent acked;
        try {
            acked = alertService.ackEvent(id, existing.getSystemKey(), principal.getUsername(),
                    body == null ? null : body.note());
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400, ex.getMessage()));
        }
        if (acked == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(404, "Alert event not found: " + id));
        }
        if (!"ACKED".equalsIgnoreCase(acked.getStatus())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiResponse.error(409, "Alert event cannot be acknowledged in its current state"));
        }
        return ResponseEntity.ok(com.observability.security.ScopedReadResponse.withScope(
                ApiResponse.ok(alertService.toEventVO(acked), "Alert event acknowledged"), scope));
    }

    public record AckEventRequest(String note) {
    }

    /** 状态机：手动解决事件（FIRING/ACKED → RESOLVED） */
    @PostMapping("/events/{id}/resolve")
    @PreAuthorize("hasAuthority('OBS_ALERT_WRITE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> resolveEvent(@PathVariable Long id,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal,
            HttpServletRequest request) {
        var scope = ScopedReadResponse.scope(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_ALERT_WRITE, principal);
        AlertEvent existing = alertService.getEvent(id);
        if (existing == null || existing.getSystemKey() == null
                || !scope.readableSystemKeys().contains(existing.getSystemKey())) {
            if (existing != null && existing.getSystemKey() != null) {
                auditEventScopeDenial(principal, request, id, existing.getSystemKey());
            }
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(404, "Alert event not found: " + id));
        }
        AlertEvent resolved = alertService.resolveEvent(id);
        return ResponseEntity.ok(com.observability.security.ScopedReadResponse.withScope(
                ApiResponse.ok(alertService.toEventVO(resolved), "Alert event resolved"), scope));
    }

    private void auditEventScopeDenial(CurrentUserPrincipal principal, HttpServletRequest request,
                                       Long eventId, String deniedSystemKey) {
        if (securityAuditService == null || deniedSystemKey == null || deniedSystemKey.isBlank()) {
            return;
        }
        try {
            securityAuditService.record(principal, "ACCESS_DENIED", "ALERT_EVENT", String.valueOf(eventId),
                    "DENIED", Map.of("deniedSystemKey", deniedSystemKey, "reason", "ALERT_EVENT_OUT_OF_SCOPE"),
                    request);
        } catch (RuntimeException ignored) {
            // Audit failure must not alter the 404 refusal.
        }
    }
}
