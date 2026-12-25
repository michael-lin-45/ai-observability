package com.observability.display;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.display.DashboardTemplateDtos.*;
import com.observability.display.DashboardTemplateValidator.RuntimeEvaluationResult;
import com.observability.display.DashboardTemplateValidator.TargetScopeCheck;
import com.observability.ingest.SystemDirectory;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsAccessIdempotency;
import com.observability.model.ObsDashboardTemplate;
import com.observability.model.ObsDashboardTemplatePreview;
import com.observability.model.ObsDashboardTemplateVersion;
import com.observability.model.ObsRoleDashboardBinding;
import com.observability.model.ObsRoleSystemScope;
import com.observability.model.ObsSystemCapability;
import com.observability.model.ObsUserDashboardBinding;
import com.observability.repository.AccessIdempotencyRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.DashboardTemplatePreviewRepository;
import com.observability.repository.DashboardTemplateRepository;
import com.observability.repository.DashboardTemplateVersionRepository;
import com.observability.repository.RoleDashboardBindingRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.SystemCapabilityRepository;
import com.observability.repository.UserDashboardBindingRepository;
import com.observability.security.AccessDelegationGuard;
import com.observability.security.AccessRevisionService;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PairedAccessService;
import com.observability.security.PermissionCodes;
import com.observability.security.SecurityAuditService;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeRequestParser;
import com.observability.security.SystemScopeService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Dashboard multi-template lifecycle, priority binding resolution, four-stage validation,
 * and safe fallback service (Topic 87 §4.4, §5, D01–D13).
 */
@Service
public class DashboardTemplateService {

