package com.observability.security;

import com.observability.dto.ApiResponse;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;

/** Shared human query boundary; input parameters only narrow the authenticated scope. */
public final class ScopedReadResponse {
    private ScopedReadResponse() { }
    public static SystemQueryScope scope(SystemScopeService service,String key,CurrentUserPrincipal principal) {
        List<String> readable=service==null?List.of():service.requireReadableSystems(key,principal);
        if(readable.isEmpty()) throw new AccessDeniedException("NO_SYSTEM_SCOPE");
        return new SystemQueryScope(key,new LinkedHashSet<>(readable));
    }
    public static <T> ApiResponse<T> withScope(ApiResponse<T> response,SystemQueryScope scope) {
        Map<String,Object> meta=new LinkedHashMap<>();
        if(response.getMeta()!=null) meta.putAll(response.getMeta());
        meta.put("applied_systems",scope.readableSystemKeys());
        meta.put("scope_kind",scope.requestedSystemKey()==null?"AUTHORIZED_SET":"SYSTEM");
        response.setMeta(meta); return response;
    }
    public static <T> ApiResponse<T> unavailable(SystemQueryScope scope,String reason,String replacement) {
        ApiResponse<T> response=withScope(ApiResponse.error(503,"SOURCE_SCOPE_UNAVAILABLE"),scope);
        response.getMeta().put("sourceStatus","UNAVAILABLE");
        response.getMeta().put("reason",reason);
        response.getMeta().put("replacement",replacement);
        return response;
    }
}
