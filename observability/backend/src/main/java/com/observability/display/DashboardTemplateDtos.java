package com.observability.display;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Request and response DTOs for Topic 87 P4 dashboard templates, bindings, and capabilities. */
public final class DashboardTemplateDtos {

    private DashboardTemplateDtos() {
    }

    public record ValidationIssue(
            String severity,
            String code,
            String zoneId,
            String cardId,
            String message) {
    }

    public record ValidationReport(
            boolean valid,
            List<ValidationIssue> blockers,
            List<ValidationIssue> warnings) {
        public ValidationReport {
            blockers = blockers == null ? List.of() : List.copyOf(blockers);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    public record CreateTemplateRequest(
            String code,
            String nameZh,
            String nameEn,
            String descriptionZh,
            String descriptionEn,
            List<String> requiredCapabilities,
            DashboardTemplatePayload draftPayload) {
    }

    public record CloneTemplateRequest(
            String code,
            String nameZh,
            String nameEn,
            String descriptionZh,
            String descriptionEn) {
    }

    public record SaveDraftRequest(
            String nameZh,
            String nameEn,
            String descriptionZh,
            String descriptionEn,
            List<String> requiredCapabilities,
            DashboardTemplatePayload draftPayload,
            Long expectedVersion,
            Long expectedDraftRevision) {
        public SaveDraftRequest(
                String nameZh,
                String nameEn,
                String descriptionZh,
                String descriptionEn,
                List<String> requiredCapabilities,
                DashboardTemplatePayload draftPayload,
                Long expectedVersion) {
            this(nameZh, nameEn, descriptionZh, descriptionEn, requiredCapabilities, draftPayload, expectedVersion, null);
        }
    }

    public record ImportTemplateRequest(
            String nameZh,
            String nameEn,
            String descriptionZh,
            String descriptionEn,
            List<String> requiredCapabilities,
            DashboardTemplatePayload payload,
            Long expectedVersion,
            Long expectedDraftRevision) {
        public ImportTemplateRequest(
                String nameZh,
                String nameEn,
                String descriptionZh,
                String descriptionEn,
                List<String> requiredCapabilities,
                DashboardTemplatePayload payload,
                Long expectedVersion) {
            this(nameZh, nameEn, descriptionZh, descriptionEn, requiredCapabilities, payload, expectedVersion, null);
        }
    }

    public record ExportTemplateResponse(
            String code,
            String nameZh,
            String nameEn,
            String descriptionZh,
            String descriptionEn,
            List<String> requiredCapabilities,
            DashboardTemplatePayload payload,
            int publishedVersion,
            Instant exportedAt) {
    }

    public record PreviewRequest(
            Long draftRevision,
            List<Long> targetRoleIds,
            List<Long> targetUserIds,
            List<String> sampleSystemKeys) {
    }

    public record PreviewResponse(
            String previewId,
            Long templateId,
            String templateCode,
            long draftRevision,
            String catalogVersion,
            String capabilitySignature,
            long accessRevision,
            boolean publishable,
            ValidationReport validation,
            List<String> actorTargetSharedSystems,
            int redactedOutOfScopeCount,
            int affectedRoleCount,
            int affectedUserCount,
            Instant expiresAt) {
        @JsonGetter("blockers")
        public List<ValidationIssue> blockersAlias() {
            return validation == null ? List.of() : validation.blockers();
        }

        @JsonGetter("warnings")
        public List<ValidationIssue> warningsAlias() {
            return validation == null ? List.of() : validation.warnings();
        }
    }

    public record PublishRequest(
            String previewId,
            Long draftRevision,
            Integer expectedPublishedVersion,
            String requestId) {
    }

    public record PublishResponse(
            Long templateId,
            String templateCode,
            int publishedVersion,
            String status,
            int affectedRoleCount,
            int affectedUserCount,
            String catalogVersion,
            String capabilitySignature,
            Instant publishedAt) {
    }

    public record RollbackRequest(
            int targetVersion,
            Integer expectedPublishedVersion,
            String requestId) {
    }

    public record DisableRequest(
            Long expectedVersion,
            boolean confirmFallback) {
    }

    public record TemplateSummaryResponse(
            Long id,
            String code,
            String nameZh,
            String nameEn,
            String descriptionZh,
            String descriptionEn,
            String status,
            boolean systemDefault,
            List<String> requiredCapabilities,
            long draftRevision,
            int publishedVersion,
            long version,
            long boundRoleCount,
            long boundUserCount,
            String createdBy,
            String updatedBy,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record TemplateDetailResponse(
            Long id,
            String code,
            String nameZh,
            String nameEn,
            String descriptionZh,
            String descriptionEn,
            String status,
            boolean systemDefault,
            List<String> requiredCapabilities,
            DashboardTemplatePayload draftPayload,
            DashboardTemplatePayload publishedPayload,
            ValidationReport draftValidation,
            long draftRevision,
            int publishedVersion,
            long version,
            long boundRoleCount,
            long boundUserCount,
            String createdBy,
            String updatedBy,
            Instant createdAt,
            Instant updatedAt) {
        @JsonGetter("validation")
        public ValidationReport validationAlias() {
            return draftValidation;
        }
    }

    public record TemplateVersionResponse(
            Long id,
            Long templateId,
            int versionNo,
            DashboardTemplatePayload payload,
            String catalogVersion,
            String capabilitySignature,
            String publishedBy,
            Instant publishedAt) {
    }

    public record TemplateImpactResponse(
            Long templateId,
            String templateCode,
            List<BoundRoleSummary> boundRoles,
            List<BoundUserSummary> boundUsers,
            int totalAffectedUsers) {
    }

    public record BoundRoleSummary(
            Long roleId,
            String roleCode,
            String roleName,
            int priority,
            long memberCount) {
    }

    public record BoundUserSummary(
            Long userId,
            String username,
            String displayName) {
    }

    public record PutBindingRequest(
            Long templateId,
            Integer priority,
            Long expectedRevision) {
    }

    public record BindingItemResponse(
            String kind,
            Long targetId,
            String targetCode,
            String targetName,
            Long templateId,
            String templateCode,
            String templateNameZh,
            String templateNameEn,
            String templateStatus,
            Integer priority,
            long version,
            String updatedBy,
            Instant updatedAt) {
        @JsonGetter("roleId")
        public Long roleIdAlias() {
            return "role".equalsIgnoreCase(kind) ? targetId : null;
        }

        @JsonGetter("userId")
        public Long userIdAlias() {
            return "user".equalsIgnoreCase(kind) ? targetId : null;
        }

        @JsonGetter("roleCode")
        public String roleCodeAlias() {
            return "role".equalsIgnoreCase(kind) ? targetCode : null;
        }

        @JsonGetter("username")
        public String usernameAlias() {
            return "user".equalsIgnoreCase(kind) ? targetCode : null;
        }
    }

    public record BindingsListResponse(
            List<BindingItemResponse> roleBindings,
            List<BindingItemResponse> userBindings) {
    }

    public record SystemCapabilityItem(
            String capabilityCode,
            String capabilityVersion,
            String supportStatus,
            String evidenceRef,
            Instant effectiveFrom,
            Instant effectiveTo) {
    }

    public record UpsertSystemCapabilitiesRequest(
            List<SystemCapabilityItem> capabilities) {
    }

    public record SystemCapabilityResponse(
            Long id,
            String systemKey,
            String capabilityCode,
            String capabilityVersion,
            String supportStatus,
            String evidenceRef,
            Instant effectiveFrom,
            Instant effectiveTo,
            Instant updatedAt) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CardRuntimeEvaluation(
            String zoneId,
            String cardId,
            boolean required,
            List<String> requiredCapabilities,
            List<String> originalMetricIds,
            Map<String, String> originalMetricNames,
            boolean showScope,
            boolean showOriginalMetricName,
            String compatibilityStatus,
            String compatibilityReason,
            boolean totalEnabled,
            boolean suppressed,
            List<String> compatibleSystems,
            List<String> incompatibleSystems,
            List<String> unknownSystems,
            List<ValidationIssue> warnings) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EffectiveDashboardResponse(
            Long templateId,
            String templateCode,
            String templateNameZh,
            String templateNameEn,
            int publishedVersion,
            String bindingSourceKind,
            String fallbackReason,
            String adminWarning,
            List<String> appliedSystems,
            String scopeKind,
            String scopeRevision,
            long accessRevision,
            boolean metricsReadable,
            boolean insightReadable,
            boolean pageCompatible,
            String pageIncompatibilityReason,
            DashboardTemplatePayload layout,
            DashboardTemplatePayload fallbackDefaultLayout,
            List<CardRuntimeEvaluation> cardEvaluations) {
        @JsonGetter("nameZh")
        public String nameZhAlias() {
            return templateNameZh;
        }

        @JsonGetter("nameEn")
        public String nameEnAlias() {
            return templateNameEn;
        }

        @JsonGetter("dashboard")
        public DashboardTemplatePayload dashboardAlias() {
            return layout;
        }

        @JsonGetter("cardApplicability")
        public Map<String, Map<String, Object>> cardApplicabilityAlias() {
            if (cardEvaluations == null || cardEvaluations.isEmpty()) {
                return Map.of();
            }
            Map<String, Map<String, Object>> map = new LinkedHashMap<>();
            for (CardRuntimeEvaluation eval : cardEvaluations) {
                if (eval == null || eval.cardId() == null) continue;
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("status", eval.compatibilityStatus());
                entry.put("reason", eval.compatibilityReason());
                entry.put("requiredCapabilities", eval.requiredCapabilities());
                entry.put("compatibleSystems", eval.compatibleSystems());
                entry.put("incompatibleSystems", eval.incompatibleSystems());
                entry.put("unknownSystems", eval.unknownSystems());
                entry.put("totalEnabled", eval.totalEnabled());
                entry.put("suppressed", eval.suppressed());
                String titleWarn = eval.warnings() == null ? null : eval.warnings().stream()
                        .filter(w -> w != null && w.code() != null && w.code().contains("TITLE"))
                        .map(ValidationIssue::message)
                        .findFirst()
                        .orElse(null);
                if (titleWarn != null) {
                    entry.put("titleReviewWarning", titleWarn);
                }
                map.put(eval.cardId(), entry);
            }
            return map;
        }
    }
}
