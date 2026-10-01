package com.observability.security;

import java.time.Instant;
import java.util.List;

import com.observability.ingest.SystemDirectory;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.UserSystemScopeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Explicit, reviewable writes to an account's visible systems, so default-deny can be lifted by an
 * operator instead of hand-edited SQL (design §N.2.1, residual L-6b). Reads still go through
 * {@link SystemScopeService}; nothing here widens a grant by request parameter.
 */
@Service
public class SystemScopeAdminService {

    private final UserSystemScopeRepository scopeRepository;
    private final SystemDirectory systemDirectory;

    public SystemScopeAdminService(UserSystemScopeRepository scopeRepository, SystemDirectory systemDirectory) {
        this.scopeRepository = scopeRepository;
        this.systemDirectory = systemDirectory;
    }

    public List<String> grantedSystemKeys(Long userId) {
        requireUser(userId);
        return scopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .map(ObsUserSystemScope::getSystemKey)
                .filter(key -> !SystemScopeBootstrap.SEEDED_MARKER.equals(key))
                .toList();
    }

    /** Whether seeding already visited this account; revoking every grant must not undo this fact. */
    public boolean hasBeenSeeded(Long userId) {
        requireUser(userId);
        return scopeRepository.existsByUserIdAndSystemKey(userId, SystemScopeBootstrap.SEEDED_MARKER);
    }

    @Transactional
    public void grant(Long userId, String systemKey, String grantedBy) {
        requireUser(userId);
        String key = systemKey == null ? "" : systemKey.trim();
        if (key.isEmpty() || !systemDirectory.isKnownSystemKey(key)) {
            throw new IllegalArgumentException("systemKey is not a registered system: " + systemKey);
        }
        markSeeded(userId);
        if (!scopeRepository.existsByUserIdAndSystemKey(userId, key)) {
            scopeRepository.saveAndFlush(row(userId, key, grantedBy));
        }
    }

    @Transactional
    public void revoke(Long userId, String systemKey, String grantedBy) {
        requireUser(userId);
        String key = systemKey == null ? "" : systemKey.trim();
        markSeeded(userId);
        scopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .filter(row -> row.getSystemKey().equals(key))
                .forEach(scopeRepository::delete);
        scopeRepository.flush();
    }

    private void markSeeded(Long userId) {
        if (!hasBeenSeeded(userId)) {
            scopeRepository.saveAndFlush(row(userId, SystemScopeBootstrap.SEEDED_MARKER, "marker"));
        }
    }

    private ObsUserSystemScope row(Long userId, String systemKey, String grantedBy) {
        return ObsUserSystemScope.builder()
                .userId(userId)
                .systemKey(systemKey)
                .grantedBy(grantedBy)
                .createdAt(Instant.now())
                .build();
    }

    private void requireUser(Long userId) {
        if (userId == null) {
            throw new IllegalArgumentException("userId is required");
        }
    }
}
