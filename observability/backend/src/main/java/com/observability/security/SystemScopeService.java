package com.observability.security;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.UserSystemScopeRepository;
import org.springframework.stereotype.Service;

/** Which systems an account may query; resolved server-side, never widened by request parameters (§N.2.1). */
@Service
public class SystemScopeService {

    /** Only this role bypasses per-account grants; every other role needs an explicit grant row. */
    public static final String ADMIN_ROLE = "SUPER_ADMIN";

    private final UserSystemScopeRepository scopeRepository;
    private final SystemDirectory systemDirectory;

    public SystemScopeService(UserSystemScopeRepository scopeRepository, SystemDirectory systemDirectory) {
        this.scopeRepository = scopeRepository;
        this.systemDirectory = systemDirectory;
    }

    public Set<String> visibleSystemKeys(CurrentUserPrincipal principal) {
        return principal == null
                ? Set.of()
                : visibleSystemKeys(principal.getUserId(), principal.getRoleCodes());
    }

    public SystemScopeView snapshot(CurrentUserPrincipal principal) {
        java.util.List<String> keys = visibleSystemKeys(principal).stream().sorted().toList();
        try {
            byte[] canonical = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(keys);
            String revision = java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(canonical));
            return new SystemScopeView(keys, revision);
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Cannot encode system scope revision", impossible);
        }
    }

    /** Human list/aggregate contract: a missing grant is a refusal, never a measured empty result. */
    public java.util.List<String> requireReadableSystems(String key, CurrentUserPrincipal principal) {
        java.util.List<String> readable=new SystemQueryScope(key,visibleSystemKeys(principal)).readableSystemKeys();
        if(readable.isEmpty()) throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        return readable;
    }

    public Set<String> visibleSystemKeys(AuthUser user) {
        if (user == null || user.getId() == null) {
            return Set.of();
        }
        Set<String> roleCodes = user.getRoles() == null ? Set.of() : user.getRoles().stream()
                .map(AuthRole::getCode)
                .collect(Collectors.toSet());
        return visibleSystemKeys(user.getId(), roleCodes);
    }

    private Set<String> visibleSystemKeys(Long userId, Set<String> roleCodes) {
        Set<String> registered = systemDirectory.systems().stream()
                .map(RegisteredSystem::systemKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (userId == null) {
            return Set.of();
        }
        if (roleCodes != null && roleCodes.contains(ADMIN_ROLE)) {
            return Set.copyOf(registered);
        }
        return scopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .map(ObsUserSystemScope::getSystemKey)
                .filter(registered::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
