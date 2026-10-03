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
    private final ScopeMigrationCheckpoint checkpoint;
    private final org.springframework.transaction.support.TransactionTemplate transaction;

    public SystemScopeBootstrap(AuthUserRepository userRepository,
                               UserSystemScopeRepository scopeRepository,
                               SystemDirectory systemDirectory,
                               ScopeMigrationCheckpoint checkpoint,
                               org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.userRepository = userRepository;
        this.scopeRepository = scopeRepository;
        this.systemDirectory = systemDirectory;
        this.checkpoint = checkpoint;
        this.transaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seedWhenReady() {
        int seeded = seedExistingAccounts();
        if (seeded > 0) {
            LOGGER.info("system scope seeded for {} existing account(s)", seeded);
        }
    }

    public synchronized int seedExistingAccounts() {
        var previous=checkpoint.current();
        if(previous.isPresent()) {
            if("COMPLETED".equals(previous.get().getState())) return 0;
            if(!"PREPARED".equals(previous.get().getState()))
                throw new IllegalStateException("System scope migration requires operator recovery: " + previous.get().getState());
        }
        List<AuthUser> existing = transaction.execute(status -> {
            List<AuthUser> users=userRepository.findAll();
            users.forEach(this::isAdmin);
            return users;
        });
        long cutoff = existing.stream().map(AuthUser::getId).filter(java.util.Objects::nonNull)
                .mapToLong(Long::longValue).max().orElse(0L);
        var migration = checkpoint.prepare(cutoff);
        if ("COMPLETED".equals(migration.getState())) return 0;
        if (!"PREPARED".equals(migration.getState())) {
            throw new IllegalStateException("System scope migration requires operator recovery: " + migration.getState());
        }
        checkpoint.transition("RUNNING");
        try {
            int seeded = transaction.execute(status -> seedFrozenAccounts(existing, migration.getCutoffUserId()));
            checkpoint.transition("COMPLETED");
            return seeded;
        } catch (RuntimeException failure) {
            checkpoint.transition("FAILED");
            throw failure;
        }
    }

    private int seedFrozenAccounts(List<AuthUser> existing, long cutoff) {
        List<String> registered = systemDirectory.systems().stream()
                .map(RegisteredSystem::systemKey)
                .toList();
        int seeded = 0;
        for (AuthUser user : existing) {
            if (user.getId() == null || user.getId() > cutoff || !user.isEnabled() || isAdmin(user)) {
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
