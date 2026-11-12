package com.observability.ingest;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.Set;
/** Shape check only. Does not authorize a source, mask content, remap identities, or derive clock/metrics. */
public final class NativeDiagnosticShapeValidator {
 private static final ObjectMapper JSON=new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
 public static final Set<String> KEYS=Set.of("openjiuwen.trace.id","openjiuwen.invoke_id","openjiuwen.parent_invoke_id","openjiuwen.child_invoke_ids","openjiuwen.start_time","openjiuwen.end_time","openjiuwen.elapsed_time","openjiuwen.status","openjiuwen.agent.invoke_type","openjiuwen.agent.name");
 private NativeDiagnosticShapeValidator(){}
 public static boolean valid(String key,Object value){
  if(key==null||!KEYS.contains(key)||!(value instanceof String s)||!scalar(s))return false;
  try{return switch(key){
   case "openjiuwen.trace.id"->s.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
   case "openjiuwen.invoke_id"->nativeId(s);
   case "openjiuwen.parent_invoke_id"->s.isEmpty()||nativeId(s);
   case "openjiuwen.child_invoke_ids"->children(s);
   case "openjiuwen.start_time","openjiuwen.end_time"->{if(s.length()>64)yield false;LocalDateTime.parse(s);yield true;}
   case "openjiuwen.elapsed_time"->s.length()<=48&&s.matches("(?:[0-9]{1,16}ms|[0-9]{1,16}\\.[0-9]{2}s)");
   case "openjiuwen.status"->Set.of("start","finish","running","interrupted","error").contains(s);
   case "openjiuwen.agent.invoke_type"->Set.of("prompt","llm","plugin","workflow","chain","retriever","evalutor").contains(s);
   case "openjiuwen.agent.name"->!s.isBlank()&&s.codePointCount(0,s.length())<=128&&s.codePoints().noneMatch(cp->Character.isISOControl(cp)||Character.getType(cp)==Character.FORMAT);
   default->false;
  };}catch(Exception ignored){return false;}
 }
 private static boolean children(String s)throws Exception{
  if(s.length()>8192)return false;
  try(var p=JSON.getFactory().createParser(s)){
   com.fasterxml.jackson.databind.JsonNode root=JSON.readTree(p);if(root==null||!root.isArray()||root.size()>64||p.nextToken()!=null)return false;
   for(var x:root)if(!x.isTextual()||!nativeId(x.textValue()))return false;
   return true;
  }
 }
 private static boolean nativeId(String s){return s.matches("[A-Za-z0-9_.:-]{1,128}");}
 private static boolean scalar(String s){for(int i=0;i<s.length();i++){char c=s.charAt(i);if(Character.isHighSurrogate(c)){if(++i>=s.length()||!Character.isLowSurrogate(s.charAt(i)))return false;}else if(Character.isLowSurrogate(c))return false;}return true;}
}
