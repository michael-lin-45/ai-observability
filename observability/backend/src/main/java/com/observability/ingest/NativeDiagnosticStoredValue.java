package com.observability.ingest;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ArrayNode;
/** Private storage guard; no authentication, parser bypass, truncation, or raw-value logging. */
public final class NativeDiagnosticStoredValue {
 public record Result(boolean accepted,String value,String reason){}
 private static final ObjectMapper JSON=new ObjectMapper().enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
 private final IngestMaskingPolicy mask;
 public NativeDiagnosticStoredValue(IngestMaskingPolicy mask){this.mask=java.util.Objects.requireNonNull(mask);}
 public Result project(String key,String raw){
  if(!NativeDiagnosticShapeValidator.valid(key,raw))return reject("INVALID_NATIVE_DIAGNOSTIC_SHAPE");
  if(raw.length()>4096)return reject("NATIVE_DIAGNOSTIC_VALUE_LIMIT");
  try{
   String stored=mask.maskValue(key,raw);if(stored==null||stored.length()>4096)return reject("NATIVE_DIAGNOSTIC_VALUE_LIMIT");
   if("openjiuwen.child_invoke_ids".equals(key)){
    JsonNode parsed=JSON.readTree(stored);if(!parsed.isArray()||parsed.size()>64)return reject("INVALID_MASKED_NATIVE_CHILD_LIST");
    boolean changed=false;ArrayNode safe=JSON.createArrayNode();
    for(var child:parsed){if(!child.isTextual())return reject("INVALID_MASKED_NATIVE_CHILD_LIST");String text=mask.maskValue(key,child.textValue());if(text==null)return reject("INVALID_MASKED_NATIVE_CHILD_LIST");changed|=!text.equals(child.textValue());safe.add(text);}
    if(changed)stored=JSON.writeValueAsString(safe);
    if(stored.length()>4096)return reject("NATIVE_DIAGNOSTIC_VALUE_LIMIT");
   }
   return new Result(true,stored,null);
  }catch(java.io.IOException|RuntimeException invalid){return reject("INVALID_MASKED_NATIVE_CHILD_LIST");}
 }
 private static Result reject(String reason){return new Result(false,null,reason);}
}