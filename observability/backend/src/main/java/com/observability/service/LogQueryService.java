package com.observability.service;

import com.observability.dto.LogEntryVO;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.ObsSystemProducerRepository;
import com.observability.model.LogEntity;
import com.observability.repository.LogRepository;
import com.observability.security.SystemQueryScope;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 日志查询服务 — H2 过滤 + 分页
 */
@Slf4j
@Service
public class LogQueryService {

    private static final List<String> USER_ID_KEYS = List.of("user.id", "user_id", "userId", "user.id.token");
    private static final List<String> SESSION_ID_KEYS =
            List.of("session.id", "session_id", "openjiuwen.session_id", "sessionId", "conversation_id");
    private static final List<String> TURN_ID_KEYS = List.of("turn.id", "turn_id", "turnId");
    private static final String LOG_ATTRIBUTE_MATCH = """
            CASE ?
                WHEN IS NULL, 'null' THEN 0
                WHEN LIKE '"%' THEN CASE REGEXP_REPLACE(
                    STRINGDECODE(SUBSTRING(?, 2, CHAR_LENGTH(?) - 2)), '^[\\x00-\\x20]+|[\\x00-\\x20]+$', '')
                    WHEN '' THEN 0 WHEN ? THEN 1 ELSE -1 END
                ELSE -1
            END
            """;

    private final LogRepository logRepository;
    private final ObsSystemProducerRepository producers;
    private final ObjectMapper metadataMapper = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final IngestMaskingPolicy masking = new IngestMaskingPolicy();
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SettingsService settingsService;

    public LogQueryService(LogRepository logRepository, ObsSystemProducerRepository producers) {
        this.logRepository = logRepository;
        this.producers = producers;
    }

    /**
     * 多条件日志查询（分页）
     *
     * @param from      开始时间（可选）
     * @param to        结束时间（可选）
     * @param level     日志级别（可选，INFO/WARN/ERROR）
     * @param traceId   traceId 搜索（可选，模糊匹配）
     * @param userId    用户ID筛选（可选，从 attributes JSON 中匹配）
     * @param sessionId 会话ID筛选（可选，从 attributes JSON 中匹配）
     * @param turnId    轮次ID筛选（可选，从 attributes JSON 中匹配）
     * @param q         关键词搜索（可选）
     * @param page      页码（0-based）
     * @param size      每页大小
     * @return 分页结果
     */
    public Map<String, Object> queryLogs(Instant from, Instant to, String level,
                                          String traceId, String userId, String sessionId,
                                          String q, int page, int size,
                                          com.observability.security.SystemQueryScope scope) {
        return queryLogs(from, to, level, traceId, userId, sessionId, null, q, page, size, scope);
    }

