package com.observability.security;

import java.time.Instant;
import java.util.List;

import com.observability.ingest.SystemDirectory;
import com.observability.model.ObsUserScopePair;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.repository.UserSystemScopeRepository;
import org.springframework.beans.factory.annotation.Autowired;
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
    private UserScopePairRepository userScopePairRepository;
    private AuthUserRepository userRepository;
    private AccessRevisionService accessRevisionService;
    private SecuritySessionService sessionService;

    @Autowired(required = false)
    void setUserScopePairRepository(UserScopePairRepository userScopePairRepository) {
        this.userScopePairRepository = userScopePairRepository;
    }

    @Autowired(required = false)
    void setUserRepository(AuthUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Autowired(required = false)
    void setAccessRevisionService(AccessRevisionService accessRevisionService) {
        this.accessRevisionService = accessRevisionService;
    }

    @Autowired(required = false)
    void setSessionService(SecuritySessionService sessionService) {
        this.sessionService = sessionService;
    }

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
        bumpAccessAndUser(userId, grantedBy, false);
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
        long nextRev = bumpAccessAndUser(userId, grantedBy, true);
        if (userScopePairRepository != null) {
            Instant now = Instant.now();
            List<ObsUserScopePair> activePairs = userScopePairRepository
                    .findByUserIdAndSystemKeyAndStatus(userId, key, ObsUserScopePair.STATUS_ACTIVE);
            for (ObsUserScopePair pair : activePairs) {
                if (ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())) {
                    pair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                    pair.setRevokedAt(now);
                    pair.setRevokedRevision(nextRev);
                    userScopePairRepository.save(pair);
                }
            }
            userScopePairRepository.flush();
        }
    }

    private long bumpAccessAndUser(Long userId, String actor, boolean revoke) {
        long nextRev = accessRevisionService == null ? 0L : accessRevisionService.bumpAccessRevision(actor);
        if (revoke && userRepository != null) {
            userRepository.findById(userId).ifPresent(user -> {
                boolean isSuperAdmin = user.getRoles() != null && user.getRoles().stream()
                        .anyMatch(r -> r != null && SystemScopeService.ADMIN_ROLE.equals(r.getCode()));
                if (!isSuperAdmin) {
                    user.setAuthVersion(user.getAuthVersion() + 1);
                    userRepository.saveAndFlush(user);
                    if (sessionService != null) {
                        sessionService.invalidateUserAfterCommit(userId);
                    }
                }
            });
        }
        return nextRev;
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
