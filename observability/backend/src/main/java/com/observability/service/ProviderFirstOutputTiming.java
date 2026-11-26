package com.observability.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.BankInputExecutionIdentity;
import com.observability.model.SpanEntity;
import java.time.Instant;
import java.util.*;

/** Pure read projection of the frozen first-effective-output contract. Never an ingest gate. */
public final class ProviderFirstOutputTiming {
    public static final String SOURCE = "PROVIDER_STREAM_FIRST_EFFECTIVE_OUTPUT_V1";
    private static final String PREFIX = "bank.model.";
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    private ProviderFirstOutputTiming() {}

    public record Identity(String system, String producer, String session, String turn, String trace) {}
    public record Verified(Identity identity, String requestId, String model, String modelSpanId,
                           String rootSpanId, String executionId, String kind,
                           long rootEpochNs, long dispatchEpochNs, long firstEpochNs, long elapsedNs) {
        public long requestMs() { return (firstEpochNs - rootEpochNs) / 1_000_000; }
        public long modelMs() { return elapsedNs / 1_000_000; }
        public Map<String,Object> evidence() {
            return Map.of("status", "AVAILABLE", "source", SOURCE, "kind", kind,
                    "basis", "REQUEST_ROOT_TO_FIRST_EFFECTIVE_OUTPUT", "modelSpanId", modelSpanId);
        }
        public Map<String,Object> timing() {
            var result = new LinkedHashMap<String,Object>();
            result.put("source", SOURCE); result.put("kind", kind);
            result.put("modelSpanId", modelSpanId); result.put("rootSpanId", rootSpanId);
            result.put("modelExecutionId", executionId); result.put("requestId", requestId);
            result.put("model",model);result.put("systemKey",identity.system());result.put("producer",identity.producer());
            result.put("sessionId",identity.session());result.put("turnId",identity.turn());result.put("traceId",identity.trace());
            result.put("requestTtftMs", requestMs()); result.put("modelFirstOutputMs", modelMs());
            result.put("requestBasis", "REQUEST_ROOT_TO_FIRST_EFFECTIVE_OUTPUT");
            result.put("modelBasis", "MODEL_DISPATCH_TO_FIRST_EFFECTIVE_OUTPUT");
            // Exact nanoseconds survive JSON/JavaScript without a floating-point conversion.
            result.put("rootEpochNs", Long.toString(rootEpochNs));
            result.put("dispatchEpochNs", Long.toString(dispatchEpochNs));
            result.put("firstOutputEpochNs", Long.toString(firstEpochNs));
            result.put("modelElapsedNs", Long.toString(elapsedNs));
            return result;
        }
    }

    public static boolean handles(List<SpanEntity> spans) {
        return spans != null && spans.stream().anyMatch(s -> BankInputExecutionIdentity.SYSTEM.equals(s.getSystemKey()));
    }

    public static Optional<Verified> resolve(List<SpanEntity> spans) { return resolve(spans, null); }

    public static Optional<Verified> resolve(List<SpanEntity> spans, Identity expected) {
        try { return resolveChecked(spans, expected); }
        catch (Exception malformed) { return Optional.empty(); }
    }

