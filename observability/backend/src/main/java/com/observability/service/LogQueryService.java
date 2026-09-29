package com.observability.service;

import com.observability.dto.LogEntryVO;
import com.observability.model.LogEntity;
import com.observability.repository.LogRepository;
import com.observability.security.SystemQueryScope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 日志查询服务 — H2 过滤 + 分页
 */
@Slf4j
@Service
public class LogQueryService {

    private static final List<String> USER_ID_KEYS = List.of("user.id", "user_id", "userId");
    private static final List<String> SESSION_ID_KEYS =
            List.of("session.id", "session_id", "openjiuwen.session_id", "sessionId", "conversation_id");

    private final LogRepository logRepository;

    public LogQueryService(LogRepository logRepository) {
        this.logRepository = logRepository;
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
     * @param q         关键词搜索（可选）
     * @param page      页码（0-based）
     * @param size      每页大小
     * @return 分页结果
     */
    public Map<String, Object> queryLogs(Instant from, Instant to, String level,
                                          String traceId, String userId, String sessionId,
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
            if (userIdParam != null) {
                predicates.add(matchesAnyJsonAttribute(root, criteriaBuilder, USER_ID_KEYS, userIdParam));
            }
            if (sessionIdParam != null) {
                predicates.add(matchesAnyJsonAttribute(root, criteriaBuilder, SESSION_ID_KEYS, sessionIdParam));
            }
            predicates.add(root.get("systemKey").in(readable));
            query.orderBy(criteriaBuilder.desc(root.get("timestamp")));
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };

        Page<LogEntity> result = logRepository.findAll(specification, pageable);

        List<LogEntryVO> vos = result.getContent().stream()
                .map(this::toVO)
                .toList();

        if (traceIdParam != null) appliedFilters.put("traceId", traceIdParam);
        if (userIdParam != null) appliedFilters.put("userId", userIdParam);
        if (sessionIdParam != null) appliedFilters.put("sessionId", sessionIdParam);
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

    private static Predicate matchesAnyJsonAttribute(
            Root<LogEntity> root, CriteriaBuilder criteriaBuilder, List<String> keys, String value) {
        Predicate[] alternatives = keys.stream()
                .map(key -> criteriaBuilder.like(
                        root.get("attributes"), containsPattern(jsonAttribute(key, value)), '!'))
                .toArray(Predicate[]::new);
        return criteriaBuilder.or(alternatives);
    }

    private static String jsonAttribute(String key, String value) {
        String jsonEscaped = value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\b", "\\b")
                .replace("\f", "\\f")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
        return "\"" + key + "\":\"" + jsonEscaped + "\"";
    }

    private static String containsPattern(String literal) {
        String escaped = literal.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }

    private LogEntryVO toVO(LogEntity entity) {
        LogEntryVO vo = new LogEntryVO(
                entity.getId(),
                entity.getTraceId(),
                entity.getSpanId(),
                entity.getLevel(),
                entity.getServiceName(),
                entity.getMessage(),
                entity.getTimestamp()
        );
        vo.setSystemKey(entity.getSystemKey());
        return vo;
    }
}
