package com.observability.ingest;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.JsonParser;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
/** Server controlled admission loader + opaque request capability. No body-derived authority. */
public final class NativeDiagnosticIngress implements AutoCloseable {
 public static final String REQUEST_ATTRIBUTE=NativeDiagnosticIngress.class.getName()+".request";
 private final NativeDiagnosticSourceAdapter adapter;
 private final Set<String> systems;
 private NativeDiagnosticIngress(NativeDiagnosticSourceAdapter adapter,Set<String> systems){this.adapter=adapter;this.systems=Set.copyOf(systems);}
 public static NativeDiagnosticIngress disabled(){return new NativeDiagnosticIngress(new NativeDiagnosticSourceAdapter(),Set.of());}
 public static NativeDiagnosticIngress loadFile(boolean enabled,Clock clock,ObjectMapper json,Path file,String dedicated,String shared,ObsSystemRepository systems,ObsSystemProducerRepository producers){
  if(!enabled)return disabled();
  try(var input=Files.newInputStream(Objects.requireNonNull(file))){byte[] bytes=input.readNBytes(65537);if(bytes.length>65536)throw invalid();return load(true,clock,json,json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readTree(bytes),dedicated,shared,systems,producers);}
  catch(Exception failure){throw invalid();}
 }
 /** Trusted server config seam; caller JSON is not accepted here by any HTTP route. */
 public static NativeDiagnosticIngress load(boolean enabled,Clock clock,ObjectMapper json,JsonNode config,String dedicated,String shared,ObsSystemRepository systems,ObsSystemProducerRepository producers){
  if(!enabled)return disabled();
  byte[] secret=null;
  try{
   if(config==null||!config.isObject()||config.size()!=1||!config.path("sources").isArray()||config.path("sources").size()!=1)throw invalid();
   if(dedicated==null||dedicated.isBlank()||dedicated.equals(shared))throw invalid();
   secret=dedicated.getBytes(StandardCharsets.UTF_8);if(secret.length<32||secret.length>256)throw invalid();
   var source=json.treeToValue(config.path("sources").get(0),NativeDiagnosticSourceAdapter.AdmittedSource.class);
   var system=systems.findById(source.system()).orElseThrow(NativeDiagnosticIngress::invalid);
   if(!"ACTIVE".equals(system.getStatus())||!"openjiuwen-v1".equals(system.getMappingProfile())||!"java-native-diagnostic-v1".equals(source.profile()))throw invalid();
   var producer=producers.findById(source.producer()).orElseThrow(NativeDiagnosticIngress::invalid);
   if(!source.system().equals(producer.getSystemKey()))throw invalid();
   int matches=0;
   for(var row:systems.findAll()){
    JsonNode names=json.readTree(row.getResourceServiceNames());
    if(!names.isArray())throw invalid();
    for(var name:names)if(name.isTextual()&&source.service().equals(name.textValue())){if(!source.system().equals(row.getSystemKey())||!"ACTIVE".equals(row.getStatus()))throw invalid();matches++;}
   }
   if(matches!=1)throw invalid();
   return new NativeDiagnosticIngress(new NativeDiagnosticSourceAdapter(true,clock,List.of(source),secret),Set.of(source.system()));
  }catch(Exception failure){throw invalid();}finally{if(secret!=null)Arrays.fill(secret,(byte)0);}
 }
 private static IllegalArgumentException invalid(){return new IllegalArgumentException("NATIVE_DIAGNOSTIC_SOURCE_CONFIG_INVALID");}
 public Optional<RequestContext> authenticate(String presented){
  if(presented==null)return Optional.empty();byte[] bytes=presented.getBytes(StandardCharsets.UTF_8);
  try{return adapter.authenticate(bytes).map(handle->new RequestContext(adapter,handle,systems));}finally{Arrays.fill(bytes,(byte)0);}
 }
 public static RequestContext requestContext(HttpServletRequest request){if(request==null)return null;Object value=request.getAttribute(REQUEST_ATTRIBUTE);return value instanceof RequestContext context&&context.live()?context:null;}
 public void revoke(){adapter.revoke();}
 @Override public void close(){adapter.close();}
 public static final class RequestContext implements AutoCloseable {
  private final NativeDiagnosticSourceAdapter adapter;
  private final NativeDiagnosticSourceAdapter.AuthenticatedSource handle;
  private final Set<String> systems;
  private RequestContext(NativeDiagnosticSourceAdapter adapter,NativeDiagnosticSourceAdapter.AuthenticatedSource handle,Set<String> systems){this.adapter=adapter;this.handle=handle;this.systems=systems;}
  public boolean live(){return adapter.isLiveContext(handle);}
  public Set<String> allowedSystems(){return systems;}
  public NativeDiagnosticTraceBundle materialize(ObjectMapper json,JsonNode normalizedRaw){
   if(!live())return null;
   try{return NativeDiagnosticTraceBundle.materialize(json,adapter,handle,normalizedRaw);}catch(Exception malformed){throw new IllegalArgumentException("INVALID_DIAGNOSTIC_TRACE_PAYLOAD");}
  }
  @Override public void close(){adapter.release(handle);}
  @Override public String toString(){return "DiagnosticRequestContext[REDACTED]";}
 }
}