    private static Optional<Verified> resolveChecked(List<SpanEntity> spans, Identity expected) throws Exception {
        if (spans == null || spans.isEmpty()) return Optional.empty();
        if (spans.stream().map(SpanEntity::getTraceId).distinct().count() != 1) return Optional.empty();
        var byId = new HashMap<String,SpanEntity>();
        var attrs = new IdentityHashMap<SpanEntity,JsonNode>();
        for (var s : spans) {
            if (blank(s.getSpanId()) || byId.put(s.getSpanId(), s) != null) return Optional.empty();
            attrs.put(s, JSON.readTree(s.getAttributes() == null ? "{}" : s.getAttributes()));
        }
        // Select the final ACTUAL model first. Invalid/missing evidence on it must
        // not make an earlier model look like the final answer.
        var models = spans.stream().filter(s -> BankInputExecutionIdentity.SYSTEM.equals(s.getSystemKey()))
                .filter(s -> actualModel(s, attrs.get(s))).toList();
        SpanEntity selected = null; int highest = -1;
        for (var s : models) {
            if (s.getStartTime() == null) return Optional.empty();
            int rank = rank(s, byId, attrs);
            if (rank > highest || (rank == highest && selected != null && s.getStartTime().isAfter(selected.getStartTime()))) {
                selected = s; highest = rank;
            }
        }
        if (selected == null) return Optional.empty();
        int ties=0;
        for(var model:models) if(rank(model,byId,attrs)==highest && model.getStartTime().equals(selected.getStartTime())) ties++;
        if(ties!=1) return Optional.empty(); // only ambiguity at the final/deepest selection matters
        if (spans.stream().filter(s -> BankInputExecutionIdentity.SYSTEM.equals(s.getSystemKey()))
                .filter(s -> blank(s.getParentSpanId()) || s.getParentSpanId().chars().allMatch(c -> c == '0')).count() != 1)
            return Optional.empty();
        var chain = new HashSet<String>(); SpanEntity root = selected;
        while (!blank(root.getParentSpanId()) && !root.getParentSpanId().chars().allMatch(c -> c == '0')) {
            if (!chain.add(root.getSpanId())) return Optional.empty();
            root = byId.get(root.getParentSpanId());
            if (root == null) return Optional.empty();
        }
        JsonNode a = attrs.get(selected), r = attrs.get(root);
        if (!SOURCE.equals(text(a, PREFIX+"first_output.source"))) return Optional.empty();
        String kind = text(a, PREFIX+"first_output.kind");
        if (!Set.of("TEXT", "TOOL_CALL").contains(kind)) return Optional.empty();
        String execution = text(a, PREFIX+"execution_id");
        if (blank(execution) || blank(text(a,"gen_ai.request.model")) || !same(selected.getSystemKey(),root.getSystemKey())
                || !same(selected.getTraceId(),root.getTraceId())) return Optional.empty();
        for(var model:models) if(model!=selected && execution.equals(text(attrs.get(model),PREFIX+"execution_id"))) return Optional.empty();
        String rootSystem = consistent(r,"system.key","system_key"), modelSystem = consistent(a,"system.key","system_key");
        if ((rootSystem!=null&&!same(rootSystem,root.getSystemKey())) || (modelSystem!=null&&!same(modelSystem,selected.getSystemKey()))) return Optional.empty();
        String session = consistent(r, "session.id", "session_id", "openjiuwen.session_id", "sessionId", "conversation_id");
        String turn = consistent(r, "input.turn.id", "turn.id");
        String request = consistent(r, "input.request.id", "request.id");
        if (!same(session,text(a,PREFIX+"first_output.session_id"))
                || !same(turn,text(a,PREFIX+"first_output.turn_id"))
                || !same(request,text(a,PREFIX+"first_output.request_id"))) return Optional.empty();
        String producer = producer(r, root);
        String modelProducer = consistent(a, "producer.id", "obs.producer", "producer");
        if (blank(producer) || (modelProducer != null && !same(producer,modelProducer))) return Optional.empty();
        // Any already-present model identity aliases must agree with the witness.
        for (String[] keys : List.of(new String[]{"session.id","session_id","openjiuwen.session_id"},
                new String[]{"input.turn.id","turn.id"}, new String[]{"input.request.id","request.id"})) {
            String value = consistent(a, keys);
            String want = keys[0].startsWith("session") ? session : keys[0].contains("turn") ? turn : request;
            if (value != null && !same(value,want)) return Optional.empty();
        }
        var identity = new Identity(root.getSystemKey(),producer,session,turn,root.getTraceId());
        if (expected != null && !expected.equals(identity)) return Optional.empty();
        long dispatch = integer(a,PREFIX+"dispatch.epoch_ns",true);
        long first = integer(a,PREFIX+"first_output.epoch_ns",true);
        long elapsed = integer(a,PREFIX+"time_to_first_output_ns",false);
        if (Math.subtractExact(first,dispatch) != elapsed) return Optional.empty();
        long rootNs = epoch(root.getStartTime());
        // Provider Instant.now sampling and OTel epoch conversion are different
        // clock bases. Do not impose unfrozen nanosecond containment or tolerance.
        if (rootNs<=0 || root.getClockSkewReason()!=null || selected.getClockSkewReason()!=null
                || first < rootNs) return Optional.empty();
        Math.subtractExact(first,rootNs);
        return Optional.of(new Verified(identity,request,text(a,"gen_ai.request.model"),selected.getSpanId(),
                root.getSpanId(),execution,kind,rootNs,dispatch,first,elapsed));
    }