    private static final Pattern CODE_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]{1,63}");
    private static final long PREVIEW_TTL_MINUTES = 15L;
    private static final String OP_TEMPLATE_PUBLISH = "DASHBOARD_TEMPLATE_PUBLISH";

    private final DashboardTemplateRepository templateRepository;
    private final DashboardTemplateVersionRepository versionRepository;
    private final RoleDashboardBindingRepository roleBindingRepository;
    private final UserDashboardBindingRepository userBindingRepository;
    private final SystemCapabilityRepository capabilityRepository;
    private final DashboardTemplatePreviewRepository previewRepository;
    private final AccessIdempotencyRepository idempotencyRepository;
    private final AuthRoleRepository roleRepository;
    private final AuthUserRepository userRepository;
    private final RoleSystemScopeRepository roleSystemScopeRepository;
    private final DisplayConfigService displayConfigService;
    private final DashboardTemplateValidator validator;
    private final BackendMetricCatalog catalog;
    private final SystemScopeService systemScopeService;
    private final PairedAccessService pairedAccessService;
    private final AccessRevisionService accessRevisionService;
    private final SecurityAuditService auditService;
    private final SystemDirectory systemDirectory;
    private final ObjectMapper objectMapper;
    private AccessDelegationGuard delegationGuard;

    @Autowired(required = false)
    void setDelegationGuard(AccessDelegationGuard delegationGuard) {
        this.delegationGuard = delegationGuard;
    }

    @Autowired
    public DashboardTemplateService(
            DashboardTemplateRepository templateRepository,
            DashboardTemplateVersionRepository versionRepository,
            RoleDashboardBindingRepository roleBindingRepository,
            UserDashboardBindingRepository userBindingRepository,
            SystemCapabilityRepository capabilityRepository,
            DashboardTemplatePreviewRepository previewRepository,
            AccessIdempotencyRepository idempotencyRepository,
            AuthRoleRepository roleRepository,
            AuthUserRepository userRepository,
            RoleSystemScopeRepository roleSystemScopeRepository,
            DisplayConfigService displayConfigService,
            DashboardTemplateValidator validator,
            BackendMetricCatalog catalog,
            SystemScopeService systemScopeService,
            PairedAccessService pairedAccessService,
            AccessRevisionService accessRevisionService,
            SecurityAuditService auditService,
            SystemDirectory systemDirectory,
            ObjectMapper objectMapper) {
        this.templateRepository = templateRepository;
        this.versionRepository = versionRepository;
        this.roleBindingRepository = roleBindingRepository;
        this.userBindingRepository = userBindingRepository;
        this.capabilityRepository = capabilityRepository;
        this.previewRepository = previewRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.roleRepository = roleRepository;
        this.userRepository = userRepository;
        this.roleSystemScopeRepository = roleSystemScopeRepository;
        this.displayConfigService = displayConfigService;
        this.validator = validator;
        this.catalog = catalog;
        this.systemScopeService = systemScopeService;
        this.pairedAccessService = pairedAccessService;
        this.accessRevisionService = accessRevisionService;
        this.auditService = auditService;
        this.systemDirectory = systemDirectory;
        this.objectMapper = objectMapper;
    }

    /**
     * Idempotent migration of {@code default} template from {@code display_config.id = 1} (D01).
     * Repeated calls create zero extra versions and leave global {@code monitor} untouched.
     */
    @Transactional
    public ObsDashboardTemplate ensureDefaultTemplateMigrated() {
        Optional<ObsDashboardTemplate> existing = templateRepository.findByCode(ObsDashboardTemplate.DEFAULT_CODE);
        if (existing.isPresent()) {
            return existing.get();
        }
        DisplayConfigDocument legacyDoc = displayConfigService.getOrCreate();
        DashboardTemplatePayload payload = DashboardTemplatePayload.fromDashboardSpec(legacyDoc.dashboard());
        String payloadJson = writeJson(payload);
        Instant now = Instant.now();

        ObsDashboardTemplate template = templateRepository.saveAndFlush(ObsDashboardTemplate.builder()
                .code(ObsDashboardTemplate.DEFAULT_CODE)
                .nameZh("默认驾驶舱")
                .nameEn("Default dashboard")
                .descriptionZh("从展示配置迁移的系统默认驾驶舱模板")
                .descriptionEn("System default dashboard template migrated from display_config")
                .status(ObsDashboardTemplate.STATUS_PUBLISHED)
                .systemDefault(true)
                .requiredCapabilitiesJson("[]")
                .draftPayloadJson(payloadJson)
                .draftRevision(1L)
                .publishedVersion(1)
                .createdBy("system")
                .updatedBy("system")
                .createdAt(now)
                .updatedAt(now)
                .build());

        versionRepository.saveAndFlush(ObsDashboardTemplateVersion.builder()
                .templateId(template.getId())
                .versionNo(1)
                .payloadJson(payloadJson)
                .catalogVersion(catalog.catalogVersion())
                .capabilitySignature(validator.computeCapabilitySignature())
                .previewSummaryJson("{\"migratedFrom\":\"display_config\"}")
                .publishedBy("system")
                .publishedAt(now)
                .build());

        return template;
    }

    /**
     * Syncs legacy {@code PUT /api/v1/display-config} into the {@code default} template (D10).
     */
    @Transactional
    public void syncDefaultFromLegacy(DisplayConfigDocument.DashboardSpec dashboardSpec, String actorUsername) {
        ObsDashboardTemplate def = ensureDefaultTemplateMigrated();
        ObsDashboardTemplate locked = templateRepository.findByIdForUpdate(def.getId()).orElse(def);
        DashboardTemplatePayload payload = DashboardTemplatePayload.fromDashboardSpec(dashboardSpec);
        String payloadJson = writeJson(payload);
        Instant now = Instant.now();
        int nextVersion = locked.getPublishedVersion() + 1;
        String actor = safeActor(actorUsername);

        locked.setDraftPayloadJson(payloadJson);
        locked.setDraftRevision(locked.getDraftRevision() + 1);
        locked.setPublishedVersion(nextVersion);
        locked.setStatus(ObsDashboardTemplate.STATUS_PUBLISHED);
        locked.setUpdatedBy(actor);
        locked.setUpdatedAt(now);
        templateRepository.saveAndFlush(locked);

        versionRepository.saveAndFlush(ObsDashboardTemplateVersion.builder()
                .templateId(locked.getId())
                .versionNo(nextVersion)
                .payloadJson(payloadJson)
                .catalogVersion(catalog.catalogVersion())
                .capabilitySignature(validator.computeCapabilitySignature())
                .previewSummaryJson("{\"syncedFrom\":\"legacy_display_config\"}")
                .publishedBy(actor)
                .publishedAt(now)
                .build());
    }

    @Transactional
    public List<TemplateSummaryResponse> listTemplates() {
        ensureDefaultTemplateMigrated();
        return templateRepository.findAllByOrderBySystemDefaultDescCodeAsc().stream()
                .map(this::toSummary)
                .toList();
    }

    @Transactional
    public TemplateDetailResponse getTemplate(Long id) {
        ensureDefaultTemplateMigrated();
        ObsDashboardTemplate template = requireTemplate(id);
        return toDetail(template);
    }

    @Transactional
    public TemplateDetailResponse createTemplate(
            CurrentUserPrincipal actor,
            CreateTemplateRequest request,
            HttpServletRequest httpRequest) {
        ensureDefaultTemplateMigrated();
        if (request == null) {
            throw DashboardTemplateException.badRequest("TEMPLATE_REQUEST_REQUIRED", "Template request is required");
        }
        String code = normalizeCode(request.code());
        if (ObsDashboardTemplate.DEFAULT_CODE.equals(code)) {
            throw DashboardTemplateException.conflict("DEFAULT_TEMPLATE_RESERVED", "Template code 'default' is reserved");
        }
        if (templateRepository.findByCode(code).isPresent()) {
            throw DashboardTemplateException.conflict("TEMPLATE_CODE_EXISTS", "Template code already exists: " + code);
        }
        String nameZh = requireNameZh(request.nameZh());
        String nameEn = validator.normalizeEnglishName(request.nameEn(), nameZh);
        List<String> reqCaps = normalizeCapabilities(request.requiredCapabilities());
        DashboardTemplatePayload payload = validator.normalizePayloadLocalization(
                request.draftPayload() == null ? DashboardTemplatePayload.empty() : request.draftPayload());

        Instant now = Instant.now();
        String actorName = actorName(actor);
        ObsDashboardTemplate saved = templateRepository.saveAndFlush(ObsDashboardTemplate.builder()
                .code(code)
                .nameZh(nameZh)
                .nameEn(nameEn)
                .descriptionZh(trimOrNull(request.descriptionZh(), 512))
                .descriptionEn(trimOrNull(request.descriptionEn(), 512))
                .status(ObsDashboardTemplate.STATUS_DRAFT)
                .systemDefault(false)
                .requiredCapabilitiesJson(writeJson(reqCaps))
                .draftPayloadJson(writeJson(payload))
                .draftRevision(1L)
                .publishedVersion(0)
                .createdBy(actorName)
                .updatedBy(actorName)
                .createdAt(now)
                .updatedAt(now)
                .build());

        audit(actor, "DASHBOARD_TEMPLATE_CREATED", saved.getId(), "SUCCESS",
                Map.of("templateId", saved.getId(), "templateCode", saved.getCode()), httpRequest);
        return toDetail(saved);
    }

    /** Clones layout only — ZERO role/user bindings copied (D04). */
    @Transactional
    public TemplateDetailResponse cloneTemplate(
            CurrentUserPrincipal actor,
            Long sourceId,
            CloneTemplateRequest request,
            HttpServletRequest httpRequest) {
        ensureDefaultTemplateMigrated();
        if (request == null) {
            throw DashboardTemplateException.badRequest("CLONE_REQUEST_REQUIRED", "Clone request is required");
        }
        ObsDashboardTemplate source = requireTemplate(sourceId);
        String code = normalizeCode(request.code());
        if (ObsDashboardTemplate.DEFAULT_CODE.equals(code)) {
            throw DashboardTemplateException.conflict("DEFAULT_TEMPLATE_RESERVED", "Template code 'default' is reserved");
        }
        if (templateRepository.findByCode(code).isPresent()) {
            throw DashboardTemplateException.conflict("TEMPLATE_CODE_EXISTS", "Template code already exists: " + code);
        }
        String nameZh = requireNameZh(request.nameZh());
        String nameEn = validator.normalizeEnglishName(request.nameEn(), nameZh);

        String sourcePayloadJson = source.getPublishedVersion() > 0
                ? versionRepository.findByTemplateIdAndVersionNo(source.getId(), source.getPublishedVersion())
                        .map(ObsDashboardTemplateVersion::getPayloadJson)
                        .orElse(source.getDraftPayloadJson())
                : source.getDraftPayloadJson();

        Instant now = Instant.now();
        String actorName = actorName(actor);
        ObsDashboardTemplate cloned = templateRepository.saveAndFlush(ObsDashboardTemplate.builder()
                .code(code)
                .nameZh(nameZh)
                .nameEn(nameEn)
                .descriptionZh(trimOrNull(request.descriptionZh(), 512))
                .descriptionEn(trimOrNull(request.descriptionEn(), 512))
                .status(ObsDashboardTemplate.STATUS_DRAFT)
                .systemDefault(false)
                .requiredCapabilitiesJson(source.getRequiredCapabilitiesJson())
                .draftPayloadJson(sourcePayloadJson)
                .draftRevision(1L)
                .publishedVersion(0)
                .createdBy(actorName)
                .updatedBy(actorName)
                .createdAt(now)
                .updatedAt(now)
                .build());

        audit(actor, "DASHBOARD_TEMPLATE_CLONED", cloned.getId(), "SUCCESS",
                Map.of("templateId", cloned.getId(), "templateCode", cloned.getCode()), httpRequest);
        return toDetail(cloned);
    }

    @Transactional
    public TemplateDetailResponse saveDraft(
            CurrentUserPrincipal actor,
            Long id,
            SaveDraftRequest request,
            HttpServletRequest httpRequest) {
        ensureDefaultTemplateMigrated();
        if (request == null) {
            throw DashboardTemplateException.badRequest("DRAFT_REQUEST_REQUIRED", "Draft request is required");
        }
        ObsDashboardTemplate template = lockTemplate(id);
        if (request.expectedVersion() != null) {
            checkExpectedVersion(template.getVersion(), request.expectedVersion());
        } else if (request.expectedDraftRevision() != null) {
            checkExpectedVersion(template.getDraftRevision(), request.expectedDraftRevision());
        }

        if (request.nameZh() != null && !request.nameZh().isBlank()) {
            template.setNameZh(request.nameZh().trim());
        }
        if (request.nameEn() != null) {
            template.setNameEn(validator.normalizeEnglishName(request.nameEn(), template.getNameZh()));
        }
        if (request.descriptionZh() != null) {
            template.setDescriptionZh(trimOrNull(request.descriptionZh(), 512));
        }
        if (request.descriptionEn() != null) {
            template.setDescriptionEn(trimOrNull(request.descriptionEn(), 512));
        }
        if (request.requiredCapabilities() != null) {
            template.setRequiredCapabilitiesJson(writeJson(normalizeCapabilities(request.requiredCapabilities())));
        }
        if (request.draftPayload() != null) {
            DashboardTemplatePayload normalized = validator.normalizePayloadLocalization(request.draftPayload());
            template.setDraftPayloadJson(writeJson(normalized));
        }

        template.setDraftRevision(template.getDraftRevision() + 1);
        template.setUpdatedBy(actorName(actor));
        template.setUpdatedAt(Instant.now());
        ObsDashboardTemplate saved = templateRepository.saveAndFlush(template);

        audit(actor, "DASHBOARD_TEMPLATE_DRAFT_SAVED", saved.getId(), "SUCCESS",
                Map.of("templateId", saved.getId(), "templateCode", saved.getCode(),
                        "version", saved.getVersion()), httpRequest);
        return toDetail(saved);
    }

    @Transactional
    public TemplateDetailResponse importTemplate(
            CurrentUserPrincipal actor,
            Long id,
            ImportTemplateRequest request,
            HttpServletRequest httpRequest) {
        if (request == null || request.payload() == null) {
            throw DashboardTemplateException.badRequest("IMPORT_PAYLOAD_REQUIRED", "Import payload is required");
        }
        SaveDraftRequest draftRequest = new SaveDraftRequest(
                request.nameZh(),
                request.nameEn(),
                request.descriptionZh(),
                request.descriptionEn(),
                request.requiredCapabilities(),
                request.payload(),
                request.expectedVersion(),
                request.expectedDraftRevision());
        return saveDraft(actor, id, draftRequest, httpRequest);
    }

    /** Strips bindings, users, real samples, and credentials (D05). */
    @Transactional(readOnly = true)
    public ExportTemplateResponse exportTemplate(Long id) {
        ObsDashboardTemplate template = requireTemplate(id);
        DashboardTemplatePayload payload = template.getPublishedVersion() > 0
                ? readPublishedPayload(template).orElseGet(() -> readPayloadSafe(template.getDraftPayloadJson()))
                : readPayloadSafe(template.getDraftPayloadJson());
        return new ExportTemplateResponse(
                template.getCode(),
                template.getNameZh(),
                template.getNameEn(),
                template.getDescriptionZh(),
                template.getDescriptionEn(),
                readCapabilities(template.getRequiredCapabilitiesJson()),
                payload,
                template.getPublishedVersion(),
                Instant.now());
    }

    @Transactional
    public PreviewResponse previewPublish(
            CurrentUserPrincipal actor,
            Long id,
            PreviewRequest request) {
        ensureDefaultTemplateMigrated();
        ObsDashboardTemplate template = requireTemplate(id);
        if (request != null && request.draftRevision() != null
                && !Objects.equals(request.draftRevision(), template.getDraftRevision())) {
            throw DashboardTemplateException.conflict("DRAFT_REVISION_MISMATCH",
                    "Draft revision changed; reload template before preview");
        }

        DashboardTemplatePayload draft = readPayloadSafe(template.getDraftPayloadJson());
        List<String> templateCaps = readCapabilities(template.getRequiredCapabilitiesJson());
        ValidationReport stage1 = validator.validateStage1(draft, template.isSystemDefault(), templateCaps);

        // Determine targets: explicit from request OR currently bound roles & users
        List<Long> roleIds = (request != null && request.targetRoleIds() != null && !request.targetRoleIds().isEmpty())
                ? request.targetRoleIds()
                : roleBindingRepository.findByTemplateId(template.getId()).stream()
                        .map(ObsRoleDashboardBinding::getRoleId).toList();
        List<Long> userIds = (request != null && request.targetUserIds() != null && !request.targetUserIds().isEmpty())
                ? request.targetUserIds()
                : userBindingRepository.findByTemplateId(template.getId()).stream()
                        .map(ObsUserDashboardBinding::getUserId).toList();

        List<TargetScopeCheck> targets = new ArrayList<>();
        Set<String> unionTargetSystems = new TreeSet<>();
        for (Long roleId : roleIds) {
            Set<String> roleSystems = roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(roleId).stream()
                    .map(ObsRoleSystemScope::getSystemKey)
                    .collect(Collectors.toCollection(TreeSet::new));
            targets.add(new TargetScopeCheck("role#" + roleId, roleSystems));
            unionTargetSystems.addAll(roleSystems);
        }
        for (Long userId : userIds) {
            Set<String> userSystems = resolveUserDashboardSystems(userId);
            targets.add(new TargetScopeCheck("user#" + userId, userSystems));
            unionTargetSystems.addAll(userSystems);
        }
        if (request != null && request.sampleSystemKeys() != null && !request.sampleSystemKeys().isEmpty()) {
            Set<String> actorVisible = actorReadableSystems(actor);
            Set<String> allowedSample = request.sampleSystemKeys().stream()
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(actorVisible::contains)
                    .collect(Collectors.toCollection(TreeSet::new));
            if (!allowedSample.isEmpty()) {
                targets.add(new TargetScopeCheck("sample", allowedSample));
                unionTargetSystems.addAll(allowedSample);
            }
        }

        // D09: actor ∩ target readable systems; never expose out-of-actor system keys!
        Set<String> actorSystems = actorReadableSystems(actor);
        List<String> sharedSystems = unionTargetSystems.stream()
                .filter(actorSystems::contains)
                .sorted()
                .toList();
        int redactedOutOfScopeCount = (int) unionTargetSystems.stream()
                .filter(sys -> !actorSystems.contains(sys))
                .count();

        ValidationReport stage2 = validator.validateStage2ForTargets(draft, templateCaps, targets);
        List<ValidationIssue> allBlockers = new ArrayList<>(stage1.blockers());
        allBlockers.addAll(stage2.blockers());
        List<ValidationIssue> allWarnings = new ArrayList<>(stage1.warnings());
        allWarnings.addAll(stage2.warnings());
        ValidationReport combined = new ValidationReport(allBlockers.isEmpty(), allBlockers, allWarnings);

        String catalogVersion = catalog.catalogVersion();
        String capabilitySignature = validator.computeCapabilitySignature();
        long accessRevision = accessRevisionService.currentAccessRevision();
        String payloadHash = sha256(template.getDraftPayloadJson() + "|" + template.getRequiredCapabilitiesJson());

        TemplateImpactResponse impact = computeImpact(template);
        Instant now = Instant.now();
        Instant expiresAt = now.plus(PREVIEW_TTL_MINUTES, ChronoUnit.MINUTES);
        String previewId = "tpl-prv-" + UUID.randomUUID();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("publishable", combined.valid());
        summary.put("blockerCount", combined.blockers().size());
        summary.put("warningCount", combined.warnings().size());
        summary.put("sharedSystemCount", sharedSystems.size());
        summary.put("redactedOutOfScopeCount", redactedOutOfScopeCount);
        summary.put("affectedRoleCount", impact.boundRoles().size());
        summary.put("affectedUserCount", impact.totalAffectedUsers());

        previewRepository.saveAndFlush(ObsDashboardTemplatePreview.builder()
                .previewId(previewId)
                .actorUserId(actor == null ? 0L : actor.getUserId())
                .templateId(template.getId())
                .draftRevision(template.getDraftRevision())
                .catalogVersion(catalogVersion)
                .capabilitySignature(capabilitySignature)
                .accessRevision(accessRevision)
                .payloadHash(payloadHash)
                .summaryJson(writeJson(summary))
                .createdAt(now)
                .expiresAt(expiresAt)
                .build());

        return new PreviewResponse(
                previewId,
                template.getId(),
                template.getCode(),
                template.getDraftRevision(),
                catalogVersion,
                capabilitySignature,
                accessRevision,
                combined.valid(),
                combined,
                sharedSystems,
                redactedOutOfScopeCount,
                impact.boundRoles().size(),
                impact.totalAffectedUsers(),
                expiresAt);
    }

    @Transactional
    public PublishResponse publish(
            CurrentUserPrincipal actor,
            Long id,
            PublishRequest request,
            HttpServletRequest httpRequest) {
        ensureDefaultTemplateMigrated();
        if (request == null) {
            throw DashboardTemplateException.badRequest("PUBLISH_REQUEST_REQUIRED", "Publish request is required");
        }
        if (request.previewId() == null || request.previewId().isBlank()) {
            throw DashboardTemplateException.badRequest("PREVIEW_ID_REQUIRED", "previewId is required for publish");
        }
        if (request.requestId() == null || request.requestId().isBlank()) {
            throw DashboardTemplateException.badRequest("REQUEST_ID_REQUIRED", "requestId is required for publish");
        }

        Long actorId = actor == null ? 0L : actor.getUserId();
        String requestId = request.requestId().trim();
        String publishPayloadHash = sha256(id + "|" + request.previewId().trim()
                + "|" + request.draftRevision() + "|" + request.expectedPublishedVersion());

        // D09: requestId idempotency
        Optional<ObsAccessIdempotency> existingIdem = idempotencyRepository.findById(requestId);
        if (existingIdem.isPresent()) {
            ObsAccessIdempotency idem = existingIdem.get();
            if (!Objects.equals(idem.getActorUserId(), actorId)) {
                throw DashboardTemplateException.forbidden("IDEMPOTENCY_ACTOR_MISMATCH",
                        "requestId belongs to another actor");
            }
            if (!OP_TEMPLATE_PUBLISH.equals(idem.getOperation())
                    || !Objects.equals(idem.getPayloadHash(), publishPayloadHash)
                    || !Objects.equals(idem.getTargetId(), String.valueOf(id))) {
                throw DashboardTemplateException.conflict("IDEMPOTENCY_CONFLICT",
                        "requestId already used with different publish payload");
            }
            if (actor != null && delegationGuard != null && !delegationGuard.actorHoldsLivePermission(
                    actor, PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH)) {
                throw DashboardTemplateException.forbidden("PERMISSION_REVOKED",
                        "Actor no longer holds OBS_DASHBOARD_TEMPLATE_PUBLISH");
            }
            return readJson(idem.getResponseJson(), PublishResponse.class);
        }

        ObsDashboardTemplatePreview preview = previewRepository.findById(request.previewId().trim())
                .orElseThrow(() -> DashboardTemplateException.conflict("PREVIEW_NOT_FOUND",
                        "Publish preview not found; run preview first"));
        if (!Objects.equals(preview.getActorUserId(), actorId)) {
            throw DashboardTemplateException.forbidden("PREVIEW_ACTOR_MISMATCH",
                    "Preview belongs to another actor");
        }
        if (!Objects.equals(preview.getTemplateId(), id)) {
            throw DashboardTemplateException.conflict("PREVIEW_TARGET_MISMATCH",
                    "Preview does not match template");
        }
        Instant now = Instant.now();
        if (preview.getExpiresAt().isBefore(now)) {
            throw DashboardTemplateException.conflict("TEMPLATE_PUBLISH_DRIFT",
                    "Publish preview has expired; re-run preview");
        }

        ObsDashboardTemplate template = lockTemplate(id);
        if (request.expectedPublishedVersion() != null
                && !Objects.equals(request.expectedPublishedVersion(), template.getPublishedVersion())) {
            throw DashboardTemplateException.conflict("TEMPLATE_PUBLISH_DRIFT",
                    "Published version drifted since preview");
        }
        if (request.draftRevision() != null
                && !Objects.equals(request.draftRevision(), template.getDraftRevision())) {
            throw DashboardTemplateException.conflict("TEMPLATE_PUBLISH_DRIFT",
                    "Draft revision drifted since preview");
        }

        // D09: verify ZERO drift across draftRevision, catalogVersion, capabilitySignature, accessRevision
        String currentCatalogVersion = catalog.catalogVersion();
        String currentCapabilitySignature = validator.computeCapabilitySignature();
        long currentAccessRevision = accessRevisionService.currentAccessRevision();
        String currentPayloadHash = sha256(template.getDraftPayloadJson() + "|" + template.getRequiredCapabilitiesJson());

        if (preview.getDraftRevision() != template.getDraftRevision()
                || !Objects.equals(preview.getPayloadHash(), currentPayloadHash)
                || !Objects.equals(preview.getCatalogVersion(), currentCatalogVersion)
                || !Objects.equals(preview.getCapabilitySignature(), currentCapabilitySignature)
                || preview.getAccessRevision() != currentAccessRevision) {
            throw DashboardTemplateException.conflict("TEMPLATE_PUBLISH_DRIFT",
                    "Draft, metric catalog, system capabilities, or access revision changed since preview",
                    Map.of("previewDraftRevision", preview.getDraftRevision(),
                            "currentDraftRevision", template.getDraftRevision(),
                            "previewAccessRevision", preview.getAccessRevision(),
                            "currentAccessRevision", currentAccessRevision));
        }

        DashboardTemplatePayload draft = readPayloadSafe(template.getDraftPayloadJson());
        List<String> templateCaps = readCapabilities(template.getRequiredCapabilitiesJson());
        ValidationReport stage1 = validator.validateStage1(draft, template.isSystemDefault(), templateCaps);
        List<TargetScopeCheck> boundTargets = collectBoundTargets(template.getId());
        ValidationReport stage2 = validator.validateStage2ForTargets(draft, templateCaps, boundTargets);

        List<ValidationIssue> allBlockers = new ArrayList<>(stage1.blockers());
        allBlockers.addAll(stage2.blockers());
        if (!allBlockers.isEmpty()) {
            throw DashboardTemplateException.badRequest("TEMPLATE_VALIDATION_BLOCKED",
                    "Template has validation blockers and cannot be published",
                    Map.of("blockers", allBlockers));
        }

        int nextVersion = template.getPublishedVersion() + 1;
        String actorName = actorName(actor);
        template.setPublishedVersion(nextVersion);
        template.setStatus(ObsDashboardTemplate.STATUS_PUBLISHED);
        template.setUpdatedBy(actorName);
        template.setUpdatedAt(now);
        templateRepository.saveAndFlush(template);

        versionRepository.saveAndFlush(ObsDashboardTemplateVersion.builder()
                .templateId(template.getId())
                .versionNo(nextVersion)
                .payloadJson(template.getDraftPayloadJson())
                .catalogVersion(currentCatalogVersion)
                .capabilitySignature(currentCapabilitySignature)
                .previewSummaryJson(preview.getSummaryJson())
                .publishedBy(actorName)
                .publishedAt(now)
                .build());

        TemplateImpactResponse impact = computeImpact(template);
        PublishResponse response = new PublishResponse(
                template.getId(),
                template.getCode(),
                nextVersion,
                template.getStatus(),
                impact.boundRoles().size(),
                impact.totalAffectedUsers(),
                currentCatalogVersion,
                currentCapabilitySignature,
                now);

        idempotencyRepository.saveAndFlush(ObsAccessIdempotency.builder()
                .requestId(requestId)
                .actorUserId(actorId)
                .operation(OP_TEMPLATE_PUBLISH)
                .targetId(String.valueOf(template.getId()))
                .payloadHash(publishPayloadHash)
                .responseJson(writeJson(response))
                .createdAt(now)
                .build());

        audit(actor, "DASHBOARD_TEMPLATE_PUBLISHED", template.getId(), "SUCCESS",
                Map.of("templateId", template.getId(),
                        "templateCode", template.getCode(),
                        "publishedVersion", nextVersion,
                        "impactCount", impact.totalAffectedUsers()),
                httpRequest);

        return response;
    }

    @Transactional(readOnly = true)
    public List<TemplateVersionResponse> listVersions(Long id) {
        requireTemplate(id);
        return versionRepository.findByTemplateIdOrderByVersionNoDesc(id).stream()
                .map(v -> new TemplateVersionResponse(
                        v.getId(),
                        v.getTemplateId(),
                        v.getVersionNo(),
                        readPayloadSafe(v.getPayloadJson()),
                        v.getCatalogVersion(),
                        v.getCapabilitySignature(),
                        v.getPublishedBy(),
                        v.getPublishedAt()))
                .toList();
    }

    /** Rollback creates a NEW immutable version rather than overwriting history (D10). */
    @Transactional
    public PublishResponse rollback(
            CurrentUserPrincipal actor,
            Long id,
            RollbackRequest request,
            HttpServletRequest httpRequest) {
        ensureDefaultTemplateMigrated();
        if (request == null || request.targetVersion() <= 0) {
            throw DashboardTemplateException.badRequest("TARGET_VERSION_REQUIRED", "Valid targetVersion is required");
        }
        ObsDashboardTemplate template = lockTemplate(id);
        if (request.expectedPublishedVersion() != null
                && !Objects.equals(request.expectedPublishedVersion(), template.getPublishedVersion())) {
            throw DashboardTemplateException.conflict("TEMPLATE_VERSION_CONFLICT",
                    "Published version changed; reload before rollback");
        }
        ObsDashboardTemplateVersion target = versionRepository
                .findByTemplateIdAndVersionNo(template.getId(), request.targetVersion())
                .orElseThrow(() -> DashboardTemplateException.notFound("TEMPLATE_VERSION_NOT_FOUND",
                        "Version not found: " + request.targetVersion()));

        DashboardTemplatePayload targetPayload = readPayloadSafe(target.getPayloadJson());
        List<String> templateCaps = readCapabilities(template.getRequiredCapabilitiesJson());
        ValidationReport stage1 = validator.validateStage1(targetPayload, template.isSystemDefault(), templateCaps);
        if (!stage1.valid()) {
            throw DashboardTemplateException.badRequest("TEMPLATE_VALIDATION_BLOCKED",
                    "Target rollback version fails validation",
                    Map.of("blockers", stage1.blockers()));
        }

        Instant now = Instant.now();
        String actorName = actorName(actor);
        int nextVersion = template.getPublishedVersion() + 1;
        String currentCatalogVersion = catalog.catalogVersion();
        String currentCapabilitySignature = validator.computeCapabilitySignature();

        template.setDraftPayloadJson(target.getPayloadJson());
        template.setDraftRevision(template.getDraftRevision() + 1);
        template.setPublishedVersion(nextVersion);
        template.setStatus(ObsDashboardTemplate.STATUS_PUBLISHED);
        template.setUpdatedBy(actorName);
        template.setUpdatedAt(now);
        templateRepository.saveAndFlush(template);

        versionRepository.saveAndFlush(ObsDashboardTemplateVersion.builder()
                .templateId(template.getId())
                .versionNo(nextVersion)
                .payloadJson(target.getPayloadJson())
                .catalogVersion(currentCatalogVersion)
                .capabilitySignature(currentCapabilitySignature)
                .previewSummaryJson("{\"rollbackFromVersion\":" + target.getVersionNo() + "}")
                .publishedBy(actorName)
                .publishedAt(now)
                .build());

        TemplateImpactResponse impact = computeImpact(template);
        audit(actor, "DASHBOARD_TEMPLATE_ROLLED_BACK", template.getId(), "SUCCESS",
                Map.of("templateId", template.getId(),
                        "templateCode", template.getCode(),
                        "targetVersion", target.getVersionNo(),
                        "publishedVersion", nextVersion,
                        "impactCount", impact.totalAffectedUsers()),
                httpRequest);

        return new PublishResponse(
                template.getId(),
                template.getCode(),
                nextVersion,
                template.getStatus(),
                impact.boundRoles().size(),
                impact.totalAffectedUsers(),
                currentCatalogVersion,
                currentCapabilitySignature,
                now);
    }

    @Transactional(readOnly = true)
    public TemplateImpactResponse getImpact(Long id) {
        ObsDashboardTemplate template = requireTemplate(id);
        return computeImpact(template);
    }

    @Transactional
    public TemplateSummaryResponse disableTemplate(
            CurrentUserPrincipal actor,
            Long id,
            DisableRequest request,
            HttpServletRequest httpRequest) {
        ensureDefaultTemplateMigrated();
        ObsDashboardTemplate template = lockTemplate(id);
        if (template.isSystemDefault() || ObsDashboardTemplate.DEFAULT_CODE.equals(template.getCode())) {
            throw DashboardTemplateException.conflict("DEFAULT_TEMPLATE_PROTECTED",
                    "System default template cannot be disabled");
        }
        if (request != null && request.expectedVersion() != null) {
            checkExpectedVersion(template.getVersion(), request.expectedVersion());
        }
        TemplateImpactResponse impact = computeImpact(template);
        template.setStatus(ObsDashboardTemplate.STATUS_DISABLED);
        template.setUpdatedBy(actorName(actor));
        template.setUpdatedAt(Instant.now());
        ObsDashboardTemplate saved = templateRepository.saveAndFlush(template);

        audit(actor, "DASHBOARD_TEMPLATE_DISABLED", saved.getId(), "SUCCESS",
                Map.of("templateId", saved.getId(),
                        "templateCode", saved.getCode(),
                        "impactCount", impact.totalAffectedUsers()),
                httpRequest);
        return toSummary(saved);
    }

    @Transactional
    public void deleteTemplate(CurrentUserPrincipal actor, Long id, HttpServletRequest httpRequest) {
        ensureDefaultTemplateMigrated();
        ObsDashboardTemplate template = lockTemplate(id);
        if (template.isSystemDefault() || ObsDashboardTemplate.DEFAULT_CODE.equals(template.getCode())) {
            throw DashboardTemplateException.conflict("DEFAULT_TEMPLATE_PROTECTED",
                    "System default template cannot be deleted");
        }
        long roleCount = roleBindingRepository.countByTemplateId(template.getId());
        long userCount = userBindingRepository.countByTemplateId(template.getId());
        if (roleCount > 0 || userCount > 0) {
            throw DashboardTemplateException.conflict("TEMPLATE_REFERENCED",
                    "Template has active bindings and cannot be deleted");
        }
        previewRepository.deleteByTemplateId(template.getId());
        templateRepository.delete(template);
        templateRepository.flush();
        audit(actor, "DASHBOARD_TEMPLATE_DELETED", id, "SUCCESS",
                Map.of("templateId", id, "templateCode", template.getCode()), httpRequest);
    }

    @Transactional(readOnly = true)
    public BindingsListResponse listBindings() {
        return listBindings(null);
    }

    @Transactional(readOnly = true)
    public BindingsListResponse listBindings(CurrentUserPrincipal actor) {
        Set<String> visibleSystems = (actor != null && delegationGuard != null)
                ? delegationGuard.visibleAdminReadSystems(actor)
                : null;
        if (visibleSystems != null && visibleSystems.isEmpty()) {
            return new BindingsListResponse(List.of(), List.of());
        }

        Map<Long, ObsDashboardTemplate> templatesById = templateRepository.findAll().stream()
                .collect(Collectors.toMap(ObsDashboardTemplate::getId, t -> t));
        Map<Long, AuthRole> rolesById = roleRepository.findAll().stream()
                .collect(Collectors.toMap(AuthRole::getId, r -> r));
        Map<Long, AuthUser> usersById = userRepository.findAll().stream()
                .collect(Collectors.toMap(AuthUser::getId, u -> u));

        List<BindingItemResponse> roleBindings = roleBindingRepository.findAll().stream()
                .filter(b -> {
                    if (visibleSystems == null) {
                        return true;
                    }
                    Set<String> roleSystems = roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(b.getRoleId()).stream()
                            .map(ObsRoleSystemScope::getSystemKey)
                            .collect(Collectors.toSet());
                    return !roleSystems.isEmpty() && visibleSystems.containsAll(roleSystems);
                })
                .sorted(Comparator.comparingInt(ObsRoleDashboardBinding::getPriority).reversed()
                        .thenComparing(ObsRoleDashboardBinding::getRoleId))
                .map(b -> {
                    AuthRole role = rolesById.get(b.getRoleId());
                    ObsDashboardTemplate tpl = templatesById.get(b.getTemplateId());
                    return new BindingItemResponse(
                            "role",
                            b.getRoleId(),
                            role == null ? null : role.getCode(),
                            role == null ? null : role.getName(),
                            b.getTemplateId(),
                            tpl == null ? null : tpl.getCode(),
                            tpl == null ? null : tpl.getNameZh(),
                            tpl == null ? null : tpl.getNameEn(),
                            tpl == null ? null : tpl.getStatus(),
                            b.getPriority(),
                            b.getVersion(),
                            b.getUpdatedBy(),
                            b.getUpdatedAt());
                }).toList();

        List<BindingItemResponse> userBindings = userBindingRepository.findAll().stream()
                .filter(b -> {
                    if (visibleSystems == null) {
                        return true;
                    }
                    AuthUser user = usersById.get(b.getUserId());
                    if (user == null) {
                        return false;
                    }
                    Set<String> userSystems = pairedAccessService.resolveEntity(user).visibleSystemsUnion();
                    return !userSystems.isEmpty() && visibleSystems.containsAll(userSystems);
                })
                .sorted(Comparator.comparing(ObsUserDashboardBinding::getUserId))
                .map(b -> {
                    AuthUser user = usersById.get(b.getUserId());
                    ObsDashboardTemplate tpl = templatesById.get(b.getTemplateId());
                    return new BindingItemResponse(
                            "user",
                            b.getUserId(),
                            user == null ? null : user.getUsername(),
                            user == null ? null : user.getDisplayName(),
                            b.getTemplateId(),
                            tpl == null ? null : tpl.getCode(),
                            tpl == null ? null : tpl.getNameZh(),
                            tpl == null ? null : tpl.getNameEn(),
                            tpl == null ? null : tpl.getStatus(),
                            null,
                            b.getVersion(),
                            b.getUpdatedBy(),
                            b.getUpdatedAt());
                }).toList();

        return new BindingsListResponse(roleBindings, userBindings);
    }

    @Transactional
    public BindingItemResponse putBinding(
            CurrentUserPrincipal actor,
            String kind,
            Long targetId,
            PutBindingRequest request,
            HttpServletRequest httpRequest) {
        ensureDefaultTemplateMigrated();
        if (request == null || request.templateId() == null) {
            throw DashboardTemplateException.badRequest("TEMPLATE_ID_REQUIRED",
                    "templateId is required; use DELETE to unbind explicitly");
        }
        String normalizedKind = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if (!"role".equals(normalizedKind) && !"user".equals(normalizedKind)) {
            throw DashboardTemplateException.badRequest("INVALID_BINDING_KIND",
                    "Binding kind must be 'role' or 'user'");
        }
        ObsDashboardTemplate template = requireTemplate(request.templateId());
        if (!ObsDashboardTemplate.STATUS_PUBLISHED.equals(template.getStatus()) || template.getPublishedVersion() <= 0) {
            throw DashboardTemplateException.conflict("TEMPLATE_NOT_PUBLISHED",
                    "Only published templates can be bound");
        }
        DashboardTemplatePayload publishedPayload = readPublishedPayload(template)
                .orElseThrow(() -> DashboardTemplateException.conflict("TEMPLATE_NOT_PUBLISHED",
                        "Published template payload is missing"));
        List<String> templateCaps = readCapabilities(template.getRequiredCapabilitiesJson());

        Instant now = Instant.now();
        String actorName = actorName(actor);

        if ("role".equals(normalizedKind)) {
            int priority = request.priority() == null ? 0 : request.priority();
            if (priority < 0) {
                throw DashboardTemplateException.badRequest("INVALID_PRIORITY",
                        "Role binding priority must be non-negative");
            }
            AuthRole role = roleRepository.findById(targetId)
                    .orElseThrow(() -> DashboardTemplateException.notFound("ROLE_NOT_FOUND",
                            "Role not found: " + targetId));

            Set<String> roleSystems = roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId()).stream()
                    .map(ObsRoleSystemScope::getSystemKey)
                    .collect(Collectors.toCollection(TreeSet::new));
            assertCanManageRoleBinding(actor, role, roleSystems, httpRequest);

            // D07: Stage-2 target compatibility validation (role systems + role members)
            List<TargetScopeCheck> targets = new ArrayList<>();
            targets.add(new TargetScopeCheck("role#" + role.getId(), roleSystems));
            ValidationReport stage2 = validator.validateStage2ForTargets(publishedPayload, templateCaps, targets);
            if (!stage2.valid()) {
                throw DashboardTemplateException.badRequest("BINDING_INCOMPATIBLE_WITH_TARGET",
                        "Template is incompatible with target role's authorized systems",
                        Map.of("blockers", stage2.blockers()));
            }

            ObsRoleDashboardBinding binding = roleBindingRepository.findByRoleId(role.getId())
                    .orElseGet(() -> ObsRoleDashboardBinding.builder().roleId(role.getId()).build());
            if (binding.getId() != null && request.expectedRevision() != null) {
                checkExpectedVersion(binding.getVersion(), request.expectedRevision());
            }
            binding.setTemplateId(template.getId());
            binding.setPriority(priority);
            binding.setUpdatedBy(actorName);
            binding.setUpdatedAt(now);
            ObsRoleDashboardBinding saved = roleBindingRepository.saveAndFlush(binding);

            audit(actor, "DASHBOARD_BINDING_UPDATED", saved.getId(), "SUCCESS",
                    Map.of("bindingKind", "ROLE",
                            "templateId", template.getId(),
                            "templateCode", template.getCode(),
                            "priority", priority),
                    httpRequest);

            return new BindingItemResponse(
                    "role", role.getId(), role.getCode(), role.getName(),
                    template.getId(), template.getCode(), template.getNameZh(), template.getNameEn(),
                    template.getStatus(), saved.getPriority(), saved.getVersion(),
                    saved.getUpdatedBy(), saved.getUpdatedAt());
        } else {
            AuthUser user = userRepository.findById(targetId)
                    .orElseThrow(() -> DashboardTemplateException.notFound("USER_NOT_FOUND",
                            "User not found: " + targetId));

            assertCanManageUserBinding(actor, user, httpRequest);

            // D07: Stage-2 target compatibility validation for user (without leaking unauthorized systems)
            Set<String> userSystems = resolveUserDashboardSystems(user.getId());
            ValidationReport stage2 = validator.validateStage2ForTargets(
                    publishedPayload, templateCaps,
                    List.of(new TargetScopeCheck("user#" + user.getId(), userSystems)));
            if (!stage2.valid()) {
                throw DashboardTemplateException.badRequest("BINDING_INCOMPATIBLE_WITH_TARGET",
                        "Template is incompatible with target user's authorized systems",
                        Map.of("blockers", stage2.blockers()));
            }

            ObsUserDashboardBinding binding = userBindingRepository.findByUserId(user.getId())
                    .orElseGet(() -> ObsUserDashboardBinding.builder().userId(user.getId()).build());
            if (binding.getId() != null && request.expectedRevision() != null) {
                checkExpectedVersion(binding.getVersion(), request.expectedRevision());
            }
            binding.setTemplateId(template.getId());
            binding.setUpdatedBy(actorName);
            binding.setUpdatedAt(now);
            ObsUserDashboardBinding saved = userBindingRepository.saveAndFlush(binding);

            audit(actor, "DASHBOARD_BINDING_UPDATED", saved.getId(), "SUCCESS",
                    Map.of("bindingKind", "USER",
                            "templateId", template.getId(),
                            "templateCode", template.getCode(),
                            "targetUserId", user.getId()),
                    httpRequest);

            return new BindingItemResponse(
                    "user", user.getId(), user.getUsername(), user.getDisplayName(),
                    template.getId(), template.getCode(), template.getNameZh(), template.getNameEn(),
                    template.getStatus(), null, saved.getVersion(),
                    saved.getUpdatedBy(), saved.getUpdatedAt());
        }
    }

    @Transactional
    public void deleteBinding(
            CurrentUserPrincipal actor,
            String kind,
            Long targetId,
            HttpServletRequest httpRequest) {
        String normalizedKind = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if ("role".equals(normalizedKind)) {
            roleRepository.findById(targetId).ifPresent(role -> {
                Set<String> roleSystems = roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId()).stream()
                        .map(ObsRoleSystemScope::getSystemKey)
                        .collect(Collectors.toCollection(TreeSet::new));
                assertCanManageRoleBinding(actor, role, roleSystems, httpRequest);
            });
            roleBindingRepository.deleteByRoleId(targetId);
            roleBindingRepository.flush();
            audit(actor, "DASHBOARD_BINDING_DELETED", targetId, "SUCCESS",
                    Map.of("bindingKind", "ROLE"), httpRequest);
        } else if ("user".equals(normalizedKind)) {
            userRepository.findById(targetId).ifPresent(user ->
                    assertCanManageUserBinding(actor, user, httpRequest));
            userBindingRepository.deleteByUserId(targetId);
            userBindingRepository.flush();
            audit(actor, "DASHBOARD_BINDING_DELETED", targetId, "SUCCESS",
                    Map.of("bindingKind", "USER", "targetUserId", targetId), httpRequest);
        } else {
            throw DashboardTemplateException.badRequest("INVALID_BINDING_KIND",
                    "Binding kind must be 'role' or 'user'");
        }
    }

    private void assertCanManageRoleBinding(CurrentUserPrincipal actor,
                                            AuthRole role,
                                            Set<String> roleSystems,
                                            HttpServletRequest httpRequest) {
        if (actor == null || delegationGuard == null || delegationGuard.isSuperAdmin(actor)) {
            return;
        }
        delegationGuard.assertCanModifyRole(actor, role, httpRequest);
        String targetId = role.getId() == null ? null : String.valueOf(role.getId());
        if (roleSystems == null || roleSystems.isEmpty()) {
            delegationGuard.assertSuperAdmin(actor, "AUTH_ROLE", targetId, httpRequest);
        } else {
            delegationGuard.assertCanDelegateSystems(actor, roleSystems, "AUTH_ROLE", targetId, httpRequest);
        }
    }

    private void assertCanManageUserBinding(CurrentUserPrincipal actor,
                                            AuthUser user,
                                            HttpServletRequest httpRequest) {
        if (actor == null || delegationGuard == null || delegationGuard.isSuperAdmin(actor)) {
            return;
        }
        delegationGuard.assertCanManageTargetUser(actor, user, httpRequest);
        Set<String> userSystems = pairedAccessService.resolveEntity(user).visibleSystemsUnion();
        if (!userSystems.isEmpty()) {
            String targetId = user.getId() == null ? null : String.valueOf(user.getId());
            delegationGuard.assertCanDelegateSystems(actor, userSystems, "AUTH_USER", targetId, httpRequest);
        }
    }

    /** Backwards-compatible internal overload (unscoped; never bound to HTTP). */
    @Transactional(readOnly = true)
    public List<SystemCapabilityResponse> listSystemCapabilities(String systemKey) {
        List<ObsSystemCapability> rows = (systemKey == null || systemKey.isBlank())
                ? capabilityRepository.findAllByOrderBySystemKeyAscCapabilityCodeAsc()
                : capabilityRepository.findBySystemKeyOrderByCapabilityCodeAsc(systemKey.trim());
        return rows.stream().map(this::toCapabilityResponse).toList();
    }

    /**
     * Operation-scoped system capability query (R3):
     * - Restricts strictly to systems visible under OBS_DISPLAY_CONFIG_READ or OBS_DASHBOARD_READ.
     * - Rejects unauthorized explicit systemKey with 403 (never leaking existence).
     * - Redacts admin evidenceRef PER ROW based on whether actor holds OBS_DISPLAY_CONFIG_READ on THAT row's system.
     */
    @Transactional(readOnly = true)
    public List<SystemCapabilityResponse> listSystemCapabilities(CurrentUserPrincipal actor, String systemKey) {
        if (actor == null) {
            throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        Set<String> allowedSystems = systemScopeService.visibleSystemKeysForAnyPermission(
                actor, List.of(PermissionCodes.OBS_DISPLAY_CONFIG_READ, PermissionCodes.OBS_DASHBOARD_READ));
        boolean isSuperAdmin = isLiveSuperAdmin(actor);
        Set<String> configReadSystems = isSuperAdmin
                ? Set.of()
                : systemScopeService.visibleSystemKeys(actor, PermissionCodes.OBS_DISPLAY_CONFIG_READ);

        List<ObsSystemCapability> rows;
        if (systemKey != null && !systemKey.isBlank()) {
            String requested = systemKey.trim();
            if (!allowedSystems.contains(requested)) {
                throw new org.springframework.security.access.AccessDeniedException("SYSTEM_SCOPE_DENIED");
            }
            rows = capabilityRepository.findBySystemKeyOrderByCapabilityCodeAsc(requested);
        } else {
            if (allowedSystems.isEmpty()) {
                return List.of();
            }
            rows = capabilityRepository.findAllByOrderBySystemKeyAscCapabilityCodeAsc().stream()
                    .filter(row -> allowedSystems.contains(row.getSystemKey()))
                    .toList();
        }
        return rows.stream()
                .map(row -> (isSuperAdmin || configReadSystems.contains(row.getSystemKey()))
                        ? toCapabilityResponse(row)
                        : toRedactedCapabilityResponse(row))
                .toList();
    }

    private SystemCapabilityResponse toRedactedCapabilityResponse(ObsSystemCapability row) {
        return new SystemCapabilityResponse(
                row.getId(),
                row.getSystemKey(),
                row.getCapabilityCode(),
                row.getCapabilityVersion(),
                row.getSupportStatus(),
                null,
                null,
                null,
                row.getUpdatedAt());
    }

    @Transactional
    public List<SystemCapabilityResponse> upsertSystemCapabilities(
            CurrentUserPrincipal actor,
            String systemKey,
            UpsertSystemCapabilitiesRequest request,
            HttpServletRequest httpRequest) {
        if (actor == null) {
            throw new AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        if (systemKey == null || systemKey.isBlank()) {
            throw DashboardTemplateException.badRequest("SYSTEM_KEY_REQUIRED", "systemKey is required");
        }
        String key = systemKey.trim();
        Set<String> writableSystems = systemScopeService.visibleSystemKeysForAnyPermission(
                actor, List.of(PermissionCodes.OBS_SETTINGS_WRITE, PermissionCodes.OBS_DISPLAY_CONFIG_WRITE));
        if (!writableSystems.contains(key)) {
            throw new AccessDeniedException("SYSTEM_SCOPE_DENIED");
        }
        boolean registered = systemDirectory.systems().stream()
                .anyMatch(s -> key.equals(s.systemKey()));
        if (!registered) {
            throw DashboardTemplateException.notFound("SYSTEM_NOT_FOUND", "Unknown systemKey: " + key);
        }
        if (request == null || request.capabilities() == null) {
            throw DashboardTemplateException.badRequest("CAPABILITIES_REQUIRED", "capabilities list is required");
        }

        Instant now = Instant.now();
        List<SystemCapabilityResponse> savedList = new ArrayList<>();
        for (SystemCapabilityItem item : request.capabilities()) {
            if (item == null || item.capabilityCode() == null || item.capabilityCode().isBlank()) {
                throw DashboardTemplateException.badRequest("CAPABILITY_CODE_REQUIRED", "capabilityCode is required");
            }
            String capCode = item.capabilityCode().trim();
            String capVersion = (item.capabilityVersion() == null || item.capabilityVersion().isBlank())
                    ? "1.0" : item.capabilityVersion().trim();
            String status = (item.supportStatus() == null || item.supportStatus().isBlank())
                    ? ObsSystemCapability.STATUS_SUPPORTED
                    : item.supportStatus().trim().toUpperCase(Locale.ROOT);
            if (!Set.of(ObsSystemCapability.STATUS_SUPPORTED,
                    ObsSystemCapability.STATUS_UNSUPPORTED,
                    ObsSystemCapability.STATUS_UNKNOWN).contains(status)) {
                throw DashboardTemplateException.badRequest("INVALID_SUPPORT_STATUS",
                        "Unsupported capability status: " + status);
            }

            ObsSystemCapability entity = capabilityRepository
                    .findBySystemKeyAndCapabilityCodeAndCapabilityVersion(key, capCode, capVersion)
                    .orElseGet(() -> ObsSystemCapability.builder()
                            .systemKey(key)
                            .capabilityCode(capCode)
                            .capabilityVersion(capVersion)
                            .build());
            entity.setSupportStatus(status);
            entity.setEvidenceRef(trimOrNull(item.evidenceRef(), 256));
            entity.setEffectiveFrom(item.effectiveFrom());
            entity.setEffectiveTo(item.effectiveTo());
            entity.setUpdatedAt(now);
            ObsSystemCapability saved = capabilityRepository.saveAndFlush(entity);
            savedList.add(toCapabilityResponse(saved));

            audit(actor, "SYSTEM_CAPABILITY_UPDATED", saved.getId(), "SUCCESS",
                    Map.of("systemKey", key, "capabilityCode", capCode), httpRequest);
        }
        return savedList;
    }

    /**
     * Runtime resolution of current user's effective dashboard layout (87 §5.1, D02/D03/D08/D12).
     * Never accepts targetUserId or forced templateId from client.
     */
    @Transactional
    public EffectiveDashboardResponse resolveEffective(
            CurrentUserPrincipal principal,
            SystemScopeRequestParser.ParsedScopeRequest scopeRequest,
            HttpServletRequest httpRequest) {
        ensureDefaultTemplateMigrated();
        if (principal == null) {
            throw new AccessDeniedException("AUTH_REQUIRED");
        }

        Set<String> metricsVisibleSystems = systemScopeService.visibleSystemKeys(
                principal, PermissionCodes.OBS_METRICS_READ);
        boolean hasMetricsScope = !metricsVisibleSystems.isEmpty();
        long accessRevision = accessRevisionService.currentAccessRevision();

        List<String> appliedSystems = List.of();
        String scopeKind = "NONE";
        String scopeRevision = "";

        if (hasMetricsScope) {
            try {
                SystemQueryScope resolvedScope = systemScopeService.resolveScopeForOperations(
                        scopeRequest,
                        Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ),
                        principal,
                        httpRequest);
                appliedSystems = resolvedScope.readableSystemKeys();
                scopeKind = resolvedScope.scopeKind();
                scopeRevision = resolvedScope.scopeRevision();
            } catch (AccessDeniedException ex) {
                boolean explicitSelection = scopeRequest != null
                        && scopeRequest.kind() != SystemScopeRequestParser.ScopeSelectionKind.AUTHORIZED_SET;
                if (explicitSelection || !"NO_SYSTEM_SCOPE".equals(ex.getMessage())) {
                    throw ex;
                }
                appliedSystems = List.of();
                scopeKind = "AUTHORIZED_SET";
            }
        }
        boolean metricsReadable = !appliedSystems.isEmpty() && metricsVisibleSystems.containsAll(appliedSystems);
        Set<String> insightVisibleSystems = systemScopeService.visibleSystemKeys(
                principal, PermissionCodes.OBS_INSIGHT_READ);
        boolean insightReadable = !appliedSystems.isEmpty() && insightVisibleSystems.containsAll(appliedSystems);

        ResolvedTemplateChoice choice = resolveTemplateForUser(principal.getUserId());
        RuntimeEvaluationResult runtimeEval = validator.evaluateRuntime(
                choice.payload(), choice.requiredCapabilities(), appliedSystems);

        DashboardTemplatePayload fallbackDefaultLayout = null;
        if (!runtimeEval.pageCompatible()) {
            fallbackDefaultLayout = loadDefaultLayoutOrEmpty();
        }

        return new EffectiveDashboardResponse(
                choice.templateId(),
                choice.templateCode(),
                choice.nameZh(),
                choice.nameEn(),
                choice.publishedVersion(),
                choice.bindingSourceKind(),
                choice.fallbackReason(),
                choice.adminWarning(),
                appliedSystems,
                scopeKind,
                scopeRevision,
                accessRevision,
                metricsReadable,
                insightReadable,
                runtimeEval.pageCompatible(),
                runtimeEval.pageIncompatibilityReason(),
                choice.payload(),
                fallbackDefaultLayout,
                runtimeEval.cardEvaluations());
    }

    /**
     * Resolves whether a user's effective template is non-default (used by legacy DisplayConfigController).
     */
    @Transactional
    public ResolvedTemplateChoice resolveEffectiveTemplateOnly(Long userId) {
        ensureDefaultTemplateMigrated();
        return resolveTemplateForUser(userId);
    }

    /**
     * Exact priority order (87 §5.1, D02, D03):
     * 1. User explicit override -> USER_OVERRIDE (if disabled/broken -> DEACTIVATED_FALLBACK_DEFAULT, no recursion!)
     * 2. Highest priority role binding -> ROLE_BINDING (same-template tie merges; different-template tie -> CONFLICT_FALLBACK_DEFAULT)
     * 3. System default -> SYSTEM_DEFAULT
     * 4. Corrupted default -> SAFE_EMPTY_FALLBACK (never borrows another template)
     */
    private ResolvedTemplateChoice resolveTemplateForUser(Long userId) {
        // 1. User explicit override
        if (userId != null) {
            Optional<ObsUserDashboardBinding> userBinding = userBindingRepository.findByUserId(userId);
            if (userBinding.isPresent()) {
                Optional<ResolvedTemplateChoice> resolved = tryLoadPublishedChoice(
                        userBinding.get().getTemplateId(), "USER_OVERRIDE");
                if (resolved.isPresent()) {
                    return resolved.get();
                }
                // Disabled or broken user override -> immediately fall back to default, do NOT recurse to roles!
                return fallbackToDefault("DEACTIVATED_FALLBACK_DEFAULT",
                        "USER_OVERRIDE_INACTIVE_OR_INVALID", null);
            }

            // 2. Role bindings
            Optional<AuthUser> userOpt = userRepository.findById(userId);
            if (userOpt.isPresent() && userOpt.get().getRoles() != null && !userOpt.get().getRoles().isEmpty()) {
                Map<Long, AuthRole> roleMap = userOpt.get().getRoles().stream()
                        .collect(Collectors.toMap(AuthRole::getId, r -> r));
                List<ObsRoleDashboardBinding> roleBindings = roleBindingRepository.findByRoleIdIn(roleMap.keySet());
                if (!roleBindings.isEmpty()) {
                    int maxPriority = roleBindings.stream()
                            .mapToInt(ObsRoleDashboardBinding::getPriority)
                            .max()
                            .orElse(0);
                    List<ObsRoleDashboardBinding> topBindings = roleBindings.stream()
                            .filter(b -> b.getPriority() == maxPriority)
                            .toList();
                    Set<Long> distinctTemplateIds = topBindings.stream()
                            .map(ObsRoleDashboardBinding::getTemplateId)
                            .collect(Collectors.toCollection(LinkedHashSet::new));
                    if (distinctTemplateIds.size() > 1) {
                        String conflictingRoles = topBindings.stream()
                                .map(b -> roleMap.get(b.getRoleId()))
                                .filter(Objects::nonNull)
                                .map(AuthRole::getCode)
                                .sorted()
                                .collect(Collectors.joining(","));
                        String warning = "Conflicting role dashboard bindings at priority " + maxPriority
                                + " for roles: " + conflictingRoles;
                        return fallbackToDefault("CONFLICT_FALLBACK_DEFAULT",
                                "ROLE_PRIORITY_CONFLICT", warning);
                    }
                    Long winnerTemplateId = distinctTemplateIds.iterator().next();
                    Optional<ResolvedTemplateChoice> resolved = tryLoadPublishedChoice(
                            winnerTemplateId, "ROLE_BINDING");
                    if (resolved.isPresent()) {
                        return resolved.get();
                    }
                    return fallbackToDefault("DEACTIVATED_FALLBACK_DEFAULT",
                            "ROLE_BINDING_INACTIVE_OR_INVALID", null);
                }
            }
        }

        // 3. System default
        return fallbackToDefault("SYSTEM_DEFAULT", null, null);
    }

    private Optional<ResolvedTemplateChoice> tryLoadPublishedChoice(Long templateId, String sourceKind) {
        if (templateId == null) {
            return Optional.empty();
        }
        Optional<ObsDashboardTemplate> tplOpt = templateRepository.findById(templateId);
        if (tplOpt.isEmpty()) {
            return Optional.empty();
        }
        ObsDashboardTemplate tpl = tplOpt.get();
        if (!ObsDashboardTemplate.STATUS_PUBLISHED.equals(tpl.getStatus()) || tpl.getPublishedVersion() <= 0) {
            return Optional.empty();
        }
        Optional<DashboardTemplatePayload> payloadOpt = readPublishedPayload(tpl);
        if (payloadOpt.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new ResolvedTemplateChoice(
                tpl.getId(),
                tpl.getCode(),
                tpl.getNameZh(),
                tpl.getNameEn(),
                tpl.getPublishedVersion(),
                sourceKind,
                null,
                null,
                readCapabilities(tpl.getRequiredCapabilitiesJson()),
                payloadOpt.get(),
                tpl.isSystemDefault()));
    }

    private ResolvedTemplateChoice fallbackToDefault(
            String bindingSourceKind,
            String fallbackReason,
            String adminWarning) {
        Optional<ObsDashboardTemplate> defaultOpt = templateRepository.findByCode(ObsDashboardTemplate.DEFAULT_CODE);
        if (defaultOpt.isPresent()) {
            ObsDashboardTemplate def = defaultOpt.get();
            if (ObsDashboardTemplate.STATUS_PUBLISHED.equals(def.getStatus()) && def.getPublishedVersion() > 0) {
                Optional<DashboardTemplatePayload> payloadOpt = readPublishedPayload(def);
                if (payloadOpt.isPresent()) {
                    return new ResolvedTemplateChoice(
                            def.getId(),
                            def.getCode(),
                            def.getNameZh(),
                            def.getNameEn(),
                            def.getPublishedVersion(),
                            bindingSourceKind,
                            fallbackReason,
                            adminWarning,
                            List.of(),
                            payloadOpt.get(),
                            true);
                }
            }
        }
        // D03: corrupted default -> safe empty layout, NEVER borrow another user's/role's template!
        return new ResolvedTemplateChoice(
                defaultOpt.map(ObsDashboardTemplate::getId).orElse(null),
                ObsDashboardTemplate.DEFAULT_CODE,
                "默认驾驶舱",
                "Default dashboard",
                0,
                "SAFE_EMPTY_FALLBACK",
                "DEFAULT_TEMPLATE_CORRUPTED",
                adminWarning,
                List.of(),
                DashboardTemplatePayload.empty(),
                true);
    }

    private DashboardTemplatePayload loadDefaultLayoutOrEmpty() {
        return templateRepository.findByCode(ObsDashboardTemplate.DEFAULT_CODE)
                .filter(t -> ObsDashboardTemplate.STATUS_PUBLISHED.equals(t.getStatus()) && t.getPublishedVersion() > 0)
                .flatMap(this::readPublishedPayload)
                .orElseGet(DashboardTemplatePayload::empty);
    }

    private boolean isLiveSuperAdmin(CurrentUserPrincipal actor) {
        if (actor == null) {
            return false;
        }
        PairedAccessService.EffectiveAccessResolution live = pairedAccessService.resolve(actor);
        if (live.username() != null) {
            return live.enabled() && live.roleCodes().contains(PairedAccessService.SUPER_ADMIN_ROLE);
        }
        return actor.getRoleCodes().contains(SystemScopeService.ADMIN_ROLE);
    }

    private Set<String> actorReadableSystems(CurrentUserPrincipal actor) {
        if (actor == null) {
            return Set.of();
        }
        if (isLiveSuperAdmin(actor)) {
            return systemDirectory.systems().stream()
                    .filter(s -> s.status() == null || "ACTIVE".equalsIgnoreCase(s.status()))
                    .map(com.observability.ingest.RegisteredSystem::systemKey)
                    .collect(Collectors.toCollection(TreeSet::new));
        }
        Set<String> dash = systemScopeService.visibleSystemKeys(actor, PermissionCodes.OBS_DASHBOARD_READ);
        Set<String> metrics = systemScopeService.visibleSystemKeys(actor, PermissionCodes.OBS_METRICS_READ);
        if (!dash.isEmpty() && !metrics.isEmpty()) {
            Set<String> inter = new TreeSet<>(dash);
            inter.retainAll(metrics);
            return inter;
        }
        if (!dash.isEmpty()) {
            return new TreeSet<>(dash);
        }
        Set<String> displayAdmin = systemScopeService.visibleSystemKeys(actor, PermissionCodes.OBS_DISPLAY_CONFIG_READ);
        if (!displayAdmin.isEmpty()) {
            return new TreeSet<>(displayAdmin);
        }
        return Set.of();
    }

    private Set<String> resolveUserDashboardSystems(Long userId) {
        Optional<AuthUser> userOpt = userRepository.findById(userId);
        if (userOpt.isEmpty()) {
            return Set.of();
        }
        AuthUser user = userOpt.get();
        PairedAccessService.EffectiveAccessResolution res = pairedAccessService.resolveEntity(user);
        List<String> dash = res.systemsByPermission().getOrDefault(PermissionCodes.OBS_DASHBOARD_READ, List.of());
        List<String> metrics = res.systemsByPermission().getOrDefault(PermissionCodes.OBS_METRICS_READ, List.of());
        if (!dash.isEmpty() && !metrics.isEmpty()) {
            Set<String> inter = new TreeSet<>(dash);
            inter.retainAll(metrics);
            return inter;
        }
        if (!dash.isEmpty()) {
            return new TreeSet<>(dash);
        }
        if (!metrics.isEmpty()) {
            return new TreeSet<>(metrics);
        }
        return Set.of();
    }

    private List<TargetScopeCheck> collectBoundTargets(Long templateId) {
        List<TargetScopeCheck> targets = new ArrayList<>();
        for (ObsRoleDashboardBinding rb : roleBindingRepository.findByTemplateId(templateId)) {
            Set<String> roleSystems = roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(rb.getRoleId()).stream()
                    .map(ObsRoleSystemScope::getSystemKey)
                    .collect(Collectors.toCollection(TreeSet::new));
            targets.add(new TargetScopeCheck("role#" + rb.getRoleId(), roleSystems));
        }
        for (ObsUserDashboardBinding ub : userBindingRepository.findByTemplateId(templateId)) {
            targets.add(new TargetScopeCheck("user#" + ub.getUserId(), resolveUserDashboardSystems(ub.getUserId())));
        }
        return targets;
    }

    private TemplateImpactResponse computeImpact(ObsDashboardTemplate template) {
        List<ObsRoleDashboardBinding> roleBindings = roleBindingRepository.findByTemplateId(template.getId());
        List<ObsUserDashboardBinding> userBindings = userBindingRepository.findByTemplateId(template.getId());
        Set<Long> uniqueAffectedUserIds = new LinkedHashSet<>();

        List<BoundRoleSummary> boundRoles = new ArrayList<>();
        for (ObsRoleDashboardBinding rb : roleBindings) {
            Optional<AuthRole> roleOpt = roleRepository.findById(rb.getRoleId());
            if (roleOpt.isPresent()) {
                AuthRole role = roleOpt.get();
                List<AuthUser> members = userRepository.findUsersByRoleId(role.getId());
                for (AuthUser member : members) {
                    uniqueAffectedUserIds.add(member.getId());
                }
                boundRoles.add(new BoundRoleSummary(
                        role.getId(), role.getCode(), role.getName(), rb.getPriority(), members.size()));
            }
        }

        List<BoundUserSummary> boundUsers = new ArrayList<>();
        for (ObsUserDashboardBinding ub : userBindings) {
            Optional<AuthUser> userOpt = userRepository.findById(ub.getUserId());
            if (userOpt.isPresent()) {
                AuthUser user = userOpt.get();
                uniqueAffectedUserIds.add(user.getId());
                boundUsers.add(new BoundUserSummary(user.getId(), user.getUsername(), user.getDisplayName()));
            }
        }

        return new TemplateImpactResponse(
                template.getId(),
                template.getCode(),
                boundRoles,
                boundUsers,
                uniqueAffectedUserIds.size());
    }

    private TemplateSummaryResponse toSummary(ObsDashboardTemplate t) {
        return new TemplateSummaryResponse(
                t.getId(),
                t.getCode(),
                t.getNameZh(),
                t.getNameEn(),
                t.getDescriptionZh(),
                t.getDescriptionEn(),
                t.getStatus(),
                t.isSystemDefault(),
                readCapabilities(t.getRequiredCapabilitiesJson()),
                t.getDraftRevision(),
                t.getPublishedVersion(),
                t.getVersion(),
                roleBindingRepository.countByTemplateId(t.getId()),
                userBindingRepository.countByTemplateId(t.getId()),
                t.getCreatedBy(),
                t.getUpdatedBy(),
                t.getCreatedAt(),
                t.getUpdatedAt());
    }

    private TemplateDetailResponse toDetail(ObsDashboardTemplate t) {
        DashboardTemplatePayload draft = readPayloadSafe(t.getDraftPayloadJson());
        DashboardTemplatePayload published = readPublishedPayload(t).orElse(null);
        List<String> caps = readCapabilities(t.getRequiredCapabilitiesJson());
        ValidationReport draftValidation = validator.validateStage1(draft, t.isSystemDefault(), caps);
        return new TemplateDetailResponse(
                t.getId(),
                t.getCode(),
                t.getNameZh(),
                t.getNameEn(),
                t.getDescriptionZh(),
                t.getDescriptionEn(),
                t.getStatus(),
                t.isSystemDefault(),
                caps,
                draft,
                published,
                draftValidation,
                t.getDraftRevision(),
                t.getPublishedVersion(),
                t.getVersion(),
                roleBindingRepository.countByTemplateId(t.getId()),
                userBindingRepository.countByTemplateId(t.getId()),
                t.getCreatedBy(),
                t.getUpdatedBy(),
                t.getCreatedAt(),
                t.getUpdatedAt());
    }

    private SystemCapabilityResponse toCapabilityResponse(ObsSystemCapability c) {
        return new SystemCapabilityResponse(
                c.getId(),
                c.getSystemKey(),
                c.getCapabilityCode(),
                c.getCapabilityVersion(),
                c.getSupportStatus(),
                c.getEvidenceRef(),
                c.getEffectiveFrom(),
                c.getEffectiveTo(),
                c.getUpdatedAt());
    }

    private ObsDashboardTemplate requireTemplate(Long id) {
        if (id == null) {
            throw DashboardTemplateException.badRequest("TEMPLATE_ID_REQUIRED", "Template id is required");
        }
        return templateRepository.findById(id)
                .orElseThrow(() -> DashboardTemplateException.notFound("TEMPLATE_NOT_FOUND",
                        "Dashboard template not found: " + id));
    }

    private ObsDashboardTemplate lockTemplate(Long id) {
        if (id == null) {
            throw DashboardTemplateException.badRequest("TEMPLATE_ID_REQUIRED", "Template id is required");
        }
        return templateRepository.findByIdForUpdate(id)
                .orElseThrow(() -> DashboardTemplateException.notFound("TEMPLATE_NOT_FOUND",
                        "Dashboard template not found: " + id));
    }

    private void checkExpectedVersion(long current, Long expected) {
        if (expected != null && current != expected) {
            throw DashboardTemplateException.conflict("TEMPLATE_VERSION_CONFLICT",
                    "Template version conflict",
                    Map.of("expectedVersion", current, "providedVersion", expected));
        }
    }

    private Optional<DashboardTemplatePayload> readPublishedPayload(ObsDashboardTemplate template) {
        if (template.getPublishedVersion() <= 0) {
            return Optional.empty();
        }
        Optional<ObsDashboardTemplateVersion> ver = versionRepository
                .findByTemplateIdAndVersionNo(template.getId(), template.getPublishedVersion());
        if (ver.isEmpty() || ver.get().getPayloadJson() == null || ver.get().getPayloadJson().isBlank()) {
            return Optional.empty();
        }
        try {
            DashboardTemplatePayload payload = objectMapper.readValue(
                    ver.get().getPayloadJson(), DashboardTemplatePayload.class);
            if (payload == null) {
                return Optional.empty();
            }
            return Optional.of(payload);
        } catch (JsonProcessingException ex) {
            return Optional.empty();
        }
    }

    private DashboardTemplatePayload readPayloadSafe(String json) {
        if (json == null || json.isBlank()) {
            return DashboardTemplatePayload.empty();
        }
        try {
            DashboardTemplatePayload payload = objectMapper.readValue(json, DashboardTemplatePayload.class);
            return payload == null ? DashboardTemplatePayload.empty() : payload;
        } catch (JsonProcessingException ex) {
            throw DashboardTemplateException.badRequest("INVALID_PAYLOAD_JSON", "Template payload JSON is invalid");
        }
    }

    private List<String> readCapabilities(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            return list == null ? List.of() : List.copyOf(list);
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize dashboard template JSON", ex);
        }
    }

    private <T> T readJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot deserialize dashboard template JSON", ex);
        }
    }

    private static String normalizeCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw DashboardTemplateException.badRequest("TEMPLATE_CODE_REQUIRED", "Template code is required");
        }
        String code = raw.trim().toLowerCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw DashboardTemplateException.badRequest("TEMPLATE_CODE_INVALID",
                    "Template code must match [a-z0-9][a-z0-9_-]{1,63}");
        }
        return code;
    }

    private static String requireNameZh(String raw) {
        if (raw == null || raw.isBlank() || raw.trim().length() > 128) {
            throw DashboardTemplateException.badRequest("TEMPLATE_NAME_INVALID", "Chinese template name is required");
        }
        return raw.trim();
    }

    private static List<String> normalizeCapabilities(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> set = new LinkedHashSet<>();
        for (String item : raw) {
            if (item != null && !item.isBlank()) {
                set.add(item.trim());
            }
        }
        return List.copyOf(set);
    }

    private static String trimOrNull(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String actorName(CurrentUserPrincipal actor) {
        return actor == null ? "system" : safeActor(actor.getUsername());
    }

    private static String safeActor(String raw) {
        if (raw == null || raw.isBlank()) {
            return "system";
        }
        String trimmed = raw.trim();
        return trimmed.length() <= 64 ? trimmed : trimmed.substring(0, 64);
    }

    private void audit(CurrentUserPrincipal actor, String action, Long targetId,
                       String outcome, Map<String, Object> details, HttpServletRequest request) {
        if (auditService == null) {
            return;
        }
        auditService.record(actor, action, "DASHBOARD_TEMPLATE",
                targetId == null ? null : String.valueOf(targetId), outcome, details, request);
    }

    private static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public record ResolvedTemplateChoice(
            Long templateId,
            String templateCode,
            String nameZh,
            String nameEn,
            int publishedVersion,
            String bindingSourceKind,
            String fallbackReason,
            String adminWarning,
            List<String> requiredCapabilities,
            DashboardTemplatePayload payload,
            boolean systemDefault) {
    }
}
