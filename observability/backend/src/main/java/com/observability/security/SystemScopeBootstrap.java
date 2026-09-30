package com.observability.security;

import java.time.Instant;
import java.util.List;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.UserSystemScopeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grants the registered systems to accounts that already exist when the scope table ships, so the
 * upgrade cannot lock the console out of its own data (design §N.2.1, residual L-6). Accounts created
 * afterwards stay denied until someone grants them, which is the default-deny ruling.
 */
@Component
public class SystemScopeBootstrap {

    private static final Logger LOGGER = LoggerFactory.getLogger(SystemScopeBootstrap.class);

    /** Marks "this account has been through scope seeding"; it is never a readable system. */
    public static final String SEEDED_MARKER = "*";

    private static final String GRANTED_BY = "bootstrap";

    private final AuthUserRepository userRepository;
    private final UserSystemScopeRepository scopeRepository;
    private final SystemDirectory systemDirectory;

    public SystemScopeBootstrap(AuthUserRepository userRepository,
                               UserSystemScopeRepository scopeRepository,
                               SystemDirectory systemDirectory) {
        this.userRepository = userRepository;
        this.scopeRepository = scopeRepository;
        this.systemDirectory = systemDirectory;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seedWhenReady() {
        int seeded = seedExistingAccounts();
        if (seeded > 0) {
            LOGGER.info("system scope seeded for {} existing account(s)", seeded);
        }
    }

    @Transactional
    public int seedExistingAccounts() {
        List<String> registered = systemDirectory.systems().stream()
                .map(RegisteredSystem::systemKey)
                .toList();
        int seeded = 0;
        for (AuthUser user : userRepository.findAll()) {
            if (user.getId() == null || !user.isEnabled() || isAdmin(user)) {
                continue;
            }
            if (scopeRepository.countByUserId(user.getId()) > 0) {
                // Already seeded, curated, or deliberately emptied: none of those is ours to undo.
                continue;
            }
            scopeRepository.saveAndFlush(row(user.getId(), SEEDED_MARKER));
            registered.forEach(systemKey -> scopeRepository.saveAndFlush(row(user.getId(), systemKey)));
            seeded++;
        }
        return seeded;
    }

    private boolean isAdmin(AuthUser user) {
        return user.getRoles() != null && user.getRoles().stream()
                .anyMatch(role -> SystemScopeService.ADMIN_ROLE.equals(role.getCode()));
    }

    private ObsUserSystemScope row(Long userId, String systemKey) {
        return ObsUserSystemScope.builder()
                .userId(userId)
                .systemKey(systemKey)
                .grantedBy(GRANTED_BY)
                .createdAt(Instant.now())
                .build();
    }
}