    private static boolean actualModel(SpanEntity s, JsonNode a) {
        String op = s.getOperationName();
        return op != null
                && !"SERVER".equalsIgnoreCase(s.getKind())
                && (op.endsWith(".model") || op.contains("-LLM") || op.startsWith("llm:"));
    }
    private static int rank(SpanEntity s, Map<String,SpanEntity> byId, Map<SpanEntity,JsonNode> attrs) {
        var seen = new HashSet<String>();
        while (s != null && seen.add(s.getSpanId())) {
            String layer = text(attrs.get(s),"agent.layer");
            String op = s.getOperationName();
            for (int i=2;i>=0;i--) if ((layer!=null && layer.startsWith("L"+i)) || (op!=null && op.startsWith("L"+i))) return i;
            s = byId.get(s.getParentSpanId());
        }
        return -1;
    }
    private static String producer(JsonNode a, SpanEntity root) {
        String actual = consistent(a,"producer.id","obs.producer","producer");
        // Existing ingest validates this reserved group and authorizes its fixed
        // bank system/producer. Reuse that approved root mapping, not a free alias.
        var reserved = new LinkedHashMap<String,Object>();
        a.fields().forEachRemaining(e -> {
            if (BankInputExecutionIdentity.reserved(e.getKey(),false))
                reserved.put(e.getKey(),e.getValue().isTextual()?e.getValue().textValue():e.getValue());
        });
        boolean protectedBank = BankInputExecutionIdentity.SYSTEM.equals(root.getSystemKey())
                && BankInputExecutionIdentity.group(reserved,false) != null;
        if (!protectedBank) return null;
        if (actual != null && !BankInputExecutionIdentity.PRODUCER.equals(actual)) return null;
        return BankInputExecutionIdentity.PRODUCER;
    }
    private static String consistent(JsonNode a, String... keys) {
        String result=null;
        for(String key:keys) if(a.has(key)) {
            String value=text(a,key);
            if(blank(value) || (result!=null && !result.equals(value))) throw new IllegalArgumentException("identity conflict");
            result=value;
        }
        return result;
    }
    private static String text(JsonNode a,String key) { var n=a==null?null:a.get(key);return n!=null&&n.isTextual()?n.textValue():null; }
    private static long integer(JsonNode a,String key,boolean positive) {
        var n=a.get(key);
        String value=n!=null&&(n.isIntegralNumber()||n.isTextual())?n.asText():"";
        if(!value.matches("[0-9]+")) throw new IllegalArgumentException("integer nanoseconds required");
        long parsed=Long.parseLong(value);
        if(positive&&parsed==0) throw new IllegalArgumentException("positive epoch required");
        return parsed;
    }
    private static long epoch(Instant i) {return Math.addExact(Math.multiplyExact(i.getEpochSecond(),1_000_000_000L),i.getNano());}
    private static boolean blank(String s) {return s==null||s.isBlank();}
    private static boolean same(String a,String b) {return !blank(a)&&a.equals(b);}
}
