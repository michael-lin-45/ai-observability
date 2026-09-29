package com.observability.security;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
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

    public Set<String> visibleSystemKeys(AuthUser user) {
        Set<String> registered = systemDirectory.systems().stream()
                .map(RegisteredSystem::systemKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (user == null || user.getId() == null) {
            return Set.of();
        }
        boolean administrator = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(role -> ADMIN_ROLE.equals(role.getCode()));
        if (administrator) {
            return Set.copyOf(registered);
        }
        return scopeRepository.findByUserIdOrderBySystemKeyAsc(user.getId()).stream()
                .map(ObsUserSystemScope::getSystemKey)
                .filter(registered::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