    public Map<String, Object> queryLogs(Instant from, Instant to, String level,
                                          String traceId, String userId, String sessionId, String turnId,
                                          String q, int page, int size,
                                          com.observability.security.SystemQueryScope scope) {
        if (size <= 0) size = 50;
        if (size > 200) size = 200;
        if (page < 0) page = 0;

        PageRequest pageable = PageRequest.of(page, size);

        List<String> readable = readableSystems(scope);
        Map<String, Object> appliedFilters = new LinkedHashMap<>();
        if (from != null) appliedFilters.put("from", from.toString());
        if (to != null) appliedFilters.put("to", to.toString());
        if (level != null && !level.isBlank()) appliedFilters.put("level", level.trim().toUpperCase(Locale.ROOT));
        if (readable.isEmpty()) {
            // An account with no system grant reads nothing; it never falls back to "every system".
            return Map.of(
                    "content", List.of(),
                    "totalElements", 0L,
                    "totalPages", 0,
                    "applied_filters", appliedFilters,
                    "applied_systems", List.of());
        }

        String qParam = normalized(q);
        String normalizedLevel = normalized(level);
        final String levelParam = normalizedLevel == null
                ? null : normalizedLevel.toUpperCase(Locale.ROOT);
        String traceIdParam = normalized(traceId);
        String userIdParam = normalized(userId);
        String sessionIdParam = normalized(sessionId);
        String turnIdParam = normalized(turnId);

        Specification<LogEntity> specification = (root, query, criteriaBuilder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (from != null) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("timestamp"), from));
            }
            if (to != null) {
                predicates.add(criteriaBuilder.lessThanOrEqualTo(root.get("timestamp"), to));
            }
            if (levelParam != null) {
                predicates.add(criteriaBuilder.equal(root.get("level"), levelParam));
            }
            if (traceIdParam != null) {
                predicates.add(criteriaBuilder.like(root.get("traceId"), containsPattern(traceIdParam), '!'));
            }
            if (qParam != null) {
                predicates.add(criteriaBuilder.like(
                        criteriaBuilder.lower(root.get("message")),
                        containsPattern(qParam.toLowerCase(Locale.ROOT)), '!'));
            }
            if (userIdParam != null || sessionIdParam != null || turnIdParam != null) {
                predicates.add(matchesLogIdentities((HibernateCriteriaBuilder) criteriaBuilder,
                        root.get("attributes"), userIdParam, sessionIdParam, turnIdParam));
            }
            predicates.add(root.get("systemKey").in(readable));
            // Logs in a batch may share a timestamp. Break ties before applying the page offset.
            query.orderBy(criteriaBuilder.desc(root.get("timestamp")), criteriaBuilder.desc(root.get("id")));
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };

        Page<LogEntity> result = logRepository.findAll(specification, pageable);

        // Read only safe scalar metadata. Resolve exact registered producers in one page-local
        // batch; never use the selected system or a same-named session as an attribution oracle.
        Map<LogEntity, JsonNode> metadata = new IdentityHashMap<>();
        Map<LogEntity, String> candidates = new IdentityHashMap<>();
        Set<String> candidateIds = new TreeSet<>();
        for (LogEntity row : result.getContent()) {
            JsonNode attrs = parseMetadata(row.getAttributes());
            metadata.put(row, attrs);
            Scalar explicit = scalar(attrs, List.of("producer", "obs.producer"), true);
            String candidate = attrs == null ? null : explicit.present()
                    ? explicit.value() : normalized(row.getServiceName());
            candidates.put(row, candidate);
            if (candidate != null) candidateIds.add(candidate);
        }
        Map<String, String> registered = new LinkedHashMap<>();
        if (!candidateIds.isEmpty()) producers.findAllById(candidateIds)
                .forEach(row -> registered.put(row.getProducer(), row.getSystemKey()));
        List<LogEntryVO> vos = result.getContent().stream()
                .map(row -> toVO(row, metadata.get(row), candidates.get(row), registered))
                .toList();

        if (traceIdParam != null) appliedFilters.put("traceId", traceIdParam);
        if (userIdParam != null) appliedFilters.put("userId", userIdParam);
        if (sessionIdParam != null) appliedFilters.put("sessionId", sessionIdParam);
        if (turnIdParam != null) appliedFilters.put("turnId", turnIdParam);
        if (qParam != null) appliedFilters.put("q", qParam);

        return Map.of(
                "content", vos,
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages(),
                "applied_filters", appliedFilters,
                "applied_systems", readable);
    }

    /**
     * The systems this query may read: the authorized range, optionally narrowed by an explicit
     * request key. A key outside the grant is refused rather than widened (R-41, I-14).
     */
    private static List<String> readableSystems(SystemQueryScope scope) {
        Set<String> visible = scope == null || scope.visibleSystemKeys() == null
                ? Set.of() : scope.visibleSystemKeys();
        String requested = scope == null ? null : scope.requestedSystemKey();
        if (requested == null || requested.isBlank()) {
            return List.copyOf(new TreeSet<>(visible));
        }
        String key = requested.trim();
        if (!visible.contains(key)) {
            throw new AccessDeniedException("systemKey is not granted: " + key);
        }
        return List.of(key);
    }

    private static String normalized(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }

    private static Predicate matchesLogIdentities(HibernateCriteriaBuilder builder, Expression<String> attributes,
                                                  String userId, String sessionId, String turnId) {
        List<Predicate> possible = new ArrayList<>();
        List<Predicate> verified = new ArrayList<>();
        if (userId != null) {
            possible.add(containsUnescapedIdentity(builder, attributes, userId));
            verified.add(matchesLogIdentity(builder, attributes, USER_ID_KEYS, userId));
        }
        if (sessionId != null) {
            possible.add(containsUnescapedIdentity(builder, attributes, sessionId));
            verified.add(matchesLogIdentity(builder, attributes, SESSION_ID_KEYS, sessionId));
        }
        if (turnId != null) {
            possible.add(containsUnescapedIdentity(builder, attributes, turnId));
            verified.add(matchesLogIdentity(builder, attributes, TURN_ID_KEYS, turnId));
        }
        // Unescaped JSON strings may only have plain spaces around the value. If the row
        // contains escapes, only the structured check can rule it out.
        Predicate mayMatch = builder.or(builder.gt(builder.locate(attributes, "\\"), 0),
                builder.and(possible.toArray(Predicate[]::new)));
        return builder.isTrue(builder.<Boolean>selectCase()
                .when(mayMatch, builder.and(verified.toArray(Predicate[]::new))).otherwise(false));
    }

    private static Predicate containsUnescapedIdentity(HibernateCriteriaBuilder builder,
                                                       Expression<String> attributes, String value) {
        String pattern = "\" *" + Pattern.quote(value) + " *\"";
        return builder.isTrue(builder.function("regexp_like", Boolean.class, attributes, builder.value(pattern)));
    }

    private static Predicate matchesLogIdentity(HibernateCriteriaBuilder builder,
                                                Expression<String> attributes, List<String> keys, String value) {
        List<Predicate> matches = new ArrayList<>();
        List<Predicate> compatible = new ArrayList<>();
        var expected = builder.value(value);
        for (String key : keys) {
            // Keys come from the fixed alias lists. Guard before parsing historical malformed JSON.
            var field = builder.sql("CAST(((CASE WHEN ? IS JSON OBJECT WITH UNIQUE KEYS THEN ? ELSE '{}' END)"
                    + " FORMAT JSON).\"" + key + "\" AS VARCHAR)", String.class, attributes, attributes);
            var match = builder.sql(LOG_ATTRIBUTE_MATCH, Integer.class, field, field, field, expected);
            matches.add(builder.equal(match, 1));
            compatible.add(builder.ge(match, 0));
        }
        // At least one textual match, and every other alias must be missing or agree.
        return builder.and(builder.or(matches.toArray(Predicate[]::new)),
                builder.and(compatible.toArray(Predicate[]::new)));
    }

    private static String containsPattern(String literal) {
        String escaped = literal.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }

    private JsonNode parseMetadata(String raw) {
        if (raw == null || raw.isBlank()) return metadataMapper.createObjectNode();
        try {
            JsonNode value = metadataMapper.readTree(raw);
            return value != null && value.isObject() ? value : null;
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            return null; // Historical malformed JSON must not turn into a guessed identity.
        }
    }

    private record Scalar(String value, boolean present, boolean conflict) { }

    private static Scalar scalar(JsonNode attrs, List<String> keys, boolean identity) {
        String found = null;
        if (attrs == null) return new Scalar(null, false, false);
        for (String key : keys) {
            JsonNode node = attrs.get(key);
            if (node == null || node.isNull()) continue;
            // Drill-through identities must agree with the text-only filter. Response codes
            // are display metadata and can still be numeric.
            if (!node.isValueNode() || (identity && !node.isTextual())) {
                return new Scalar(null, true, true);
            }
            String value = node.asText();
            if (identity) value = value.trim();
            if (identity ? value.isEmpty() : value.isBlank()) continue;
            if (found != null && !found.equals(value)) return new Scalar(null, true, true);
            found = value;
        }
        return new Scalar(found, found != null, false);
    }

    private LogEntryVO toVO(LogEntity entity, JsonNode attrs, String candidate, Map<String, String> registered) {
        LogEntryVO vo = new LogEntryVO(
                entity.getId(),
                entity.getTraceId(),
                entity.getSpanId(),
                entity.getLevel(),
                entity.getServiceName(),
                masking.maskContent(entity.getMessage(), settingsService != null && settingsService.isRedactUserData()),
                entity.getTimestamp()
        );
        vo.setSystemKey(entity.getSystemKey());
        vo.setSessionId(masking.maskText(scalar(attrs, SESSION_ID_KEYS, true).value()));
        vo.setTurnId(masking.maskText(scalar(attrs, TURN_ID_KEYS, true).value()));
        if (candidate != null && entity.getSystemKey() != null
                && entity.getSystemKey().equals(registered.get(candidate))) vo.setProducer(candidate);
        Scalar code = scalar(attrs, List.of("response.code", "response_code", "responseCode"), false);
        vo.setResponseCode(masking.maskText(code.value()));
        // A transport/INFO code is not a business receipt. Without an outcome profile no
        // success/failure classification is justified, including the familiar strings 0/200.
        vo.setResponseCodeStatus(code.conflict() ? "CONFLICT" : code.present() ? "UNKNOWN" : "NOT_PROVIDED");
        return vo;
    }
}
