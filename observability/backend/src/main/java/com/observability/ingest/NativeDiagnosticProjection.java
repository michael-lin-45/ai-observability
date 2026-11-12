package com.observability.ingest;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
/** Private TEST_ONLY integration core. A record/boolean is not authenticated source authority. No production adapter installed. */
final class NativeDiagnosticProjection {
 public enum Signal { TRACE, LOG, EVENT, METRICS }
 public enum Status { NOT_ENABLED, UNTRUSTED_CONTEXT, WRONG_SIGNAL, NO_MATCH, AMBIGUOUS, SELECTED }
 public record Identity(String system,String producer,String service,String profile){}
 record ServerContext(Identity identity){}
 public record Envelope(String system,String producer,String service,String scope,String version){}
 public record Policy(Identity identity,String scope,String version,String approvedArtifactSha256){
  public Policy{if(!validIdentity(identity))throw new IllegalArgumentException("Invalid registered source");if(scope==null||scope.isBlank()||approvedArtifactSha256==null||!approvedArtifactSha256.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid diagnostic policy");}
 }
 public record Result(Status status,Map<String,String> diagnostics,Map<String,String> refused){
  public Result{diagnostics=Map.copyOf(diagnostics);refused=Map.copyOf(refused);}
 }
 private final boolean enabled;private final List<Policy> policies;private final IngestMaskingPolicy masking=new IngestMaskingPolicy();private final NativeDiagnosticStoredValue storage=new NativeDiagnosticStoredValue(masking);
 public NativeDiagnosticProjection(){this(false,List.of());}
 public NativeDiagnosticProjection(boolean enabled,List<Policy> approvedPolicies){this.enabled=enabled;policies=List.copyOf(approvedPolicies);}
 private static boolean validIdentity(Identity i){return i!=null&&i.system()!=null&&i.system().matches("[A-Za-z0-9][A-Za-z0-9-]{0,63}")&&i.producer()!=null&&i.producer().matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}")&&i.service()!=null&&i.service().matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}")&&i.profile()!=null&&i.profile().matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}");}
 private static Result empty(Status s){return new Result(s,Map.of(),Map.of());}
 Result traceDiagnostics(ServerContext context,Signal signal,Envelope wire,JsonNode attributes){
  if(!enabled)return empty(Status.NOT_ENABLED);
  if(context==null||!validIdentity(context.identity()))return empty(Status.UNTRUSTED_CONTEXT);
  if(signal!=Signal.TRACE)return empty(Status.WRONG_SIGNAL);
  if(wire==null)return empty(Status.NO_MATCH);
  var id=context.identity();
  if(id.system()==null||id.producer()==null||id.service()==null||id.profile()==null||!Objects.equals(id.service(),wire.service())
    ||wire.system()!=null&&!id.system().equals(wire.system())||wire.producer()!=null&&!id.producer().equals(wire.producer()))return empty(Status.NO_MATCH);
  var matched=policies.stream().filter(p->p.identity().equals(id)&&p.scope().equals(wire.scope())&&Objects.equals(p.version(),wire.version())).toList();
  if(matched.isEmpty())return empty(Status.NO_MATCH);if(matched.size()!=1)return empty(Status.AMBIGUOUS);
  var accepted=new LinkedHashMap<String,String>();var refused=new LinkedHashMap<String,String>();var seen=new HashSet<String>();
  if(attributes!=null&&attributes.isArray())for(var attr:attributes){
   String key=attr.path("key").isTextual()?attr.path("key").textValue():null;
   if(key==null||!key.startsWith("openjiuwen."))continue;
   if(!NativeDiagnosticShapeValidator.KEYS.contains(key)&&!key.equals("openjiuwen.meta_data"))continue;
   String safeKey=key.matches("openjiuwen\\.[A-Za-z0-9_.]{1,110}")?key:"[invalid-key]";
   if(!seen.add(key)){accepted.remove(key);refused.put(safeKey,"DUPLICATE_KEY");continue;}
   if(!NativeDiagnosticShapeValidator.KEYS.contains(key)){refused.put(safeKey,"UNCLASSIFIED_KEY");continue;}
   var raw=attr.path("value");String text=raw.isObject()&&raw.size()==1&&raw.path("stringValue").isTextual()?raw.path("stringValue").textValue():null;
   if(!NativeDiagnosticShapeValidator.valid(key,text)){refused.put(safeKey,"INVALID_NATIVE_DIAGNOSTIC_SHAPE");continue;}
   var stored=storage.project(key,text);if(!stored.accepted()){refused.put(safeKey,stored.reason());continue;}
   accepted.put(key,stored.value());
  }
  return new Result(Status.SELECTED,accepted,refused);
 }
}
