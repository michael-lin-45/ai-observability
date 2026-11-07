package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.dto.OtlpTracePayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.model.SpanEntity;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** No server/model/network. Proves packaged class loading only, not native acceptance. */
public final class OtlpSpanSourcePackagedProbe {
    static Map<String,String> loaded(Class<?> type) throws Exception {
        byte[] bytes;
        try(var input=type.getResourceAsStream("/"+type.getName().replace('.','/')+".class")){
            if(input==null)throw new IllegalStateException("CLASS_BYTES_MISSING");bytes=input.readAllBytes();
        }
        return Map.of("class",type.getName(),"codeSource",type.getProtectionDomain().getCodeSource().getLocation().toString(),
                "sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
    }
    public static void main(String[] args) throws Exception {
        var json=new ObjectMapper();var entity=new SpanEntity();
        entity.setAttributes("{\"obs.otlp.source.v1\":\"forged\"}");
        var span=new OtlpTracePayload.Span();span.setTraceId("1234567890abcdef1234567890abcdef");
        span.setSpanId("1234567890abcdef");span.setStartTimeUnixNano("1794040000123456789");
        span.setEndTimeUnixNano("1794040000123456799");
        var scope=new OtlpMetricPayload.Scope();scope.setName("packaged.scope");
        OtlpSpanSourceEnvelope.store(json,entity,span,scope,true,new IngestMaskingPolicy());
        var source=json.readTree(entity.getAttributes()).path(OtlpSpanSourceEnvelope.KEY);
        if(!source.path("instrumentation_scope").asText().equals("packaged.scope")
                || !source.path("start_time_unix_nano").asText().equals(span.getStartTimeUnixNano()))
            throw new IllegalStateException("PACKAGED_SOURCE_MISMATCH");
        OtlpSpanSourceEnvelope.store(json,entity,span,scope,false,new IngestMaskingPolicy());
        if(json.readTree(entity.getAttributes()).has(OtlpSpanSourceEnvelope.KEY))
            throw new IllegalStateException("DISABLED_SOURCE_PRESENT");
        var result=Map.of("scope","PACKAGED_CLASS_LOADING_ONLY_NOT_NATIVE",
                "checks",List.of("typed-scope","exact-nanos","reserved-input-replaced","disabled-removes-source"),
                "loaded",List.of(loaded(OtlpSpanSourceEnvelope.class),loaded(OtlpParserService.class),loaded(OtlpTracePayload.Span.class)));
        Files.writeString(Path.of(args[0]),json.writerWithDefaultPrettyPrinter().writeValueAsString(result),StandardOpenOption.CREATE_NEW);
    }
}
