package com.observability.service;

import com.observability.ingest.ConsoleSatisfactionRequest;
import com.observability.ingest.DemoSystemRegistrar;
import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Authenticated feedback boundary: current data scope and identity are checked in the write transaction. */
@Service
public class FeedbackWriteService {
    private final SessionRepository sessions;
    private final SystemScopeService scopes;
    private final SatisfactionService legacyAnswers;
    public FeedbackWriteService(SessionRepository sessions, SystemScopeService scopes, SatisfactionService legacyAnswers) {
        this.sessions = sessions; this.scopes = scopes; this.legacyAnswers = legacyAnswers;
    }
    public record Result(int code, Map<String,Object> data, String deniedSystemKey) {
        static Result notFound(String system) { return new Result(404, null, system); }
    }

    @Transactional
    public Result submit(ConsoleSatisfactionRequest request, CurrentUserPrincipal principal) {
        Set<String> allowed = scopes.visibleSystemKeys(
                principal, com.observability.security.PermissionCodes.OBS_INSIGHT_ACTION);
        String sid = request.getSessionId().trim();
        String system = trim(request.getSystemKey()), producer = trim(request.getProducer());
        Session row;
        if (system != null) {
            if (!allowed.contains(system)) return Result.notFound(system);
            row = sessions.findBySystemKeyAndProducerAndSessionId(system, producer, sid).orElse(null);
        } else {
            List<Session> all = sessions.findBySessionIdIn(List.of(sid));
            List<Session> candidates = all.stream().filter(s -> allowed.contains(s.getSystemKey())).toList();
            if (candidates.isEmpty()) return Result.notFound(all.isEmpty() ? null : all.get(0).getSystemKey());
            if (candidates.size() > 1) {
                List<Map<String,String>> identities = candidates.stream()
                    .sorted(Comparator.comparing(Session::getSystemKey).thenComparing(Session::getProducer))
                    .map(s -> Map.of("systemKey", s.getSystemKey(), "producer", s.getProducer(), "sessionId", sid,
                        "canonicalUrl", SessionService.canonicalSessionUrl(s.getSystemKey(), s.getProducer(), sid))).toList();
                return new Result(409, Map.of("candidates", identities, "totalElements", identities.size()), null);
            }
            row = candidates.get(0);
        }
        if (row == null) return Result.notFound(null);
        boolean answer = trim(request.getMessageId()) != null;
        if (answer) {
            // These legacy answer tables are one Demo namespace, not a cross-producer join.
            if (!DemoSystemRegistrar.DEMO_SYSTEM_KEY.equals(row.getSystemKey())
                    || !DemoSystemRegistrar.TRUSTED_DEMO_PRODUCER.equals(row.getProducer())
                    || !legacyAnswers.submitSatisfaction(sid, request.getMessageId(), request.getRating(), request.getReason())) {
                return Result.notFound(null);
            }
        } else {
            row.setSatisfactionRating(request.getRating());
            row.setSatisfactionReason(request.getReason());
            sessions.saveAndFlush(row); // feedback is not a business terminal event; keep endTime.
        }
        var data = new LinkedHashMap<String,Object>();
        data.put("sessionId", sid); data.put("systemKey", row.getSystemKey()); data.put("producer", row.getProducer());
        data.put("rating", request.getRating()); data.put("scope", answer ? "ANSWER" : "SESSION");
        if (answer) data.put("messageId", request.getMessageId().trim());
        return new Result(0, data, null);
    }
    private static String trim(String value) { return value == null || value.isBlank() ? null : value.trim(); }
}
