package com.observability.ingest;
import com.fasterxml.jackson.databind.*;
import com.observability.dto.*;
/** Private same-materialization raw ordinal/DTO bundle, not an HTTP request DTO or credential issuer. */
public final class NativeDiagnosticTraceBundle {
 public record Ordinal(int resource,int scope,int span){}
 private final NativeDiagnosticSourceAdapter adapter;private final NativeDiagnosticSourceAdapter.AuthenticatedSource context;
 private final JsonNode raw;private final OtlpTracePayload payload;
 private NativeDiagnosticTraceBundle(NativeDiagnosticSourceAdapter adapter,NativeDiagnosticSourceAdapter.AuthenticatedSource context,JsonNode raw,OtlpTracePayload payload){this.adapter=adapter;this.context=context;this.raw=raw;this.payload=payload;}
 public static NativeDiagnosticTraceBundle materialize(ObjectMapper json,NativeDiagnosticSourceAdapter adapter,NativeDiagnosticSourceAdapter.AuthenticatedSource context,JsonNode normalizedRaw)throws Exception{
  JsonNode snapshot=normalizedRaw.deepCopy();return new NativeDiagnosticTraceBundle(java.util.Objects.requireNonNull(adapter),context,snapshot,json.treeToValue(snapshot,OtlpTracePayload.class));
 }
 public OtlpTracePayload payload(){return payload;}
 public boolean live(){return adapter.isLiveContext(context);}
 private static NativeDiagnosticSourceAdapter.Result empty(){return new NativeDiagnosticSourceAdapter.Result("UNTRUSTED_CONTEXT",java.util.Map.of(),java.util.Map.of());}
 public NativeDiagnosticSourceAdapter.Result project(Ordinal at,OtlpTracePayload.Span actual,String actualService,String actualSystem,OtlpMetricPayload.Scope actualScope){
  try{
   var dtoResource=payload.getResourceSpans().get(at.resource());var dtoScope=dtoResource.getScopeSpans().get(at.scope());
   if(dtoScope.getSpans().get(at.span())!=actual||actualScope!=dtoScope.getScope())return empty();
   JsonNode resource=raw.path("resourceSpans").get(at.resource());JsonNode scope=resource.path("scopeSpans").get(at.scope());JsonNode span=scope.path("spans").get(at.span());
   if(!actual.getTraceId().equals(span.path("traceId").asText())||!actual.getSpanId().equals(span.path("spanId").asText()))return empty();
   JsonNode resourceAttrs=resource.path("resource").path("attributes"),spanAttrs=span.path("attributes");
   String service=attribute(resourceAttrs,"service.name");String system=consistent(resourceAttrs,spanAttrs,"system_key","system.key");String producer=consistent(resourceAttrs,spanAttrs,"producer.id");
   String spanService=attribute(spanAttrs,"service.name");if(spanService!=null&&!java.util.Objects.equals(service,spanService))return empty();String name=text(scope.path("scope").get("name")),version=text(scope.path("scope").get("version"));
   if(!java.util.Objects.equals(service,actualService)||actualScope==null||!java.util.Objects.equals(name,actualScope.getName())||!java.util.Objects.equals(version,actualScope.getVersion()))return empty();
   var wire=new NativeDiagnosticSourceAdapter.WireSource(system,producer,service,name,version);var first=adapter.traceDiagnostics(context,NativeDiagnosticSourceAdapter.Signal.TRACE,wire,span.path("attributes"));
   if(!"SELECTED".equals(first.status()))return first;
   return adapter.traceDiagnostics(context,NativeDiagnosticSourceAdapter.Signal.TRACE,new NativeDiagnosticSourceAdapter.WireSource(actualSystem,producer,actualService,name,version),span.path("attributes"));
  }catch(RuntimeException invalid){return empty();}
 }
 private static String consistent(JsonNode resource,JsonNode span,String...keys){String found=null;for(var attrs:new JsonNode[]{resource,span})for(String key:keys){String value=attribute(attrs,key);if(value!=null){if(found!=null&&!found.equals(value))return "[AMBIGUOUS]";found=value;}}return found;}
 private static String text(JsonNode n){return n==null||n.isNull()?null:n.isTextual()?n.textValue():"[INVALID]";}
 private static String attribute(JsonNode attrs,String key){String result=null;boolean seen=false;for(var a:attrs)if(key.equals(a.path("key").asText())){if(seen)return "[AMBIGUOUS]";seen=true;var v=a.path("value");result=v.isObject()&&v.size()==1?text(v.get("stringValue")):"[INVALID]";}return result;}
}
