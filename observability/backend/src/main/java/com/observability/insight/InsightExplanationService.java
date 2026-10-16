package com.observability.insight;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.observability.ingest.IngestMaskingPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Supplements, never replaces, the rule verdict. No business writes or action execution. */
@Service
public class InsightExplanationService {
    private static final Logger AUDIT = LoggerFactory.getLogger("observability.insight.explanation.audit");
    private static final Set<String> OUTPUT_FIELDS = Set.of("conclusion", "impact", "recommendedAction", "confidence", "evidenceRefs");
    private final InsightExplanationPort port;
    private final ObjectMapper mapper;
    private final IngestMaskingPolicy masking;
    private final Duration budget;

    @Autowired
    public InsightExplanationService(ObjectProvider<InsightExplanationPort> ports, ObjectMapper mapper, IngestMaskingPolicy masking) {
        this(ports.getIfAvailable(), mapper, masking, Duration.ofMillis(500));
    }
    InsightExplanationService(InsightExplanationPort port, ObjectMapper mapper, IngestMaskingPolicy masking, Duration budget) {
        this.port = port;
        this.mapper = mapper;
        this.masking = masking;
        if (budget == null || budget.isNegative() || budget.isZero()) throw new IllegalArgumentException("Positive explanation budget required");
        this.budget = budget;
    }
    static InsightExplanationService unconfigured() {
        return new InsightExplanationService(null,new ObjectMapper(),new IngestMaskingPolicy(),Duration.ofMillis(500));
    }

    public List<Map<String,Object>> supplement(List<Map<String,Object>> findings, List<InsightMetricCoverage> coverage,
                                              InsightWindow window, boolean completeCoverage) {
        Map<String,InsightMetricCoverage> rows = new HashMap<>();
        coverage.forEach(row -> rows.put(row.metricId(), row));
        long deadline = System.nanoTime() + budget.toNanos();
        List<Map<String,Object>> result = new ArrayList<>();
        for (var finding : findings) {
            var copy = new LinkedHashMap<>(finding);
            copy.put("explanation", explain(finding, rows.get(finding.get("metricId")), window, completeCoverage, deadline));
            result.add(Collections.unmodifiableMap(copy));
        }
        return List.copyOf(result);
    }

