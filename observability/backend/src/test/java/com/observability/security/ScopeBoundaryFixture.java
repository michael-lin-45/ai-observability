package com.observability.security;

import java.util.Set;
import org.springframework.security.access.AccessDeniedException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;

/** Controller-only mock boundary; the real JDBC migration gate has separate integration tests. */
public final class ScopeBoundaryFixture {
    private ScopeBoundaryFixture() { }
    public static void grant(SystemScopeService service, String... keys) {
        Set<String> granted = Set.of(keys);
        when(service.visibleSystemKeys((CurrentUserPrincipal) any())).thenReturn(granted);
        doAnswer(call -> {
            var applied = new SystemQueryScope(call.getArgument(0), granted).readableSystemKeys();
            if (applied.isEmpty()) throw new AccessDeniedException("NO_SYSTEM_SCOPE");
            return applied;
        }).when(service).requireReadableSystems(any(), any());
    }

    public static void grantForOperation(SystemScopeService service, String permission, String... keys) {
        Set<String> granted = Set.of(keys);
        doAnswer(call -> {
            var applied = new SystemQueryScope(call.getArgument(0), granted).readableSystemKeys();
            if (applied.isEmpty()) throw new AccessDeniedException("NO_SYSTEM_SCOPE");
            return applied;
        }).when(service).requireReadableSystems(any(), org.mockito.ArgumentMatchers.eq(permission), any());
    }
}
