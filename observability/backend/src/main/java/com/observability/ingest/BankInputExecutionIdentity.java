package com.observability.ingest;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.observability.dto.OtlpMetricPayload;
import com.observability.security.*;
import com.observability.session.SpringTransferSessionReceipt;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Validated wire projection only. Never an SDK owner capability, Root, or ACL identity. */
@Component
public final class BankInputExecutionIdentity {
 public static final String SYSTEM="mobile-bank-jiuwen-java", PRODUCER="mobile-bank-jiuwen-java-workflow", MODE="BANK_INPUT_EXECUTION_V1";
 public static final String[] SESSION={"input_execution_id","input_execution_version","input_execution_source_mode"};
 public static final String[] OTLP={"bank.input.execution.id","bank.input.execution.version","bank.input.execution.source_mode"};
 private final SystemDirectory directory;
 public BankInputExecutionIdentity(SystemDirectory directory){this.directory=directory;}
 public record Group(String id){
  public Map<String,Object> values(boolean session){String[] k=session?SESSION:OTLP;return Map.of(k[0],id,k[1],"1",k[2],MODE);}
 }
 public static boolean reserved(String key,boolean session){return key!=null&&(session?key.startsWith("input_execution_"):key.startsWith("bank.input.execution."));}
 public static ResponseStatusException error(String reason){return new ResponseStatusException(HttpStatus.BAD_REQUEST,reason);}
 public static ResponseStatusException invalid(){return error("INPUT_EXECUTION_GROUP_INVALID");}
 public static Group group(Map<String,?> values,boolean session){
  if(values==null||values.keySet().stream().noneMatch(k->reserved(k,session)))return null;
  String[] keys=session?SESSION:OTLP;
  for(String k:values.keySet())if(reserved(k,session)&&!List.of(keys).contains(k))throw invalid();
  if(!(values.get(keys[0]) instanceof String id)||!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")||
    !"1".equals(values.get(keys[1]))||!MODE.equals(values.get(keys[2])))throw invalid();
  return new Group(id);
 }
 public void authorize(String producer){
  var auth=SecurityContextHolder.getContext().getAuthentication();
  var systems=directory==null?List.<RegisteredSystem>of():directory.systems();
  boolean active=directory!=null&&SYSTEM.equals(directory.systemKeyForProducer(PRODUCER).orElse(null))&&
    systems.stream().filter(s->SYSTEM.equals(s.systemKey())).count()==1&&systems.stream().anyMatch(s->SYSTEM.equals(s.systemKey())&&"ACTIVE".equals(s.status()));
  if(!PRODUCER.equals(producer)||!active||auth==null||!auth.isAuthenticated()||
    !(auth.getPrincipal() instanceof IngestServicePrincipal p)||!p.allowsSystem(SYSTEM)||
    auth.getAuthorities().stream().noneMatch(a->IngestTokenFilter.INGEST_AUTHORITY.equals(a.getAuthority())))throw new ScopeDenied();
 }
 public static final class ScopeDenied extends ResponseStatusException{public ScopeDenied(){super(HttpStatus.FORBIDDEN,"INPUT_EXECUTION_SCOPE_DENIED");}}
 public static Map<String,Object> without(Map<String,Object> values,boolean session){
  var copy=new LinkedHashMap<>(values);copy.keySet().removeIf(k->reserved(k,session));return copy;
 }
 public static Group typedGroup(List<OtlpMetricPayload.Attribute> attrs){
  var values=new LinkedHashMap<String,Object>();
  if(attrs!=null)for(var a:attrs)if(a!=null&&reserved(a.getKey(),false)){
   if(values.containsKey(a.getKey()))throw error("INPUT_EXECUTION_DUPLICATE_FIELD");
   if(a.getValue()==null||!a.getValue().hasExactStringValue())throw invalid();
   values.put(a.getKey(),a.getValue().getStringValue());
  }
  return group(values,false);
 }
 public static List<OtlpMetricPayload.Attribute> without(List<OtlpMetricPayload.Attribute> attrs){return attrs==null?List.of():attrs.stream().filter(a->a==null||!reserved(a.getKey(),false)).toList();}
 private static String typedProducer(List<OtlpMetricPayload.Attribute> attrs){
  String producer=null;int count=0;
  if(attrs!=null)for(var a:attrs)if(a!=null&&"producer.id".equals(a.getKey())){
   count++;if(a.getValue()==null||!a.getValue().hasExactStringValue())throw invalid();producer=a.getValue().getStringValue();
  }
  if(count>1)throw error("INPUT_EXECUTION_DUPLICATE_FIELD");return producer;
 }
 public void authorizeTyped(List<OtlpMetricPayload.Attribute> resource,List<OtlpMetricPayload.Attribute> item,boolean trace){
  String r=typedProducer(resource),i=typedProducer(item);
  if(r!=null&&i!=null)throw error("INPUT_EXECUTION_DUPLICATE_FIELD");if(trace&&r==null)throw new ScopeDenied();authorize(r!=null?r:i);
 }
 public static String attach(ObjectMapper mapper,String ordinary,Group group,boolean log){
  if(group==null)return ordinary;
  try{
   ObjectNode node=(ObjectNode)mapper.readTree(ordinary);group.values(false).forEach((k,v)->node.put(k,(String)v));
   String result=mapper.writeValueAsString(node);
   if(log&&(node.size()>256||result.getBytes(StandardCharsets.UTF_8).length>8192))throw error("OTLP_ATTRIBUTE_LIMIT");
   return result;
  }catch(JsonProcessingException e){throw invalid();}
 }
 public static void sessionShape(String schema,String type,String status,Group group){
  if(group!=null&&(!"1.1".equals(schema)||!Map.of("TURN_COMPLETED","COMPLETED","TURN_FAILED","FAILED","TURN_WAITING_USER","WAITING_USER").getOrDefault(type,"!").equals(status)))throw invalid();
 }
 private static final class RawNode{
  JsonNode tree;long start,end;boolean duplicate;
  Map<String,List<RawNode>> fields=new LinkedHashMap<>();List<RawNode> elements=new ArrayList<>();
  List<RawNode> all(String name){return fields.getOrDefault(name,List.of());}
  boolean anyDuplicate(){return duplicate||fields.values().stream().flatMap(List::stream).anyMatch(RawNode::anyDuplicate)||elements.stream().anyMatch(RawNode::anyDuplicate);}
 }
 private static RawNode read(JsonParser p,ObjectMapper mapper)throws IOException{
  RawNode n=new RawNode();n.start=p.currentTokenLocation().getByteOffset();
  if(p.currentToken()==JsonToken.START_OBJECT){
   ObjectNode tree=mapper.createObjectNode();n.tree=tree;
   while(p.nextToken()!=JsonToken.END_OBJECT){
    if(p.currentToken()!=JsonToken.FIELD_NAME)throw invalid();
    String k=p.currentName();p.nextToken();RawNode child=read(p,mapper);
    if(n.fields.containsKey(k))n.duplicate=true;
    n.fields.computeIfAbsent(k,x->new ArrayList<>()).add(child);tree.set(k,child.tree);
   }
  }else if(p.currentToken()==JsonToken.START_ARRAY){
   ArrayNode tree=mapper.createArrayNode();n.tree=tree;
   while(p.nextToken()!=JsonToken.END_ARRAY){RawNode child=read(p,mapper);n.elements.add(child);tree.add(child.tree);}
  }else n.tree=mapper.readTree(p);
  n.end=p.currentLocation().getByteOffset();return n;
 }
 private static boolean sessionTrigger(RawNode event){return event.all("safe_projection").stream().anyMatch(n->n.fields.keySet().stream().anyMatch(k->reserved(k,true)));}
 private static boolean otlpTrigger(RawNode n){
  for(RawNode k:n.all("key"))if(k.tree.isTextual()&&reserved(k.tree.asText(),false))return true;
  return n.fields.values().stream().flatMap(List::stream).anyMatch(BankInputExecutionIdentity::otlpTrigger)||n.elements.stream().anyMatch(BankInputExecutionIdentity::otlpTrigger);
 }
 public static void checkRaw(byte[] bytes,boolean session,boolean batch,ObjectMapper mapper){
  try(JsonParser p=mapper.getFactory().createParser(bytes)){
   if(p.nextToken()==null)return;RawNode root=read(p,mapper);if(p.nextToken()!=null)throw invalid();
   if(session){
    List<RawNode> events=batch?root.elements:List.of(root);boolean any=false;
    for(RawNode event:events){
     boolean execution=sessionTrigger(event);
     boolean transfer=event.all("schema_version").stream()
       .anyMatch(field->SpringTransferSessionReceipt.VERSION.equals(field.tree.asText()));
     if(!execution&&!transfer)continue;
     any=true;
     if(event.anyDuplicate())throw error(transfer?"SPRING_TRANSFER_DUPLICATE_FIELD":"INPUT_EXECUTION_DUPLICATE_FIELD");
     if(transfer&&(!event.tree.path("schema_version").isTextual()
       || !SpringTransferSessionReceipt.allowsEnvelopeFields(event.fields.keySet())))
      throw error("SPRING_TRANSFER_ENVELOPE_FIELD_NOT_ALLOWED");
     if((batch?event.end-event.start:bytes.length)>65536)throw error("EVENT_TOO_LARGE");
    }
    if(any&&batch&&(bytes.length>1048576||events.size()>100))throw error("BATCH_LIMIT_OR_SHAPE");
   }else if(otlpTrigger(root)&&root.anyDuplicate())throw error("INPUT_EXECUTION_DUPLICATE_FIELD");
  }catch(ResponseStatusException e){throw e;}catch(IOException|RuntimeException e){throw error("INVALID_JSON_PAYLOAD");}
 }
 private static boolean treeTrigger(JsonNode attrs){
  if(attrs.isArray())for(var a:attrs)if(a.path("key").isTextual()&&reserved(a.path("key").asText(),false))return true;return false;
 }
 private static Map<String,Object> protectedValues(JsonNode attrs){
  var values=new LinkedHashMap<String,Object>();
  if(attrs.isArray())for(var a:attrs)if(a.path("key").isTextual()&&reserved(a.path("key").asText(),false)){
   String k=a.path("key").asText();if(values.containsKey(k))throw error("INPUT_EXECUTION_DUPLICATE_FIELD");
   JsonNode v=a.path("value");if(!v.isObject()||v.size()!=1||!v.path("stringValue").isTextual())throw invalid();
   values.put(k,v.path("stringValue").asText());
  }return values;
 }
 private static String rawProducer(JsonNode attrs){
  String found=null;int count=0;
  if(attrs.isArray())for(var a:attrs)if("producer.id".equals(a.path("key").asText())){
   count++;var v=a.path("value");if(!v.isObject()||v.size()!=1||!v.path("stringValue").isTextual())throw invalid();found=v.path("stringValue").asText();
  }if(count>1)throw error("INPUT_EXECUTION_DUPLICATE_FIELD");return found;
 }