    private Map<String,Object> explain(Map<String,Object> finding, InsightMetricCoverage row, InsightWindow window,
                                       boolean completeCoverage, long deadline) {
        if (port == null) return fallback("NOT_CONFIGURED", "", "", "");
        if (!completeCoverage || row == null || !"FRESH".equals(row.queryStatus()) || !"DEFINED".equals(row.ruleStatus())
                || row.sampleSize() <= 0 || row.value() == null || !Double.isFinite(row.value())
                || row.latestPointAt() == null || row.latestPointAt().isBefore(window.from()) || row.latestPointAt().isAfter(window.to())) {
            return fallback("EVIDENCE_INELIGIBLE", "", "", "");
        }
        String statistic = row.statistic() == null ? "" : row.statistic().toUpperCase(Locale.ROOT);
        String severity = String.valueOf(finding.get("severity"));
        if (!row.metricId().matches("[A-Z]{3}-[0-9]{3}") || !statistic.matches("[A-Z][A-Z0-9_]{0,31}")
                || !Set.of("HIGH","MEDIUM","LOW").contains(severity)) return fallback("EVIDENCE_INELIGIBLE", "", "", "");
        var request = new InsightExplanationPort.Request("insight-explanation-v1", row.metricId(), statistic,
                row.value(), row.sampleSize(), severity, window.from().toString(), window.to().toString(), List.of("metric:"+row.metricId()));
        String inputHash;
        try { inputHash = hash(mapper.writeValueAsString(request)); }
        catch (Exception ignored) { return fallback("PAYLOAD_INVALID", "", "", ""); }
        long remaining = deadline-System.nanoTime();
        if (remaining <= 0) return fallback("BUDGET_EXHAUSTED",inputHash,"","");
        CompletableFuture<InsightExplanationPort.Response> pending = null;
        String outputHash = "", modelHash = "";
        try {
            var stage = port.explain(request);
            if (stage == null) return fallback("UNAVAILABLE",inputHash,"","");
            pending = stage.toCompletableFuture();
            var response = pending.get(Math.max(1,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
            if (response == null || response.json() == null) return fallback("UNAVAILABLE",inputHash,"","");
            modelHash = hash(response.modelId() == null ? "" : response.modelId());
            if (response.json().length() > 16_384) return fallback("OUTPUT_TOO_LARGE",inputHash,"",modelHash);
            outputHash = hash(response.json());
            JsonNode node;
            try (JsonParser parser = mapper.getFactory().createParser(response.json())) {
                parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
                node = mapper.readTree(parser);
                if (parser.nextToken() != null) return fallback("INVALID_JSON",inputHash,outputHash,modelHash);
            }
            if (node == null || !node.isObject()) return fallback("INVALID_JSON",inputHash,outputHash,modelHash);
            Set<String> fields = new HashSet<>(); node.fieldNames().forEachRemaining(fields::add);
            if (!fields.equals(OUTPUT_FIELDS)) return fallback("INVALID_SCHEMA",inputHash,outputHash,modelHash);
            for (String text : List.of("conclusion","impact","recommendedAction")) {
                if (!node.get(text).isTextual() || node.get(text).textValue().isBlank() || node.get(text).textValue().length()>2000)
                    return fallback("INVALID_SCHEMA",inputHash,outputHash,modelHash);
            }
            var confidence = node.get("confidence");
            if (!confidence.isNumber() || !Double.isFinite(confidence.doubleValue()) || confidence.doubleValue()<0 || confidence.doubleValue()>1)
                return fallback("INVALID_SCHEMA",inputHash,outputHash,modelHash);
            var refs = node.get("evidenceRefs");
            if (!refs.isArray() || refs.isEmpty() || refs.size()>request.evidenceRefs().size()) return fallback("INVALID_REFERENCES",inputHash,outputHash,modelHash);
            Set<String> seen = new HashSet<>();
            for (var ref : refs) if (!ref.isTextual() || !request.evidenceRefs().contains(ref.textValue()) || !seen.add(ref.textValue()))
                return fallback("INVALID_REFERENCES",inputHash,outputHash,modelHash);
            Map<String,Object> result = audit("MODEL_SUPPLEMENT","VALIDATED",inputHash,outputHash,modelHash);
            for (String text : List.of("conclusion","impact","recommendedAction")) result.put(text, masking.maskText(node.get(text).textValue()));
            result.put("confidence",confidence.doubleValue());
            result.put("evidenceRefs",List.copyOf(seen));
            result.put("advisoryOnly",true);
            return Map.copyOf(result);
        } catch (TimeoutException ignored) {
            if (pending != null) pending.cancel(true);
            return fallback("TIMEOUT",inputHash,outputHash,modelHash);
        } catch (InterruptedException ignored) {
            if (pending != null) pending.cancel(true);
            Thread.currentThread().interrupt();
            return fallback("INTERRUPTED",inputHash,outputHash,modelHash);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            return fallback("INVALID_JSON",inputHash,outputHash,modelHash);
        } catch (Exception ignored) {
            return fallback("UNAVAILABLE",inputHash,outputHash,modelHash);
        }
    }
    private Map<String,Object> fallback(String reason,String input,String output,String model) {
        return Map.copyOf(audit("RULE_ONLY",reason,input,output,model));
    }
    private Map<String,Object> audit(String status,String reason,String input,String output,String model) {
        // Deliberately no raw exceptions, model names, payload or generated text in this journal.
        if (!input.isEmpty()) AUDIT.info("status={} reason={} inputHash={} outputHash={} modelHash={}",status,reason,input,output,model);
        return new LinkedHashMap<>(Map.of("status",status,"reason",reason,"inputHash",input,"outputHash",output,"modelHash",model));
    }
    static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
