package com.observability.insight;

import com.observability.ingest.IngestMaskingPolicy;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import java.util.*;

/** Authorized window context, NOT a causal assertion about any metric finding. */
@Service
public class InsightFactEvidenceService {
    public record Result(List<Map<String,Object>> refs,String status) {
        public Result { refs=List.copyOf(refs); }
        static Result unconfigured() { return new Result(List.of(),"NOT_CONFIGURED"); }
    }
    private final InsightFactEvidenceRepository repository;
    public InsightFactEvidenceService(InsightFactEvidenceRepository repository) { this.repository=repository; }
    public Result read(InsightScopeContext scope,InsightWindow window) {
        if (scope.appliedSystems().isEmpty()) return new Result(List.of(),"NO_AUTHORIZED_SCOPE");
        List<InsightFactEvidenceRepository.Metadata> rows;
        try { rows=repository.find(scope.appliedSystems(),window); }
        catch (DataAccessException ignored) { return new Result(List.of(),"UNAVAILABLE"); }
        List<Map<String,Object>> refs=new ArrayList<>();
        boolean unsafe=false;
        for (var row : rows.stream().limit(50).toList()) {
            if (!scope.appliedSystems().contains(row.systemKey()) || !safe(row.schemaVersion(),16) || !safe(row.systemKey(),64)
                    || !safe(row.producer(),64) || !safe(row.eventId(),64) || !safe(row.sessionId(),128)) { unsafe=true; continue; }
            var identity=List.of(row.schemaVersion(),row.systemKey(),row.producer(),row.eventId());
            StringBuilder material=new StringBuilder("insight-fact-ref-v1;");
            identity.forEach(part->material.append(part.length()).append(':').append(part));
            Map<String,Object> ref=new LinkedHashMap<>();
            ref.put("refId","fact-v1:"+InsightExplanationService.hash(material.toString()));
            ref.put("relation","WINDOW_CONTEXT");
            ref.put("eventType",row.eventType()); ref.put("occurredAt",row.occurredAt().toString());
            ref.put("systemKey",row.systemKey()); ref.put("producer",row.producer()); ref.put("sessionId",row.sessionId());
            // Optional sensitive trace identity is omitted, never masked into a navigable binding.
            if (safe(row.traceId(),64)) ref.put("traceId",row.traceId());
            refs.add(Map.copyOf(ref));
        }
        String status=rows.size()>50 ? "TRUNCATED" : unsafe ? "IDENTITY_UNAVAILABLE" : refs.isEmpty() ? "WAITING_SOURCE" : "AVAILABLE";
        return new Result(refs,status);
    }
    private static boolean safe(String value,int max) {
        return value!=null && !value.isBlank() && value.length()<=max && value.equals(value.trim())
                && value.codePoints().noneMatch(Character::isISOControl)
                && !value.contains("*") && !value.contains("[REDACTED") && !IngestMaskingPolicy.wouldMaskText(value);
    }
}
