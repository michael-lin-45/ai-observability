package com.observability.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.observability.ingest.BusinessResultProjectionValidator;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionTurnRepository;
import com.observability.session.SessionFactEvent;
import com.observability.session.SessionFactEventRepository;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Approved deployment-only mapping. Never a request/Span-supplied producer alias. */
public final class TraceRootFactBinding {
    private static final String SYSTEM="mobile-bank-jiuwen-java", ROOT="intent-bank-router";
    private static final String PRODUCER="mobile-bank-jiuwen-java-e2e";
    private final SystemDirectory directory;
    private final SessionFactEventRepository facts;
    private final SessionTurnRepository turns;
    private final ObjectMapper mapper;
    private final String profileSha;
    private final boolean sdkInputEnabled;

    private TraceRootFactBinding(SystemDirectory directory, SessionFactEventRepository facts,
            SessionTurnRepository turns, ObjectMapper mapper, String profileSha, boolean sdkInputEnabled) {
        this.directory=directory;this.facts=facts;this.turns=turns;this.mapper=mapper;this.profileSha=profileSha;
        this.sdkInputEnabled=sdkInputEnabled;
    }

    static TraceRootFactBinding load(String file, String expectedSha, SystemDirectory directory,
            SessionFactEventRepository facts, SessionTurnRepository turns, ObjectMapper mapper) {
        try {
            if(file==null || file.isBlank() || expectedSha==null || !expectedSha.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException();
            Path path=Path.of(file);
            if(!Files.isRegularFile(path) || Files.isSymbolicLink(path) || Files.size(path)>8192)
                throw new IllegalArgumentException();
            byte[] bytes=Files.readAllBytes(path);
            if(bytes.length>8192 || !expectedSha.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))))
                throw new IllegalArgumentException();
            ObjectMapper strict=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            JsonNode node=strict.readTree(bytes);
            if(node==null || !node.isObject())throw new IllegalArgumentException();
            Set<String> names=new HashSet<>();node.fieldNames().forEachRemaining(names::add);
            if(!node.isObject() || !names.equals(Set.of("schemaVersion","systemKey","rootServiceName","sessionProducer","entryProfileId"))
                    || !node.path("schemaVersion").isInt()
                    || !text(node,"systemKey",SYSTEM) || !text(node,"rootServiceName",ROOT)
                    || !text(node,"sessionProducer",PRODUCER))throw new IllegalArgumentException();
            boolean sdkInputEnabled=node.path("schemaVersion").intValue()==2
                    && text(node,"entryProfileId","consumer-sdk-root-v2");
            boolean legacy=node.path("schemaVersion").intValue()==1
                    && text(node,"entryProfileId","consumer-restricted-recovery-v1");
            if(!legacy && !sdkInputEnabled)throw new IllegalArgumentException();
            TraceRootFactBinding binding=new TraceRootFactBinding(directory,facts,turns,strict,expectedSha,sdkInputEnabled);
            if(binding.registered()==null)throw new IllegalArgumentException();
            return binding;
        } catch(Exception invalid) {
            // Profile files might accidentally contain secrets; do not echo parser text or paths.
            throw new IllegalStateException("TRACE_ROOT_FACT_BINDING_INVALID");
        }
    }

    private static boolean text(JsonNode node,String field,String expected) {
        return node.path(field).isTextual() && expected.equals(node.path(field).textValue());
    }
    private RegisteredSystem registered() {
        List<RegisteredSystem> owners=directory.systems().stream()
                .filter(s->s.resourceServiceNames().contains(ROOT)).toList();
        if(owners.size()!=1 || !SYSTEM.equals(owners.get(0).systemKey()) || !"ACTIVE".equals(owners.get(0).status())
                || !directory.systemKeyForProducer(PRODUCER).filter(SYSTEM::equals).isPresent())return null;
        return owners.get(0);
    }
    public boolean handles(List<SpanEntity> snapshot) {
        return snapshot.stream().anyMatch(s->ROOT.equals(s.getServiceName()));
    }
    public record Projection(String businessStatus,String sessionId,String rootSpanId,String eventId,String turnId) {}
    public Map<String,Object> evidence(Projection p) {
        return p==null?Map.of("status","WAITING_SOURCE","reason","ROOT_FACT_BINDING_UNRESOLVED","profileSha256",profileSha)
                :Map.of("status","AVAILABLE","source","REGISTERED_ROOT_FACT","profileSha256",profileSha,
                        "eventId",p.eventId(),"turnId",p.turnId(),"rootSpanId",p.rootSpanId());
    }

    public Optional<Projection> resolve(String traceId,List<SpanEntity> snapshot) {
        // Registry/repository failures propagate. They are never an empty successful query.
        RegisteredSystem owner=registered();if(owner==null)return Optional.empty();
        Map<String,SpanEntity> byId=new HashMap<>();List<SpanEntity> roots=new ArrayList<>();
        for(SpanEntity span:snapshot) {
            if(!SYSTEM.equals(span.getSystemKey()) || !owner.resourceServiceNames().contains(span.getServiceName())
                    || !traceId.equals(span.getTraceId()) || blank(span.getSpanId())
                    || byId.put(span.getSpanId(),span)!=null)return Optional.empty();
            if(noParent(span.getParentSpanId()))roots.add(span);
        }
        if(roots.size()!=1)return Optional.empty();
        SpanEntity root=roots.get(0);
        boolean sdkOperation="agent.root.sdk_input".equals(root.getOperationName());
        boolean sdkInput="INTERNAL".equals(root.getKind()) && sdkOperation;
        if(sdkInputEnabled && sdkOperation && !sdkInput)return Optional.empty();
        if(!ROOT.equals(root.getServiceName()) || !("SERVER".equals(root.getKind())
                || (sdkInputEnabled && sdkInput)))return Optional.empty();
        // Memoized ancestry proves every node reaches this one Root, including cycle rejection.
        Set<String> connected=new HashSet<>(Set.of(root.getSpanId()));
        for(SpanEntity span:snapshot) {
            Set<String> path=new HashSet<>();SpanEntity cursor=span;
            while(!connected.contains(cursor.getSpanId())) {
                if(!path.add(cursor.getSpanId()) || noParent(cursor.getParentSpanId()))return Optional.empty();
                cursor=byId.get(cursor.getParentSpanId());if(cursor==null)return Optional.empty();
            }
            connected.addAll(path);
        }
        try {
            if(root.getAttributes()==null)return Optional.empty();
            JsonNode attributes=mapper.readTree(root.getAttributes());
            if(attributes==null || !attributes.isObject())return Optional.empty();
            JsonNode canonical=attributes.path("session.id");
            if(!canonical.isTextual() || blank(canonical.textValue()) || !canonical.textValue().equals(canonical.textValue().trim())
                    || canonical.textValue().length()>128)return Optional.empty();
            String sid=canonical.textValue();
            for(SpanEntity span:snapshot) {
                if(span.getAttributes()==null)return Optional.empty();
                JsonNode attrs=mapper.readTree(span.getAttributes());
                if(attrs==null || !attrs.isObject())return Optional.empty();
                for(String field:List.of("session.id","session_id","openjiuwen.session_id","sessionId","conversation_id"))
                    if(attrs.has(field) && !text(attrs,field,sid))return Optional.empty();
                if(attrs.has("obs.producer") && !text(attrs,"obs.producer",PRODUCER))return Optional.empty();
            }
            List<SessionFactEvent> exactFacts=facts.findByTraceIdAndSystemKey(traceId,SYSTEM).stream()
                    .filter(f->SYSTEM.equals(f.getSystemKey()) && PRODUCER.equals(f.getProducer())
                            && sid.equals(f.getSessionId()) && traceId.equals(f.getTraceId())).toList();
            if(exactFacts.size()!=1)return Optional.empty();
            SessionFactEvent fact=exactFacts.get(0);
            // SDK Span coordinates only select a persisted private-input fact. They never decide its outcome.
            // The ordinary SERVER profile retains its original contract without requiring this new coordinate.
            if(sdkInput && (blank(fact.getTurnId()) || !text(attributes,"turn.id",fact.getTurnId())))return Optional.empty();
            var exactTurns=turns.findBySystemKeyAndProducerAndSessionIdAndTraceId(SYSTEM,PRODUCER,sid,traceId);
            if(exactTurns.size()!=1)return Optional.empty();
            var turn=exactTurns.get(0);
            if(blank(fact.getEventId()) || blank(fact.getTurnId()) || fact.getSequenceNo()==null || fact.getSequenceNo()<1
                    || !fact.getTurnId().equals(turn.getTurnId()) || !fact.getSequenceNo().equals(turn.getSequenceNo())
                    || fact.getStatus()==null || !fact.getStatus().equalsIgnoreCase(turn.getStatus()))return Optional.empty();
            String state=businessStatus(fact);
            return state==null?Optional.empty():Optional.of(new Projection(state,sid,root.getSpanId(),fact.getEventId(),fact.getTurnId()));
        } catch(JsonProcessingException malformedPersistedIdentity) {
            return Optional.empty();
        }
    }

    private String businessStatus(SessionFactEvent fact) throws JsonProcessingException {
        String raw=fact.getSafeProjectionJson();
        if(raw==null || raw.getBytes(StandardCharsets.UTF_8).length>BusinessResultProjectionValidator.MAX_EVENT_BYTES)return null;
        Map<String,Object> projection=mapper.readValue(raw,new TypeReference<>(){});
        if(projection==null)return null;
        if("1.0".equals(fact.getSchemaVersion()) && "TURN_STARTED".equals(fact.getEventType())
                && "ACTIVE".equals(fact.getStatus()) && !projection.containsKey("business_result"))return "ACTIVE";
        if(!"1.1".equals(fact.getSchemaVersion()))return null;
        Map<String,String> statuses=Map.of("TURN_WAITING_USER","WAITING_USER","TURN_COMPLETED","COMPLETED","TURN_FAILED","FAILED");
        if(!Objects.equals(statuses.get(fact.getEventType()),fact.getStatus()))return null;
        try {
            Map<String,Object> body=BusinessResultProjectionValidator.validateEnvelope(projection);
            if("TURN_WAITING_USER".equals(fact.getEventType()))return body==null?"WAITING_USER":null;
            if(body==null)return null;
            String summary=(String)body.get("summary");
            Set<String> outcomes=new HashSet<>();
            for(Object op:(List<?>)body.get("operations"))outcomes.add((String)((Map<?,?>)op).get("outcome"));
            if(outcomes.size()!=1 || !outcomes.contains(summary))return null;
            return Set.of("COMPLETED","FAILED","CANCELLED").contains(summary)?summary:null;
        } catch(IllegalArgumentException invalidBusinessObject) { return null; }
    }
    private static boolean blank(String value){return value==null || value.isBlank();}
    private static boolean noParent(String id){return blank(id) || id.chars().allMatch(c->c=='0');}
}
