package com.observability.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.SecurityAuditEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.observability.repository.SecurityAuditEventRepository;
import com.observability.security.dto.PageResponse;
import com.observability.security.dto.SecurityAuditResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.UUID;
import java.util.HashSet;
import java.util.regex.Pattern;

/** Writes and reads sanitized security audit records. */
@Service
public class SecurityAuditService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SecurityAuditService.class);

    /** Only a trusted in-process filter may set this attribute; request headers are never trusted. */
    public static final String SECURITY_REQUEST_ID_ATTRIBUTE = "OBS_SECURITY_REQUEST_ID";

    private static final Set<String> DETAIL_KEYS = Set.of(
            "source", "enabled", "mustChangePassword", "roleCodes", "permissionCodes",
            "version", "authVersion", "referenceCount", "roleCode", "outcome", "changed",
            "status", "affectedUserCount", "deniedSystemKey", "systemKey", "reason",
            "days", "cutoff", "deletedSpans", "deletedMetricsAgg", "deletedSnapshots",
            "deletedLogs", "purged",
            "systemKeys", "addedCount", "lostCount", "previewId", "accessRevision",
            "rollupRevision", "sourceKind", "sourceId", "permissionCode", "targetUserId",
            "batchId", "approvalRef",
            "templateId", "templateCode", "publishedVersion", "targetVersion",
            "bindingKind", "priority", "capabilityCode", "impactCount", "operation",
            "decision", "pairId", "adjudicationStatus");
    private static final Set<String> SAFE_SOURCES = Set.of("form-login", "self-service", "bootstrap");
    private static final Set<String> SAFE_STATUSES = Set.of("enabled", "disabled", "locked", "unlocked");
    private static final Set<String> SAFE_SOURCE_KINDS = Set.of(
            "ROLE", "LEGACY_COMPAT", "LEGACY_API_DIRECT", "USER_DIRECT", "SUPER_ADMIN", "LEGACY_UNMIGRATED");
    private static final Pattern SAFE_ROLE_CODE = Pattern.compile("[A-Z][A-Z0-9_]{2,63}");
    /** Directory keys are lowercase identifiers; anything else (free text, secrets) fails this shape. */
    private static final Pattern SAFE_SYSTEM_KEY = Pattern.compile("[a-z0-9][a-z0-9_.-]{0,63}");
    /** Safe machine identifiers (previewId, batchId, approvalRef). */
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}");
    /** Denial reasons are machine codes, never echoed request text. */
    private static final Pattern SAFE_DENIAL_REASON = Pattern.compile("[A-Z][A-Z0-9_]{2,63}");
    /** Purge cutoff is an ISO instant (UTC), never free text. */
    private static final Pattern SAFE_CUTOFF = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?Z");
    /**
     * 集合长度上限跟着权限目录走。写死数字的后果是：加第 N+1 个权限码时，整键
     * {@code permissionCodes} 会因"超限"被静默丢弃——审计里看起来像"这次没改权限"。
     */
    private static final IntSupplier MAX_COLLECTION_ITEMS = () -> PermissionCodes.ALL.size() + 8;
    private static final int MAX_COLLECTION_ITEM_LENGTH = 64;

    private final SecurityAuditEventRepository repository;
    private final ObjectMapper objectMapper;
    private final ClientIdentityResolver clientIdentity;

    /**
     * Default wiring with no trusted proxy configured: the audit {@code client_ip} is then always
     * the socket peer, which is the secure answer for a directly reached backend.
     */
    public SecurityAuditService(SecurityAuditEventRepository repository, ObjectMapper objectMapper) {
        this(repository, objectMapper, ClientIdentityResolver.loopbackOnly());
    }

    @Autowired
    public SecurityAuditService(SecurityAuditEventRepository repository, ObjectMapper objectMapper,
                                ClientIdentityResolver clientIdentity) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clientIdentity = clientIdentity;
    }

    @Transactional
    public SecurityAuditEvent record(CurrentUserPrincipal actor, String action,
                                     String targetType, String targetId, String outcome,
                                     Map<String, ?> details, HttpServletRequest request) {
        return record(actor == null ? null : actor.getUserId(), actor == null ? null : actor.getUsername(),
                action, targetType, targetId, outcome, details, request);
    }

    @Transactional
    public SecurityAuditEvent record(Long actorUserId, String actorUsername, String action,
                                     String targetType, String targetId, String outcome,
                                     Map<String, ?> details, HttpServletRequest request) {
        SecurityAuditEvent event = SecurityAuditEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .occurredAt(Instant.now())
                .actorUserId(actorUserId)
                .actorUsername(actorUsername)
                .action(safeText(action, 64))
                .targetType(safeText(targetType, 64))
                .targetId(safeText(targetId, 128))
                .outcome(safeText(outcome, 32))
                .requestId(resolveRequestId(request))
                .clientIp(request == null ? null : safeText(clientIdentity.resolve(request), 64))
                .detailsJson(toJson(sanitize(details)))
                .build();
        return repository.save(event);
    }

    @Transactional(readOnly = true)
    public PageResponse<SecurityAuditResponse> list(int page, int size, String actorUsername,
                                                     String action, String targetType, String outcome,
                                                     Instant from, Instant to) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 200);
        Sort sort = Sort.by(Sort.Order.desc("occurredAt"), Sort.Order.desc("eventId"));
        PageRequest pageable = PageRequest.of(safePage, safeSize, sort);
        Specification<SecurityAuditEvent> specification = Specification.where(null);
        if (notBlank(actorUsername)) {
            specification = specification.and((root, query, cb) ->
                    cb.equal(cb.lower(root.get("actorUsername")), actorUsername.trim().toLowerCase(Locale.ROOT)));
        }
        if (notBlank(action)) {
            specification = specification.and((root, query, cb) -> cb.equal(root.get("action"), action.trim()));
        }
        if (notBlank(targetType)) {
            specification = specification.and((root, query, cb) -> cb.equal(root.get("targetType"), targetType.trim()));
        }
        if (notBlank(outcome)) {
            specification = specification.and((root, query, cb) -> cb.equal(root.get("outcome"), outcome.trim()));
        }
        if (from != null) {
            specification = specification.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("occurredAt"), from));
        }
        if (to != null) {
            specification = specification.and((root, query, cb) -> cb.lessThanOrEqualTo(root.get("occurredAt"), to));
        }
        Page<SecurityAuditEvent> result = repository.findAll(specification, pageable);
        List<SecurityAuditResponse> content = result.getContent().stream()
                .map(event -> SecurityAuditResponse.from(event, objectMapper))
                .toList();
        return new PageResponse<>(content, result.getNumber(), result.getSize(), result.getTotalElements(),
                result.getTotalPages(), "occurredAt:desc,eventId:desc");
    }

    private Map<String, Object> sanitize(Map<String, ?> details) {
        if (details == null || details.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> sanitized = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : details.entrySet()) {
            String key = entry.getKey();
            if (key == null || !DETAIL_KEYS.contains(key)) {
                // 丢弃必须看得见：调用方以为记下来了、实际审计里没有，是最难查的一类偏差。
                LOGGER.warn("security audit detail key rejected by allowlist: key={}", key);
                continue;
            }
            Object value = entry.getValue();
            Object safeValue = sanitizeValue(key, value);
            if (safeValue == null && value != null) {
                LOGGER.warn("security audit detail value dropped by sanitizer: key={}", key);
                continue;
            }
            if (safeValue != null) {
                sanitized.put(key, safeValue);
            }
        }
        return sanitized;
    }

    private Object sanitizeValue(String key, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean && Set.of("enabled", "mustChangePassword", "changed", "purged").contains(key)) {
            return value;
        }
        if (value instanceof Number number && Set.of("version", "authVersion", "referenceCount",
                "affectedUserCount", "days", "deletedSpans", "deletedMetricsAgg", "deletedSnapshots",
                "deletedLogs", "addedCount", "lostCount", "accessRevision", "rollupRevision",
                "targetUserId", "templateId", "publishedVersion", "targetVersion",
                "priority", "impactCount", "pairId").contains(key)) {
            long numeric = number.longValue();
            return numeric >= 0 ? numeric : null;
        }
        if (value instanceof String stringValue) {
            return switch (key) {
                case "source" -> SAFE_SOURCES.contains(stringValue) ? stringValue : null;
                case "status" -> SAFE_STATUSES.contains(stringValue) ? stringValue : null;
                case "roleCode" -> SAFE_ROLE_CODE.matcher(stringValue).matches() ? stringValue : null;
                case "outcome" -> Set.of("SUCCESS", "DENIED", "FAILURE").contains(stringValue)
                        ? stringValue : null;
                case "deniedSystemKey", "systemKey" -> SAFE_SYSTEM_KEY.matcher(stringValue).matches()
                        ? stringValue : null;
                case "reason", "operation" -> SAFE_DENIAL_REASON.matcher(stringValue).matches()
                        ? stringValue : null;
                case "cutoff" -> SAFE_CUTOFF.matcher(stringValue).matches() ? stringValue : null;
                case "sourceKind" -> SAFE_SOURCE_KINDS.contains(stringValue) ? stringValue : null;
                case "permissionCode" -> PermissionCodes.isKnown(stringValue) ? stringValue : null;
                case "previewId", "batchId", "approvalRef", "sourceId", "templateCode", "capabilityCode" ->
                        SAFE_IDENTIFIER.matcher(stringValue).matches() ? stringValue : null;
                case "bindingKind" -> Set.of("ROLE", "USER").contains(stringValue) ? stringValue : null;
                case "decision" -> Set.of(
                        "CONFIRM_NATIVE_DIRECT",
                        "RECLASSIFY_TO_LEGACY_API_DIRECT",
                        "RETIRE_PAIR").contains(stringValue) ? stringValue : null;
                case "adjudicationStatus" -> Set.of(
                        "OPEN",
                        "RESOLVED_NATIVE_DIRECT",
                        "RESOLVED_RECLASSIFIED_LEGACY_API",
                        "RESOLVED_RETIRED").contains(stringValue) ? stringValue : null;
                default -> null;
            };
        }
        if (value instanceof Collection<?> collection
                && Set.of("roleCodes", "permissionCodes", "systemKeys").contains(key)) {
            // 上限跟着权限目录走：写死 24 时，加第 25 个权限码会让整个 permissionCodes 键静默消失。
            if ("systemKeys".equals(key) && collection.isEmpty()) {
                return List.of();
            }
            int limit = "systemKeys".equals(key) ? 64 : MAX_COLLECTION_ITEMS.getAsInt();
            if (collection.isEmpty() || collection.size() > limit) {
                return null;
            }
            List<String> safeValues = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Object item : collection) {
                if (!(item instanceof String stringValue)
                        || stringValue.length() > MAX_COLLECTION_ITEM_LENGTH
                        || !seen.add(stringValue)) {
                    return null;
                }
                if ("permissionCodes".equals(key)) {
                    if (!PermissionCodes.isKnown(stringValue)) {
                        return null;
                    }
                } else if ("systemKeys".equals(key)) {
                    if (!SAFE_SYSTEM_KEY.matcher(stringValue).matches()) {
                        return null;
                    }
                } else if (!SAFE_ROLE_CODE.matcher(stringValue).matches()) {
                    return null;
                }
                safeValues.add(stringValue);
            }
            return List.copyOf(safeValues);
        }
        return null;
    }

    private String toJson(Map<String, Object> details) {
        try {
            return objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException ignored) {
            return "{}";
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String safeText(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private static String resolveRequestId(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object trustedAttribute = request.getAttribute(SECURITY_REQUEST_ID_ATTRIBUTE);
        if (trustedAttribute instanceof UUID trustedRequestId) {
            return trustedRequestId.toString();
        }
        UUID generated = UUID.randomUUID();
        request.setAttribute(SECURITY_REQUEST_ID_ATTRIBUTE, generated);
        return generated.toString();
    }
}
