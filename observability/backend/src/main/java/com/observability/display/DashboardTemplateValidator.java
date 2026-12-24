package com.observability.display;

import com.observability.display.DashboardTemplateDtos.CardRuntimeEvaluation;
import com.observability.display.DashboardTemplateDtos.ValidationIssue;
import com.observability.display.DashboardTemplateDtos.ValidationReport;
import com.observability.display.DashboardTemplatePayload.TemplateCardSpec;
import com.observability.display.DashboardTemplatePayload.TemplateExprSpec;
import com.observability.display.DashboardTemplatePayload.TemplateZoneSpec;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.ObsSystemCapability;
import com.observability.repository.SystemCapabilityRepository;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Four-stage consistency validation engine for dashboard templates (Topic 87 §5.2, D06/D07/D08/D09/D13).
 */
@Component
public class DashboardTemplateValidator {

    private static final Pattern FIXED_SYSTEM_EXPR = Pattern.compile(
            "(?i)(?:system_key|systemkey|system_keys|systemkeys)\\s*[:=]");
    private static final Pattern FORBIDDEN_PROMQL = Pattern.compile(
            "(?i)\\b(?:rate|irate|increase|sum|avg|count|histogram_quantile|topk|bottomk|by|without)\\s*\\(");
    private static final Pattern FORBIDDEN_SQL = Pattern.compile(
            "(?i)(?:^|\\W)(?:select|drop|delete|insert|update|union|truncate|alter)\\s+");
    private static final Pattern FORBIDDEN_SCRIPT = Pattern.compile(
            "(?i)(?:<\\s*script|javascript:|onerror\\s*=|onload\\s*=|\\beval\\s*\\()");
    private static final Set<String> FIXED_SYSTEM_FILTER_KEYS = Set.of(
            "systemkey", "systemkeys", "system_key", "system_keys", "system", "systems");
    private static final List<String> APPROVED_DRILLDOWN_PREFIXES = List.of(
            "/metrics", "/sessions", "/traces", "/logs", "/insights", "/alerts", "/dashboard");
    private static final List<String> BUSINESS_TITLE_KEYWORDS = List.of(
            "信用卡", "credit card", "手机银行", "mobile bank", "mbank",
            "权益", "benefits", "理财", "wealth", "贷款", "loan");
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9_.-]+");

    private final BackendMetricCatalog catalog;
    private final SystemCapabilityRepository capabilityRepository;

    public DashboardTemplateValidator(
            BackendMetricCatalog catalog,
            SystemCapabilityRepository capabilityRepository) {
        this.catalog = catalog;
        this.capabilityRepository = capabilityRepository;
    }

    /** Stage 1: static draft/create/import validation referencing (zoneId, cardId). */
    public ValidationReport validateStage1(
            DashboardTemplatePayload payload,
            boolean systemDefault,
            List<String> templateRequiredCapabilities) {
        List<ValidationIssue> blockers = new ArrayList<>();
        List<ValidationIssue> warnings = new ArrayList<>();

        if (payload == null) {
            blockers.add(blocker("PAYLOAD_REQUIRED", null, null, "Template payload is required"));
            return new ValidationReport(false, blockers, warnings);
        }

        Set<String> pageCaps = combineCapabilities(templateRequiredCapabilities, payload.requiredCapabilities());
        if (systemDefault && !pageCaps.isEmpty()) {
            blockers.add(blocker("DEFAULT_TEMPLATE_CAPABILITY_RESTRICTED", null, null,
                    "Default template cannot declare mandatory business capability restrictions"));
        }

        Set<String> zoneIds = new LinkedHashSet<>();
        Set<String> cardIds = new LinkedHashSet<>();
        Map<String, String> cardToZone = new LinkedHashMap<>();
        Map<String, List<String>> cardExpressions = new LinkedHashMap<>();

        for (TemplateZoneSpec zone : payload.zones()) {
            if (zone == null || zone.id() == null || zone.id().isBlank()) {
                blockers.add(blocker("ZONE_ID_REQUIRED", null, null, "Zone id is required"));
                continue;
            }
            if (!zoneIds.add(zone.id())) {
                blockers.add(blocker("DUPLICATE_ZONE_ID", zone.id(), null, "Duplicate zone id: " + zone.id()));
            }
            for (TemplateCardSpec card : zone.cards()) {
                if (card == null || card.id() == null || card.id().isBlank()) {
                    blockers.add(blocker("CARD_ID_REQUIRED", zone.id(), null, "Card id is required"));
                    continue;
                }
                if (!cardIds.add(card.id())) {
                    blockers.add(blocker("DUPLICATE_CARD_ID", zone.id(), card.id(),
                            "Duplicate card id: " + card.id()));
                }
                cardToZone.put(card.id(), zone.id());
                List<String> exprs = new ArrayList<>();
                if (card.primary() != null && card.primary().expr() != null) {
                    exprs.add(card.primary().expr());
                }
                for (TemplateExprSpec sec : card.secondary()) {
                    if (sec != null && sec.expr() != null) {
                        exprs.add(sec.expr());
                    }
                }
                cardExpressions.put(card.id(), exprs);
            }
        }

        // Detect formula cycles across cards before expression parsing so cycles report FORMULA_CYCLE explicitly.
        Set<String> cyclicCards = detectCardFormulaCycles(cardIds, cardExpressions);
        for (String cyclicCardId : cyclicCards) {
            blockers.add(blocker("FORMULA_CYCLE", cardToZone.get(cyclicCardId), cyclicCardId,
                    "Circular formula reference detected in card: " + cyclicCardId));
        }

        // Detailed per-card checks
        for (TemplateZoneSpec zone : payload.zones()) {
            if (zone == null || zone.id() == null || zone.id().isBlank()) {
                continue;
            }
            for (TemplateCardSpec card : zone.cards()) {
                if (card == null || card.id() == null || card.id().isBlank()) {
                    continue;
                }
                validateCardStage1(zone.id(), card, systemDefault, pageCaps, cyclicCards.contains(card.id()),
                        blockers, warnings);
            }
        }

        return new ValidationReport(blockers.isEmpty(), blockers, warnings);
    }

    private void validateCardStage1(
            String zoneId,
            TemplateCardSpec card,
            boolean systemDefault,
            Set<String> pageCaps,
            boolean alreadyCyclic,
            List<ValidationIssue> blockers,
            List<ValidationIssue> warnings) {
        String cardId = card.id();

        if (systemDefault && card.requiredCapabilities() != null && !card.requiredCapabilities().isEmpty()) {
            blockers.add(blocker("DEFAULT_TEMPLATE_CAPABILITY_RESTRICTED", zoneId, cardId,
                    "Default template cards cannot declare mandatory business capability restrictions"));
        }

        // D13: original metric name and real applied scope can NEVER be hidden
        if (Boolean.TRUE.equals(card.hideScope())) {
            blockers.add(blocker("HIDE_SCOPE_FORBIDDEN", zoneId, cardId,
                    "Real applied system scope cannot be hidden"));
        }
        if (Boolean.TRUE.equals(card.hideOriginalMetricName())) {
            blockers.add(blocker("HIDE_ORIGINAL_METRIC_NAME_FORBIDDEN", zoneId, cardId,
                    "Original metric name cannot be hidden"));
        }

        // D06: fixed system key / hardcoded filter
        if ((card.systemKey() != null && !card.systemKey().isBlank())
                || (card.systemKeys() != null && !card.systemKeys().isEmpty())
                || hasFixedSystemFilter(card.filters())) {
            blockers.add(blocker("FIXED_SYSTEM_FORBIDDEN", zoneId, cardId,
                    "Fixed system key or hardcoded system filter is forbidden in dashboard templates"));
        }

        // D06: unauthorized or external drilldown URL
        if (card.drilldownUrl() != null && !card.drilldownUrl().isBlank()
                && !isApprovedDrilldownUrl(card.drilldownUrl())) {
            blockers.add(blocker("UNAUTHORIZED_DRILLDOWN_URL", zoneId, cardId,
                    "External or unauthorized drilldown URL is forbidden: " + card.drilldownUrl()));
        }

        if (card.primary() == null || card.primary().expr() == null || card.primary().expr().isBlank()) {
            blockers.add(blocker("PRIMARY_EXPRESSION_REQUIRED", zoneId, cardId,
                    "Primary metric expression is required"));
            return;
        }

        List<TemplateExprSpec> slots = new ArrayList<>();
        slots.add(card.primary());
        slots.addAll(card.secondary());

        Set<String> referencedMetrics = new LinkedHashSet<>();
        for (int idx = 0; idx < slots.size(); idx++) {
            TemplateExprSpec slot = slots.get(idx);
            if (slot == null || slot.expr() == null || slot.expr().isBlank()) {
                blockers.add(blocker("EXPRESSION_REQUIRED", zoneId, cardId, "Metric expression is required"));
                continue;
            }
            String expr = slot.expr().trim();
            if (FIXED_SYSTEM_EXPR.matcher(expr).find()) {
                blockers.add(blocker("FIXED_SYSTEM_FORBIDDEN", zoneId, cardId,
                        "Expression must not hardcode system_key filters"));
                continue;
            }
            if (isForbiddenRawExpression(expr)) {
                blockers.add(blocker("FORBIDDEN_EXPRESSION", zoneId, cardId,
                        "Raw PromQL, SQL, or script expression is forbidden"));
                continue;
            }
            if (alreadyCyclic) {
                continue;
            }
            Set<String> metricIds;
            try {
                metricIds = DisplayFormula.metricIds(expr);
            } catch (IllegalArgumentException ex) {
                blockers.add(blocker("UNKNOWN_METRIC", zoneId, cardId,
                        "Invalid or unknown metric expression: " + ex.getMessage()));
                continue;
            }
            if (metricIds.isEmpty()) {
                blockers.add(blocker("UNKNOWN_METRIC", zoneId, cardId,
                        "Expression must reference at least one catalog metric"));
                continue;
            }
            for (String metricId : metricIds) {
                if (DisplayFormula.BUSINESS_COMPLETION.equals(metricId)) {
                    continue;
                }
                if (metricId.startsWith("COCKPIT.")) {
                    blockers.add(blocker("UNKNOWN_METRIC", zoneId, cardId,
                            "Unsupported cockpit alias: " + metricId));
                    continue;
                }
                BackendMetricCatalog.MetricDescriptor descriptor;
                try {
                    descriptor = catalog.describe(metricId);
                } catch (IllegalArgumentException ex) {
                    blockers.add(blocker("UNKNOWN_METRIC", zoneId, cardId,
                            "Unknown catalog metric ID: " + metricId));
                    continue;
                }
                referencedMetrics.add(metricId);
                if (hasDerivedCatalogCycle(metricId, new HashSet<>())) {
                    blockers.add(blocker("FORMULA_CYCLE", zoneId, cardId,
                            "Catalog derived formula cycle detected for metric: " + metricId));
                }
                String declaredUnit = slot.unit();
                if ((declaredUnit == null || declaredUnit.isBlank()) && idx == 0) {
                    declaredUnit = card.unit();
                }
                if (declaredUnit != null && !declaredUnit.isBlank()
                        && !isCompatibleUnit(declaredUnit, descriptor.unit(), descriptor.displayUnit())) {
                    blockers.add(blocker("UNIT_MISMATCH", zoneId, cardId,
                            "Declared unit '" + declaredUnit + "' is incompatible with metric "
                                    + metricId + " unit '" + descriptor.unit() + "'"));
                }
            }
        }

        // D13: Business-specific free title without structured capabilities or business dimensions
        Set<String> cardCaps = combineCapabilities(pageCaps, card.requiredCapabilities());
        boolean hasBusinessDimensions = card.businessDimensions() != null && !card.businessDimensions().isEmpty();
        if (cardCaps.isEmpty() && !hasBusinessDimensions && !referencedMetrics.isEmpty()
                && hasBusinessSpecificTitle(card)) {
            warnings.add(warning("TITLE_REQUIRES_MANUAL_REVIEW", zoneId, cardId,
                    "Business-specific title is bound to generic metric(s) " + referencedMetrics
                            + " without structured requiredCapabilities or businessDimensions; manual review required"));
        }
    }

    /**
     * Stage 2: target compatibility validation for publish or binding (D07, D09).
     * Checks each target's effective systems against required cards and overall visible cards.
     */
    public ValidationReport validateStage2ForTargets(
            DashboardTemplatePayload payload,
            List<String> templateRequiredCapabilities,
            List<TargetScopeCheck> targets) {
        List<ValidationIssue> blockers = new ArrayList<>();
        List<ValidationIssue> warnings = new ArrayList<>();
        if (payload == null || targets == null || targets.isEmpty()) {
            return new ValidationReport(true, blockers, warnings);
        }

        Set<String> pageCaps = combineCapabilities(templateRequiredCapabilities, payload.requiredCapabilities());
        List<VisibleCardEntry> visibleCards = collectVisibleCards(payload);
        if (visibleCards.isEmpty()) {
            return new ValidationReport(true, blockers, warnings);
        }

        Instant now = Instant.now();
        Map<String, Map<String, String>> capabilityIndex = loadActiveCapabilityIndex(now);

        for (TargetScopeCheck target : targets) {
            Set<String> targetSystems = target.effectiveSystems() == null ? Set.of() : target.effectiveSystems();
            int usableCards = 0;
            boolean hasAnyCapabilityRestrictedCard = false;

            for (VisibleCardEntry entry : visibleCards) {
                Set<String> cardCaps = combineCapabilities(pageCaps, entry.card().requiredCapabilities());
                boolean isRequired = Boolean.TRUE.equals(entry.card().required());
                if (!cardCaps.isEmpty()) {
                    hasAnyCapabilityRestrictedCard = true;
                }
                List<String> compatible = new ArrayList<>();
                if (cardCaps.isEmpty()) {
                    compatible.addAll(targetSystems);
                } else {
                    for (String sys : targetSystems) {
                        if (systemSupportsAll(sys, cardCaps, capabilityIndex)) {
                            compatible.add(sys);
                        }
                    }
                }
                if (!compatible.isEmpty() || (cardCaps.isEmpty() && targetSystems.isEmpty())) {
                    usableCards++;
                } else if (isRequired) {
                    blockers.add(blocker("REQUIRED_CARD_INCOMPATIBLE", entry.zoneId(), entry.card().id(),
                            "Target " + target.targetLabel() + " has zero compatible systems for required card "
                                    + entry.card().id()));
                } else if (!cardCaps.isEmpty()) {
                    warnings.add(warning("OPTIONAL_CARD_INCOMPATIBLE", entry.zoneId(), entry.card().id(),
                            "Target " + target.targetLabel() + " has no compatible systems for optional card "
                                    + entry.card().id()));
                }
            }

            if (usableCards == 0 && (hasAnyCapabilityRestrictedCard || !targetSystems.isEmpty())) {
                blockers.add(blocker("NO_USABLE_CARDS", null, null,
                        "All visible cards are incompatible for target " + target.targetLabel()));
            }
        }

        return new ValidationReport(blockers.isEmpty(), blockers, warnings);
    }

    /**
     * Stage 3: runtime per-card & page-level capability evaluation against actual appliedSystems (D08).
     */
    public RuntimeEvaluationResult evaluateRuntime(
            DashboardTemplatePayload payload,
            List<String> templateRequiredCapabilities,
            List<String> appliedSystems) {
        List<String> safeApplied = appliedSystems == null ? List.of() : List.copyOf(appliedSystems);
        Instant now = Instant.now();
        Map<String, Map<String, String>> capabilityIndex = loadActiveCapabilityIndex(now);
        Set<String> pageCaps = combineCapabilities(
                templateRequiredCapabilities,
                payload == null ? null : payload.requiredCapabilities());

        boolean pageCompatible = true;
        String pageIncompatibilityReason = null;
        if (!pageCaps.isEmpty() && !safeApplied.isEmpty()) {
            boolean anyPageCompatible = safeApplied.stream()
                    .anyMatch(sys -> systemSupportsAll(sys, pageCaps, capabilityIndex));
            if (!anyPageCompatible) {
                pageCompatible = false;
                pageIncompatibilityReason = "PAGE_CAPABILITY_MISMATCH";
            }
        }

        List<CardRuntimeEvaluation> evaluations = new ArrayList<>();
        if (payload != null) {
            for (TemplateZoneSpec zone : payload.zones()) {
                if (zone == null) {
                    continue;
                }
                for (TemplateCardSpec card : zone.cards()) {
                    if (card == null) {
                        continue;
                    }
                    evaluations.add(evaluateCardRuntime(
                            zone.id(), card, pageCaps, pageCompatible, safeApplied, capabilityIndex));
                }
            }
        }

        return new RuntimeEvaluationResult(pageCompatible, pageIncompatibilityReason, evaluations);
    }

    private CardRuntimeEvaluation evaluateCardRuntime(
            String zoneId,
            TemplateCardSpec card,
            Set<String> pageCaps,
            boolean pageCompatible,
            List<String> appliedSystems,
            Map<String, Map<String, String>> capabilityIndex) {
        Set<String> cardCaps = combineCapabilities(pageCaps, card.requiredCapabilities());
        List<String> metricIds = extractMetricIdsSafe(card);
        Map<String, String> metricNames = new LinkedHashMap<>();
        for (String metricId : metricIds) {
            metricNames.put(metricId, resolveMetricDisplayName(metricId));
        }

        List<ValidationIssue> cardWarnings = new ArrayList<>();
        boolean hasBusinessDimensions = card.businessDimensions() != null && !card.businessDimensions().isEmpty();
        if (cardCaps.isEmpty() && !hasBusinessDimensions && !metricIds.isEmpty() && hasBusinessSpecificTitle(card)) {
            cardWarnings.add(warning("TITLE_REQUIRES_MANUAL_REVIEW", zoneId, card.id(),
                    "Business-specific title requires manual review; showing original metric name and applied scope"));
        }

        if (cardCaps.isEmpty()) {
            return new CardRuntimeEvaluation(
                    zoneId,
                    card.id(),
                    Boolean.TRUE.equals(card.required()),
                    List.of(),
                    metricIds,
                    metricNames,
                    true,
                    true,
                    "COMPATIBLE",
                    null,
                    true,
                    false,
                    appliedSystems,
                    List.of(),
                    List.of(),
                    cardWarnings);
        }

        List<String> compatible = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();
        List<String> unknown = new ArrayList<>();

        for (String sys : appliedSystems) {
            CapabilityCheckOutcome outcome = checkSystemCapabilities(sys, cardCaps, capabilityIndex);
            switch (outcome) {
                case SUPPORTED -> compatible.add(sys);
                case UNSUPPORTED -> unsupported.add(sys);
                case UNKNOWN -> unknown.add(sys);
            }
        }

        String status;
        String reason;
        boolean totalEnabled;
        if (!appliedSystems.isEmpty() && compatible.size() == appliedSystems.size()) {
            status = "COMPATIBLE";
            reason = null;
            totalEnabled = true;
        } else if (!compatible.isEmpty()) {
            status = "PARTIAL_COMPATIBLE";
            reason = !unsupported.isEmpty() ? "NOT_APPLICABLE" : "UNKNOWN_CAPABILITY";
            totalEnabled = false;
        } else {
            status = "INCOMPATIBLE";
            if (!unsupported.isEmpty()) {
                reason = "NOT_APPLICABLE";
            } else if (!unknown.isEmpty()) {
                reason = "UNKNOWN_CAPABILITY";
            } else {
                reason = "NO_APPLIED_SYSTEMS";
            }
            totalEnabled = false;
        }

        boolean suppressed = !pageCompatible && !cardCaps.isEmpty();

        return new CardRuntimeEvaluation(
                zoneId,
                card.id(),
                Boolean.TRUE.equals(card.required()),
                List.copyOf(cardCaps),
                metricIds,
                metricNames,
                true,
                true,
                status,
                reason,
                totalEnabled,
                suppressed,
                List.copyOf(compatible),
                List.copyOf(unsupported),
                List.copyOf(unknown),
                cardWarnings);
    }

    /** Stage 4: deterministic signature of all registered system capabilities for drift detection. */
    public String computeCapabilitySignature() {
        List<ObsSystemCapability> rows = capabilityRepository.findAllByOrderBySystemKeyAscCapabilityCodeAsc();
        StringBuilder sb = new StringBuilder();
        rows.stream()
                .sorted(Comparator.comparing(ObsSystemCapability::getSystemKey)
                        .thenComparing(ObsSystemCapability::getCapabilityCode)
                        .thenComparing(ObsSystemCapability::getCapabilityVersion))
                .forEach(r -> sb.append(r.getSystemKey()).append('|')
                        .append(r.getCapabilityCode()).append('|')
                        .append(r.getCapabilityVersion()).append('|')
                        .append(r.getSupportStatus()).append('|')
                        .append(r.getEffectiveFrom()).append('|')
                        .append(r.getEffectiveTo()).append('\n'));
        return sha256(sb.toString());
    }

    /** Normalize missing English names to readable Chinese (never internal code). */
    public String normalizeEnglishName(String nameEn, String nameZh) {
        if (nameEn != null && !nameEn.isBlank()) {
            return nameEn.trim();
        }
        return nameZh == null ? "" : nameZh.trim();
    }

    public DashboardTemplatePayload normalizePayloadLocalization(DashboardTemplatePayload payload) {
        if (payload == null) {
            return DashboardTemplatePayload.empty();
        }
        List<TemplateZoneSpec> normalizedZones = payload.zones().stream().map(z -> {
            if (z == null) {
                return null;
            }
            Map<String, String> nameI18n = z.nameI18n();
            if (nameI18n != null) {
                String zh = nameI18n.getOrDefault("zh-CN", z.name() == null ? "" : z.name());
                String en = nameI18n.get("en-US");
                if (en == null || en.isBlank()) {
                    Map<String, String> fixed = new LinkedHashMap<>(nameI18n);
                    fixed.put("en-US", zh);
                    nameI18n = Map.copyOf(fixed);
                }
            }
            return new TemplateZoneSpec(
                    z.id(), z.kind(), z.name(), z.letter(), z.color(), z.cards(), z.hidden(), nameI18n);
        }).filter(java.util.Objects::nonNull).toList();
        return new DashboardTemplatePayload(normalizedZones, payload.requiredCapabilities());
    }

    private Map<String, Map<String, String>> loadActiveCapabilityIndex(Instant now) {
        List<ObsSystemCapability> all = capabilityRepository.findAllByOrderBySystemKeyAscCapabilityCodeAsc();
        Map<String, Map<String, String>> index = new HashMap<>();
        for (ObsSystemCapability row : all) {
            if (row.getEffectiveFrom() != null && now.isBefore(row.getEffectiveFrom())) {
                continue;
            }
            if (row.getEffectiveTo() != null && !now.isBefore(row.getEffectiveTo())) {
                continue;
            }
            Map<String, String> sysMap = index.computeIfAbsent(row.getSystemKey(), k -> new HashMap<>());
            String status = row.getSupportStatus() == null
                    ? ObsSystemCapability.STATUS_UNKNOWN
                    : row.getSupportStatus().trim().toUpperCase(Locale.ROOT);
            // SUPPORTED wins over UNKNOWN if multiple versions exist; UNSUPPORTED overrides UNKNOWN.
            String existing = sysMap.get(row.getCapabilityCode());
            if (existing == null
                    || ObsSystemCapability.STATUS_SUPPORTED.equals(status)
                    || (ObsSystemCapability.STATUS_UNKNOWN.equals(existing)
                    && ObsSystemCapability.STATUS_UNSUPPORTED.equals(status))) {
                sysMap.put(row.getCapabilityCode(), status);
            }
        }
        return index;
    }

    private boolean systemSupportsAll(
            String systemKey,
            Set<String> requiredCaps,
            Map<String, Map<String, String>> capabilityIndex) {
        return checkSystemCapabilities(systemKey, requiredCaps, capabilityIndex) == CapabilityCheckOutcome.SUPPORTED;
    }

    private CapabilityCheckOutcome checkSystemCapabilities(
            String systemKey,
            Set<String> requiredCaps,
            Map<String, Map<String, String>> capabilityIndex) {
        Map<String, String> sysCaps = capabilityIndex.getOrDefault(systemKey, Map.of());
        boolean hasUnknown = false;
        for (String cap : requiredCaps) {
            String status = sysCaps.get(cap);
            if (ObsSystemCapability.STATUS_UNSUPPORTED.equals(status)) {
                return CapabilityCheckOutcome.UNSUPPORTED;
            }
            if (!ObsSystemCapability.STATUS_SUPPORTED.equals(status)) {
                hasUnknown = true;
            }
        }
        return hasUnknown ? CapabilityCheckOutcome.UNKNOWN : CapabilityCheckOutcome.SUPPORTED;
    }

    private Set<String> detectCardFormulaCycles(Set<String> cardIds, Map<String, List<String>> cardExpressions) {
        Map<String, Set<String>> adj = new LinkedHashMap<>();
        for (String cardId : cardIds) {
            Set<String> refs = new LinkedHashSet<>();
            for (String expr : cardExpressions.getOrDefault(cardId, List.of())) {
                Matcher matcher = TOKEN_PATTERN.matcher(expr);
                while (matcher.find()) {
                    String token = matcher.group();
                    if (cardIds.contains(token)) {
                        refs.add(token);
                    } else if (token.startsWith("CARD.") && cardIds.contains(token.substring(5))) {
                        refs.add(token.substring(5));
                    }
                }
            }
            adj.put(cardId, refs);
        }

        Set<String> cyclic = new LinkedHashSet<>();
        for (String start : cardIds) {
            if (canReach(start, start, adj)) {
                cyclic.add(start);
            }
        }
        return cyclic;
    }

    private static boolean canReach(String start, String target, Map<String, Set<String>> adj) {
        Set<String> visited = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>(adj.getOrDefault(start, Set.of()));
        while (!stack.isEmpty()) {
            String current = stack.pop();
            if (current.equals(target)) {
                return true;
            }
            if (visited.add(current)) {
                stack.addAll(adj.getOrDefault(current, Set.of()));
            }
        }
        return false;
    }

    private boolean hasDerivedCatalogCycle(String metricId, Set<String> visiting) {
        if (!visiting.add(metricId)) {
            return true;
        }
        try {
            BackendMetricCatalog.MetricDescriptor desc = catalog.describe(metricId);
            if (desc.derivedSourceIds() != null) {
                for (String dep : desc.derivedSourceIds()) {
                    if (dep != null && !dep.isBlank() && hasDerivedCatalogCycle(dep, visiting)) {
                        return true;
                    }
                }
            }
        } catch (IllegalArgumentException ignored) {
            return false;
        } finally {
            visiting.remove(metricId);
        }
        return false;
    }

    private static boolean hasFixedSystemFilter(Map<String, Object> filters) {
        if (filters == null || filters.isEmpty()) {
            return false;
        }
        for (String key : filters.keySet()) {
            if (key != null && FIXED_SYSTEM_FILTER_KEYS.contains(key.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isForbiddenRawExpression(String expr) {
        return FORBIDDEN_PROMQL.matcher(expr).find()
                || FORBIDDEN_SQL.matcher(expr).find()
                || FORBIDDEN_SCRIPT.matcher(expr).find();
    }

    private static boolean isApprovedDrilldownUrl(String url) {
        String trimmed = url.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("//")
                || lower.startsWith("javascript:") || lower.startsWith("data:")
                || trimmed.contains("..") || trimmed.contains("\\")) {
            return false;
        }
        for (String prefix : APPROVED_DRILLDOWN_PREFIXES) {
            if (trimmed.equals(prefix)
                    || trimmed.startsWith(prefix + "/")
                    || trimmed.startsWith(prefix + "?")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCompatibleUnit(String declaredUnit, String catalogUnit, String displayUnit) {
        String d = normalizeUnitFamily(declaredUnit);
        if ("UNKNOWN".equals(d)) {
            return false;
        }
        String c = normalizeUnitFamily(catalogUnit);
        String disp = normalizeUnitFamily(displayUnit);
        return d.equals(c) || (!"UNKNOWN".equals(disp) && d.equals(disp));
    }

    private static String normalizeUnitFamily(String raw) {
        if (raw == null || raw.isBlank()) {
            return "UNKNOWN";
        }
        String u = raw.trim().toLowerCase(Locale.ROOT);
        if (Set.of("ms", "s", "sec", "second", "seconds", "millisecond", "milliseconds", "us", "ns", "min", "h")
                .contains(u)) {
            return "DURATION";
        }
        if (Set.of("%", "percent", "percentage", "ratio").contains(u)) {
            return "RATIO";
        }
        if (Set.of("tps", "qps", "req/s", "1/s", "tokens/s", "tok/s").contains(u)) {
            return "RATE";
        }
        if (Set.of("1", "count", "requests", "tokens", "users", "turns", "sessions", "calls", "次", "人", "个")
                .contains(u) || u.matches("\\{[a-z][a-z0-9_]*}")) {
            return "COUNT";
        }
        if (Set.of("bytes", "kb", "mb", "gb", "b").contains(u)) {
            return "BYTES";
        }
        return "UNKNOWN";
    }

    private static boolean hasBusinessSpecificTitle(TemplateCardSpec card) {
        List<String> candidates = new ArrayList<>();
        if (card.title() != null) {
            candidates.add(card.title());
        }
        if (card.titleI18n() != null) {
            candidates.addAll(card.titleI18n().values());
        }
        if (card.primary() != null) {
            if (card.primary().label() != null) {
                candidates.add(card.primary().label());
            }
            if (card.primary().alias() != null) {
                candidates.addAll(card.primary().alias().values());
            }
        }
        for (String text : candidates) {
            if (text == null || text.isBlank()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            for (String kw : BUSINESS_TITLE_KEYWORDS) {
                if (lower.contains(kw)) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<String> extractMetricIdsSafe(TemplateCardSpec card) {
        Set<String> ids = new LinkedHashSet<>();
        if (card.primary() != null && card.primary().expr() != null) {
            try {
                ids.addAll(DisplayFormula.metricIds(card.primary().expr()));
            } catch (IllegalArgumentException ignored) {
                // ignore malformed expr during runtime display
            }
        }
        for (TemplateExprSpec sec : card.secondary()) {
            if (sec != null && sec.expr() != null) {
                try {
                    ids.addAll(DisplayFormula.metricIds(sec.expr()));
                } catch (IllegalArgumentException ignored) {
                    // ignore malformed expr during runtime display
                }
            }
        }
        return List.copyOf(ids);
    }

    private String resolveMetricDisplayName(String metricId) {
        return catalog.listCatalog().stream()
                .filter(e -> metricId.equals(e.metricId()))
                .map(BackendMetricCatalog.MetricCatalogEntry::displayName)
                .findFirst()
                .orElse(metricId);
    }

    private static List<VisibleCardEntry> collectVisibleCards(DashboardTemplatePayload payload) {
        List<VisibleCardEntry> result = new ArrayList<>();
        for (TemplateZoneSpec zone : payload.zones()) {
            if (zone == null || zone.hidden()) {
                continue;
            }
            for (TemplateCardSpec card : zone.cards()) {
                if (card != null) {
                    result.add(new VisibleCardEntry(zone.id(), card));
                }
            }
        }
        return result;
    }

    public static Set<String> combineCapabilities(Collection<String> a, Collection<String> b) {
        Set<String> combined = new LinkedHashSet<>();
        if (a != null) {
            for (String item : a) {
                if (item != null && !item.isBlank()) {
                    combined.add(item.trim());
                }
            }
        }
        if (b != null) {
            for (String item : b) {
                if (item != null && !item.isBlank()) {
                    combined.add(item.trim());
                }
            }
        }
        return combined;
    }

    private static ValidationIssue blocker(String code, String zoneId, String cardId, String message) {
        return new ValidationIssue("BLOCKER", code, zoneId, cardId, message);
    }

    private static ValidationIssue warning(String code, String zoneId, String cardId, String message) {
        return new ValidationIssue("WARNING", code, zoneId, cardId, message);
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

    private enum CapabilityCheckOutcome {
        SUPPORTED, UNSUPPORTED, UNKNOWN
    }

    private record VisibleCardEntry(String zoneId, TemplateCardSpec card) {
    }

    public record TargetScopeCheck(String targetLabel, Set<String> effectiveSystems) {
    }

    public record RuntimeEvaluationResult(
            boolean pageCompatible,
            String pageIncompatibilityReason,
            List<CardRuntimeEvaluation> cardEvaluations) {
    }
}