 private static final Set<String> APPLOG_FIVE=Set.of("producer","request.id","session.id","system.key","turn.id");
 private static final Set<String> APPLOG_RESOURCE=Set.of("service.name","service.version","deployment.environment.name","system_key","producer");
 private static final Set<String> APPLOG_LOG_FIELDS=Set.of("timeUnixNano","observedTimeUnixNano","severityNumber","severityText","body","attributes","droppedAttributesCount","flags","traceId","spanId","eventName");
 private static void closed(JsonNode object,Set<String> allowed){
  if(!object.isObject())throw invalid();
  object.fieldNames().forEachRemaining(k->{if(!allowed.contains(k))throw invalid();});
 }
 private static Map<String,String> strings(JsonNode attrs,Set<String> allowed){
  if(!attrs.isArray())throw invalid();var result=new LinkedHashMap<String,String>();
  for(var a:attrs){
   closed(a,Set.of("key","value"));
   if(a.size()!=2||!a.path("key").isTextual()||!allowed.contains(a.path("key").asText()))throw invalid();
   String key=a.path("key").asText();JsonNode value=a.path("value");
   if(result.containsKey(key))throw error("INPUT_EXECUTION_DUPLICATE_FIELD");
   if(!value.isObject()||value.size()!=1||!value.path("stringValue").isTextual())throw invalid();
   result.put(key,value.path("stringValue").asText());
  }return result;
 }
 private static boolean uuid(String value){return value!=null&&value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");}
 private static boolean hex(String value,int length){return value!=null&&value.matches("[0-9a-f]{"+length+"}")&&!value.equals("0".repeat(length));}
 private static void originalAppIds(Map<String,String> attrs){
  if(!attrs.keySet().containsAll(APPLOG_FIVE)||!PRODUCER.equals(attrs.get("producer"))||!SYSTEM.equals(attrs.get("system.key")))throw invalid();
  if(!uuid(attrs.get("request.id"))||!uuid(attrs.get("turn.id")))throw invalid();
  String session=attrs.get("session.id");
  if(session==null||!session.matches("[A-Za-z0-9_.:-]{1,128}"))throw invalid();
  // Protect only the new execution group; original identities keep their PII refusal.
  for(String k:List.of("session.id","request.id","turn.id"))if(IngestMaskingPolicy.wouldMaskText(attrs.get(k)))throw invalid();
 }
 private static void logClockAndIds(String time,String trace,String span){
  if(!hex(trace,32)||!hex(span,16)||time==null||!time.matches("[0-9]{1,19}"))throw invalid();
  try{if(Long.parseLong(time)<=0)throw invalid();}catch(NumberFormatException e){throw invalid();}
 }
 /** Source shape and original authority checked before normalization or lossy typed conversion. */
 private void appLogRaw(JsonNode resource,JsonNode scope,JsonNode item){
  closed(resource,Set.of("resource","scopeLogs","schemaUrl"));
  closed(resource.path("resource"),Set.of("attributes","droppedAttributesCount"));
  closed(scope,Set.of("scope","logRecords","schemaUrl"));
  closed(scope.path("scope"),Set.of("name","version","attributes","droppedAttributesCount"));
  closed(item,APPLOG_LOG_FIELDS);
  var allowed=new HashSet<>(APPLOG_FIVE);allowed.addAll(List.of(OTLP));
  var attrs=strings(item.path("attributes"),allowed);
  if(attrs.size()!=8)throw invalid();originalAppIds(attrs);
  var ra=strings(resource.path("resource").path("attributes"),APPLOG_RESOURCE);
  if(!PRODUCER.equals(ra.get("service.name"))||
     (ra.containsKey("producer")&&!attrs.get("producer").equals(ra.get("producer")))||
     (ra.containsKey("system_key")&&!attrs.get("system.key").equals(ra.get("system_key"))))throw invalid();
  JsonNode sc=scope.path("scope");
  if(!"bank-workflow.turn".equals(sc.path("name").asText())||
     (sc.has("attributes")&&(!sc.path("attributes").isArray()||!sc.path("attributes").isEmpty())))throw invalid();
  JsonNode body=item.path("body");
  if(!body.isObject()||body.size()!=1||!body.path("stringValue").isTextual())throw invalid();
  String event=body.path("stringValue").asText();
  if(item.has("eventName")&&(!item.path("eventName").isTextual()||!event.equals(item.path("eventName").asText())))throw invalid();
  if("workflow.turn.failed".equals(event)&&!item.has("eventName"))throw invalid();
  if(item.has("severityText")&&!item.path("severityText").isTextual())throw invalid();
  if(item.has("severityNumber")&&!item.path("severityNumber").isIntegralNumber())throw invalid();
  if(!appLogEvent(event,item.has("severityText")?item.path("severityText").asText():null,
      item.has("severityNumber")?item.path("severityNumber").bigIntegerValue().toString():null))throw invalid();
  if(!item.path("traceId").isTextual()||!item.path("spanId").isTextual())throw invalid();
  logClockAndIds(item.path("timeUnixNano").isTextual()?item.path("timeUnixNano").asText():null,item.path("traceId").asText(),item.path("spanId").asText());
  authorize(attrs.get("producer"));
 }
 /** Typed defence in depth. eventName and raw AnyValue sole-member evidence belongs to preflight. */
 public void authorizeAppLogTyped(List<OtlpMetricPayload.Attribute> resource,OtlpMetricPayload.Scope scope,
                                 com.observability.dto.OtlpLogPayload.LogRecord record){
  authorizeAppLogTypedSource(resource,scope,record,record.getAttributes());
 }
 private void authorizeAppLogTypedSource(List<OtlpMetricPayload.Attribute> resource,OtlpMetricPayload.Scope scope,
      com.observability.dto.OtlpLogPayload.LogRecord record,List<OtlpMetricPayload.Attribute> sourceAttrs){
  var attrs=new LinkedHashMap<String,String>();var allowed=new HashSet<>(APPLOG_FIVE);allowed.addAll(List.of(OTLP));
  if(sourceAttrs==null)throw invalid();
  for(var a:sourceAttrs){
   if(a==null||!allowed.contains(a.getKey())||a.getValue()==null||!a.getValue().hasExactStringValue())throw invalid();
   if(attrs.putIfAbsent(a.getKey(),a.getValue().getStringValue())!=null)throw error("INPUT_EXECUTION_DUPLICATE_FIELD");
  }
  if(attrs.size()!=8)throw invalid();originalAppIds(attrs);
  var ra=new LinkedHashMap<String,String>();
  if(resource!=null)for(var a:resource){
   if(a==null||!APPLOG_RESOURCE.contains(a.getKey())||a.getValue()==null||!a.getValue().hasExactStringValue())throw invalid();
   if(ra.putIfAbsent(a.getKey(),a.getValue().getStringValue())!=null)throw error("INPUT_EXECUTION_DUPLICATE_FIELD");
  }
  if(!PRODUCER.equals(ra.get("service.name"))||
     (ra.containsKey("producer")&&!PRODUCER.equals(ra.get("producer")))||
     (ra.containsKey("system_key")&&!SYSTEM.equals(ra.get("system_key"))))throw invalid();
  if(scope==null||!"bank-workflow.turn".equals(scope.getName())||(scope.getAttributes()!=null&&!scope.getAttributes().isEmpty())||
     !appLogEvent(record.getMessage(),record.getSeverityText(),record.getSeverityNumber()))throw invalid();
  logClockAndIds(record.getTimeUnixNano(),record.getTraceId(),record.getSpanId());
  authorize(attrs.get("producer"));
 }
 private static boolean appLogEvent(String event,String severityText,String severityNumber){
  if("workflow.turn.failed".equals(event))return "ERROR".equals(severityText)&&"17".equals(severityNumber);
  return "workflow.turn.observed".equals(event)&&(severityText==null||"INFO".equals(severityText))&&
    (severityNumber==null||"9".equals(severityNumber));
 }


 private final Object projectionOwner = new Object();
 @org.springframework.beans.factory.annotation.Autowired(required=false) private com.observability.openjiuwen.OpenJiuwenEnvelopeNormalizer actualLogNormalizer;
 @org.springframework.beans.factory.annotation.Autowired(required=false) private com.observability.openjiuwen.OpenJiuwenCompatibilityRegistry actualLogCompatibility;
 @org.springframework.beans.factory.annotation.Autowired(required=false) private com.fasterxml.jackson.databind.ObjectMapper projectionMapper;
 private static final String SERVER_SESSION_SOURCES="obs.identity.session_sources";
 private static final class RawLog {
  final JsonNode resource,scope,item;final String profile;
  RawLog(JsonNode r,JsonNode s,JsonNode i,String p){
   var rh=JsonNodeFactory.instance.objectNode();r.fields().forEachRemaining(e->{if(!"scopeLogs".equals(e.getKey()))rh.set(e.getKey(),e.getValue().deepCopy());});
   var sh=JsonNodeFactory.instance.objectNode();s.fields().forEachRemaining(e->{if(!"logRecords".equals(e.getKey()))sh.set(e.getKey(),e.getValue().deepCopy());});
   resource=rh;scope=sh;item=i.deepCopy();profile=p;
  }
 }
 public static final class Preflight {
  private final JsonNode payload;private final int rejected;private final Object owner;private final List<RawLog> logs;private boolean normalizationClaimed;
  public Preflight(JsonNode payload,int rejected){this(payload,rejected,null,List.of());}
  private Preflight(JsonNode p,int r,Object o,List<RawLog> logs){payload=p;rejected=r;owner=o;this.logs=List.copyOf(logs);}
  public JsonNode payload(){return payload.deepCopy();}public int rejected(){return rejected;}
  public boolean hasOwnedLogs(){return owner!=null&&!logs.isEmpty();}
 }
 private static final class PreparedLogs {
  private final Object owner;private final JsonNode normalized;private final int rejected;private final String jsonSnapshot;
  private PreparedLogs(Object o,JsonNode n,int r){owner=o;normalized=n.deepCopy();rejected=r;jsonSnapshot=n.toString();}
  public JsonNode payload(){return normalized.deepCopy();}public int rejected(){return rejected;}
 }
 private static final class BoundRecord {
  final Object resource,scope;final List<OtlpMetricPayload.Attribute> source;final String snapshot;
  BoundRecord(Object r,Object s,List<OtlpMetricPayload.Attribute> a,String snap){resource=r;scope=s;source=List.copyOf(a);snapshot=snap;}
 }
 /** Per-call normalization data proof, never SDK ownership, business, Root, or ACL authority. */
 public static final class NormalizedLogProjection {
  private final Object owner;private final com.observability.dto.OtlpLogPayload payload;private final String snapshot;
  private final IdentityHashMap<com.observability.dto.OtlpLogPayload.LogRecord,BoundRecord> records;
  private boolean started;
  private final Set<com.observability.dto.OtlpLogPayload.LogRecord> used=Collections.newSetFromMap(new IdentityHashMap<>());
  private NormalizedLogProjection(Object o,com.observability.dto.OtlpLogPayload p,String s,IdentityHashMap<com.observability.dto.OtlpLogPayload.LogRecord,BoundRecord> r){owner=o;payload=p;snapshot=s;records=r;}
 }
 private String currentProfile(){
  return directory==null?null:directory.systems().stream().filter(s->SYSTEM.equals(s.systemKey())).map(RegisteredSystem::mappingProfile).filter(Objects::nonNull).findFirst().orElse(null);
 }
 private static JsonNode canonical(JsonNode n,com.fasterxml.jackson.databind.ObjectMapper mapper){
  if(n.isObject()){
   var out=mapper.createObjectNode();var names=new ArrayList<String>();n.fieldNames().forEachRemaining(names::add);Collections.sort(names);
   for(String k:names){
    JsonNode v=n.get(k);
    if("attributes".equals(k)&&v.isArray()){
     var list=new ArrayList<JsonNode>();v.forEach(x->list.add(canonical(x,mapper)));list.sort(Comparator.comparing(JsonNode::toString));
     var a=mapper.createArrayNode();list.forEach(a::add);out.set(k,a);
    }else out.set(k,canonical(v,mapper));
   }return out;
  }
  if(n.isArray()){var a=mapper.createArrayNode();n.forEach(x->a.add(canonical(x,mapper)));return a;}
  // Encode node type as well as exact value, preserving header presence and raw types.
  var out=mapper.createObjectNode();out.put("type",n.getNodeType().name());out.set("value",n.deepCopy());return out;
 }
 private static String rawFingerprint(JsonNode resource,JsonNode scope,JsonNode item,com.fasterxml.jackson.databind.ObjectMapper mapper){
  var r=mapper.createObjectNode();resource.fields().forEachRemaining(e->{if(!"scopeLogs".equals(e.getKey()))r.set(e.getKey(),e.getValue().deepCopy());});
  var s=mapper.createObjectNode();scope.fields().forEachRemaining(e->{if(!"logRecords".equals(e.getKey()))s.set(e.getKey(),e.getValue().deepCopy());});
  var frame=mapper.createObjectNode();frame.set("resource",r);frame.set("scope",s);frame.set("item",item.deepCopy());
  return canonical(frame,mapper).toString();
 }
 private String expectedProvenance(RawLog raw,com.fasterxml.jackson.databind.ObjectMapper mapper,com.observability.openjiuwen.OpenJiuwenCompatibilityRegistry compatibility){
  if(!"openjiuwen-v1".equals(raw.profile))return null;
  if(compatibility==null)throw error("INPUT_EXECUTION_NORMALIZER_UNAVAILABLE");
  var candidates=new ArrayList<com.observability.openjiuwen.OpenJiuwenSessionAliasResolver.Candidate>();
  JsonNode[] arrays={raw.resource.path("resource").path("attributes"),raw.scope.path("scope").path("attributes"),raw.item.path("attributes")};
  String[] locations={"resource","scope","item"};
  for(int i=0;i<arrays.length;i++)for(var a:arrays[i])if(a.path("key").isTextual())
   candidates.add(new com.observability.openjiuwen.OpenJiuwenSessionAliasResolver.Candidate(locations[i],a.path("key").asText(),a.get("value")));
  var result=new com.observability.openjiuwen.OpenJiuwenSessionAliasResolver().resolve(candidates,compatibility.aliases("otlp-json-v1"));
  if(result.reason()!=null||result.sessionId()==null)throw invalid();
  return mapper.valueToTree(result.sourceKeys()).toString();
 }
 /** Verify complete normalized JSON headers before any lossy DTO construction, not merely UUID/ordinal. */
 private PreparedLogs prepareNormalizedLogs(Preflight pre,com.observability.openjiuwen.OpenJiuwenEnvelopeNormalizer.Result result,
    com.fasterxml.jackson.databind.ObjectMapper mapper,com.observability.openjiuwen.OpenJiuwenCompatibilityRegistry compatibility){
  if(pre.owner!=projectionOwner)throw error("INPUT_EXECUTION_PROJECTION_MISMATCH");
  if(pre.logs.isEmpty())return null;
  var remaining=new LinkedHashMap<String,ArrayDeque<RawLog>>();
  for(var raw:pre.logs)remaining.computeIfAbsent(rawFingerprint(raw.resource,raw.scope,raw.item,mapper),k->new ArrayDeque<>()).add(raw);
  JsonNode normalized=result.payload().deepCopy();int rejected=0;
  for(var r:normalized.path("resourceLogs"))for(var s:r.path("scopeLogs")){
   var items=s.path("logRecords");if(!items.isArray())continue;
   for(int index=items.size()-1;index>=0;index--){
    JsonNode item=items.get(index);if(!treeTrigger(item.path("attributes")))continue;
    try{
     var wire=item.deepCopy();var attributes=((ObjectNode)wire).putArray("attributes");
     String actualProvenance=null;int provenanceCount=0;
     for(var a:item.path("attributes")){
      if(SERVER_SESSION_SOURCES.equals(a.path("key").asText())){
       provenanceCount++;var value=a.path("value");
       if(!value.isObject()||value.size()!=1||!value.path("stringValue").isTextual())throw invalid();
       actualProvenance=value.path("stringValue").asText();
      }else attributes.add(a.deepCopy());
     }
     appLogRaw(r,s,wire);
     String key=rawFingerprint(r,s,wire,mapper);var queue=remaining.get(key);
     if(queue==null||queue.isEmpty())throw error("INPUT_EXECUTION_PROJECTION_MISMATCH");
     RawLog raw=queue.remove();
     if(!Objects.equals(raw.profile,currentProfile()))throw new ScopeDenied();
     String expected=expectedProvenance(raw,mapper,compatibility);
     if((expected==null&&provenanceCount!=0)||(expected!=null&&(provenanceCount!=1||!expected.equals(actualProvenance))))
      throw error("INPUT_EXECUTION_PROVENANCE_MISMATCH");
    }catch(ResponseStatusException mismatch){((ArrayNode)items).remove(index);rejected++;}
   }
  }
  return new PreparedLogs(projectionOwner,normalized,rejected);
 }
 public static final class NormalizedLogs {
  private final Object owner;private final PreparedLogs prepared;private final int quarantined;private boolean decoded;
  private NormalizedLogs(Object o,PreparedLogs p,int q){owner=o;prepared=p;quarantined=q;}
  public JsonNode payload(){return prepared.payload();}public int quarantined(){return quarantined+prepared.rejected();}
 }
 public boolean normalizerMatches(com.observability.openjiuwen.OpenJiuwenEnvelopeNormalizer normalizer,com.fasterxml.jackson.databind.ObjectMapper mapper){
  return actualLogNormalizer==normalizer&&projectionMapper==mapper&&actualLogCompatibility!=null;
 }
 /** Fixed injected real normalizer, never caller-provided Result/annotation/Supplier. */
 public NormalizedLogs normalizeOwnedLogs(Preflight pre){
  if(pre.owner!=projectionOwner||!pre.hasOwnedLogs()||actualLogNormalizer==null||actualLogCompatibility==null||projectionMapper==null)
   throw error("INPUT_EXECUTION_NORMALIZER_UNAVAILABLE");
  synchronized(pre){if(pre.normalizationClaimed)throw error("INPUT_EXECUTION_PROJECTION_MULTIPLICITY");pre.normalizationClaimed=true;}
  var result=actualLogNormalizer.normalize("logs",pre.payload());
  var prepared=prepareNormalizedLogs(pre,result,projectionMapper,actualLogCompatibility);
  return new NormalizedLogs(projectionOwner,prepared,result.quarantined());
 }
 private static void valueFlags(com.fasterxml.jackson.databind.node.ArrayNode flags,List<OtlpMetricPayload.Attribute> attrs){
  var parts=new ArrayList<String>();
  if(attrs!=null)for(var a:attrs)parts.add(a==null?"NULL":String.valueOf(a.getKey())+":"+(a.getValue()!=null&&a.getValue().hasExactStringValue())+":"+(a.getValue()!=null&&a.getValue().hasUnsupportedIdentity()));
  Collections.sort(parts);parts.forEach(flags::add);
 }
 private static String visibleSnapshot(com.observability.dto.OtlpLogPayload payload,com.fasterxml.jackson.databind.ObjectMapper mapper){
  var out=mapper.createObjectNode();out.set("value",canonical(mapper.valueToTree(payload),mapper));var flags=out.putArray("typeFlags");
  if(payload.getResourceLogs()!=null)for(var r:payload.getResourceLogs()){
   valueFlags(flags,r.getResource()==null?null:r.getResource().getAttributes());
   if(r.getScopeLogs()!=null)for(var s:r.getScopeLogs()){
    valueFlags(flags,s.getScope()==null?null:s.getScope().getAttributes());
    if(s.getLogRecords()!=null)for(var l:s.getLogRecords())valueFlags(flags,l.getAttributes());
   }
  }return out.toString();
 }
 public static final class DecodedLogs {
  private final com.observability.dto.OtlpLogPayload payload;private final NormalizedLogProjection projection;private final int quarantined;
  private DecodedLogs(com.observability.dto.OtlpLogPayload p,NormalizedLogProjection proof,int q){payload=p;projection=proof;quarantined=q;}
  public com.observability.dto.OtlpLogPayload payload(){return payload;}public NormalizedLogProjection projection(){return projection;}public int quarantined(){return quarantined;}
 }
 /** Decode exclusively from the sealed verified JSON. No external DTO or discarded-header coercion may mint proof. */
 public DecodedLogs decodeNormalizedLogs(NormalizedLogs normalized){
  if(normalized==null||normalized.owner!=projectionOwner||projectionMapper==null)throw error("INPUT_EXECUTION_PROJECTION_MISMATCH");
  synchronized(normalized){
   if(normalized.decoded)throw error("INPUT_EXECUTION_PROJECTION_MULTIPLICITY");
   normalized.decoded=true;var prepared=normalized.prepared;
   if(prepared.owner!=projectionOwner||!prepared.jsonSnapshot.equals(prepared.normalized.toString()))throw error("INPUT_EXECUTION_PROJECTION_MISMATCH");
   final com.observability.dto.OtlpLogPayload payload;
   try{payload=projectionMapper.treeToValue(prepared.normalized,com.observability.dto.OtlpLogPayload.class);}catch(com.fasterxml.jackson.core.JsonProcessingException invalid){throw invalid();}
   var records=new IdentityHashMap<com.observability.dto.OtlpLogPayload.LogRecord,BoundRecord>();
   if(payload.getResourceLogs()!=null)for(var r:payload.getResourceLogs())if(r.getScopeLogs()!=null)for(var s:r.getScopeLogs())if(s.getLogRecords()!=null)for(var record:s.getLogRecords()){
    if(typedGroup(record.getAttributes())==null)continue;
    if(records.containsKey(record))throw error("INPUT_EXECUTION_PROJECTION_MULTIPLICITY");
    var source=record.getAttributes().stream().filter(a->a==null||!SERVER_SESSION_SOURCES.equals(a.getKey())).toList();
    records.put(record,new BoundRecord(r,s,source,visibleRecordSnapshot(r,s,record,projectionMapper)));
   }
   var projection=new NormalizedLogProjection(projectionOwner,payload,visibleSnapshot(payload,projectionMapper),records);
   return new DecodedLogs(payload,projection,normalized.quarantined());
  }
 }
 private static String visibleRecordSnapshot(com.observability.dto.OtlpLogPayload.ResourceLog resource,
    com.observability.dto.OtlpLogPayload.ScopeLog scope,com.observability.dto.OtlpLogPayload.LogRecord record,com.fasterxml.jackson.databind.ObjectMapper mapper){
  var node=mapper.createObjectNode();node.set("resource",mapper.valueToTree(resource.getResource()));node.set("scope",mapper.valueToTree(scope.getScope()));
  node.set("record",mapper.valueToTree(record));var flags=node.putArray("typeFlags");
  valueFlags(flags,resource.getResource()==null?null:resource.getResource().getAttributes());valueFlags(flags,scope.getScope()==null?null:scope.getScope().getAttributes());valueFlags(flags,record.getAttributes());
  return canonical(node,mapper).toString();
 }
 public void beginNormalizedLogs(NormalizedLogProjection projection,com.observability.dto.OtlpLogPayload payload,com.fasterxml.jackson.databind.ObjectMapper mapper){
  if(projection==null||projection.owner!=projectionOwner||projection.payload!=payload||mapper!=projectionMapper)throw error("INPUT_EXECUTION_PROJECTION_MISMATCH");
  synchronized(projection){
   if(projection.started||!projection.snapshot.equals(visibleSnapshot(payload,mapper)))throw error("INPUT_EXECUTION_PROJECTION_MISMATCH");
   projection.started=true;
  }
 }
 public void authorizeNormalizedLog(NormalizedLogProjection projection,com.observability.dto.OtlpLogPayload payload,
    com.observability.dto.OtlpLogPayload.ResourceLog resource,com.observability.dto.OtlpLogPayload.ScopeLog scope,
    com.observability.dto.OtlpLogPayload.LogRecord record,com.fasterxml.jackson.databind.ObjectMapper mapper){
  if(projection==null||projection.owner!=projectionOwner||projection.payload!=payload||mapper!=projectionMapper)throw error("INPUT_EXECUTION_PROJECTION_MISMATCH");
  synchronized(projection){
   var bound=projection.records.get(record);
   if(bound==null||bound.resource!=resource||bound.scope!=scope||projection.used.contains(record)||
      !projection.started||!bound.snapshot.equals(visibleRecordSnapshot(resource,scope,record,mapper)))throw error("INPUT_EXECUTION_PROJECTION_MISMATCH");
   projection.used.add(record);
   // Fresh actual source/machine check. No authority is carried by the projection itself.
   authorizeAppLogTypedSource(resource.getResource()==null?null:resource.getResource().getAttributes(),scope.getScope(),record,bound.source);
  }
 }

 public Preflight preflight(String signal,JsonNode payload){
  if(!"traces".equals(signal)&&!"logs".equals(signal))return new Preflight(payload,0);
  JsonNode copy=payload.deepCopy();int rejected=0;var rawLogs=new ArrayList<RawLog>();
  String resources="traces".equals(signal)?"resourceSpans":"resourceLogs",scopes="traces".equals(signal)?"scopeSpans":"scopeLogs",items="traces".equals(signal)?"spans":"logRecords";
  for(var r:copy.path(resources))for(var s:r.path(scopes)){
   JsonNode ra=r.path("resource").path("attributes"),sa=s.path("scope").path("attributes"),list=s.path(items);
   if(!list.isArray())continue;
   for(int i=list.size()-1;i>=0;i--){
    JsonNode item=list.get(i),ia=item.path("attributes");
    if(!treeTrigger(ra)&&!treeTrigger(sa)&&!treeTrigger(ia))continue;
    try{
     if(treeTrigger(ra)||treeTrigger(sa))throw invalid();
     Group g=group(protectedValues(ia),false);if(g==null)throw invalid();
     if("logs".equals(signal)&&ia.size()>256)throw error("OTLP_ATTRIBUTE_LIMIT");
     if("logs".equals(signal)){appLogRaw(r,s,item);rawLogs.add(new RawLog(r,s,item,currentProfile()));continue;}
     String rp=rawProducer(ra),ip=rawProducer(ia),sp=rawProducer(sa);
     if(sp!=null||(rp!=null&&ip!=null))throw error("INPUT_EXECUTION_DUPLICATE_FIELD");
     if("traces".equals(signal)&&rp==null)throw new ScopeDenied();
     authorize(rp!=null?rp:ip);
     Set<String> authoritySeen=new HashSet<>();
     for(JsonNode a:List.of(ra,sa,ia))if(a.isArray())for(var kv:a)
      if(List.of("system.key","system_key","system_code").contains(kv.path("key").asText())){
       String key=kv.path("key").asText();JsonNode av=kv.path("value");
       if(!authoritySeen.add(key))throw error("INPUT_EXECUTION_DUPLICATE_FIELD");
       if(!av.isObject()||av.size()!=1||!av.path("stringValue").isTextual())throw invalid();
       if(!SYSTEM.equals(av.path("stringValue").asText()))throw new ScopeDenied();
      }
    }catch(ResponseStatusException denied){((ArrayNode)list).remove(i);rejected++;}
   }
  }return new Preflight(copy,rejected,projectionOwner,rawLogs);
 }
}
