package com.observability.security;

import java.util.List;

/** Public scope projection: only this account's readable keys, never the whole registry. */
public record SystemScopeView(List<String> readableSystemKeys, String systemScopeRevision) {
    public SystemScopeView { readableSystemKeys=List.copyOf(readableSystemKeys); }
}
