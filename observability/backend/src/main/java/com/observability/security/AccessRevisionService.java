package com.observability.security;

import com.observability.model.ObsAccessRevision;
import com.observability.repository.AccessRevisionRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Authoritative monotonic revision counters for access grants and rollup policy.
 * Fails closed when unavailable so cached or stale grants can never be reused (E03).
 */
@Service
public class AccessRevisionService {

    public static final String SCOPE_GLOBAL_ACCESS = "GLOBAL_ACCESS";
    public static final String SCOPE_ROLLUP_POLICY = "ROLLUP_POLICY";

    private final AccessRevisionRepository repository;
    private final AtomicBoolean unavailableForTest = new AtomicBoolean(false);

    public AccessRevisionService(AccessRevisionRepository repository) {
        this.repository = repository;
    }

    /** Fault injection hook for E03 fail-closed tests. */
    public void setUnavailableForTest(boolean unavailable) {
        this.unavailableForTest.set(unavailable);
    }

    public long currentAccessRevision() {
        assertAvailable();
        try {
            return repository.findById(SCOPE_GLOBAL_ACCESS)
                    .map(ObsAccessRevision::getRevision)
                    .orElseGet(() -> initializeRow(SCOPE_GLOBAL_ACCESS).getRevision());
        } catch (DataAccessException ex) {
            throw new AccessDeniedException("ACCESS_REVISION_UNAVAILABLE", ex);
        }
    }

    public long currentRollupRevision() {
        assertAvailable();
        try {
            return repository.findById(SCOPE_ROLLUP_POLICY)
                    .map(ObsAccessRevision::getRollupRevision)
                    .orElseGet(() -> initializeRow(SCOPE_ROLLUP_POLICY).getRollupRevision());
        } catch (DataAccessException ex) {
            throw new AccessDeniedException("ACCESS_REVISION_UNAVAILABLE", ex);
        }
    }

    @Transactional
    public long bumpAccessRevision(String actor) {
        assertAvailable();
        try {
            ObsAccessRevision row = repository.findByIdForUpdate(SCOPE_GLOBAL_ACCESS)
                    .orElseGet(() -> initializeRow(SCOPE_GLOBAL_ACCESS));
            long next = row.getRevision() + 1;
            row.setRevision(next);
            row.setUpdatedBy(safeActor(actor));
            row.setUpdatedAt(Instant.now());
            repository.saveAndFlush(row);
            return next;
        } catch (DataAccessException ex) {
            throw new AccessDeniedException("ACCESS_REVISION_UNAVAILABLE", ex);
        }
    }

    @Transactional
    public long bumpRollupRevision(String actor) {
        assertAvailable();
        try {
            ObsAccessRevision row = repository.findByIdForUpdate(SCOPE_ROLLUP_POLICY)
                    .orElseGet(() -> initializeRow(SCOPE_ROLLUP_POLICY));
            long next = row.getRollupRevision() + 1;
            row.setRollupRevision(next);
            row.setRevision(next);
            row.setUpdatedBy(safeActor(actor));
            row.setUpdatedAt(Instant.now());
            repository.saveAndFlush(row);
            return next;
        } catch (DataAccessException ex) {
            throw new AccessDeniedException("ACCESS_REVISION_UNAVAILABLE", ex);
        }
    }

    private void assertAvailable() {
        if (unavailableForTest.get()) {
            throw new AccessDeniedException("ACCESS_REVISION_UNAVAILABLE");
        }
    }

    private ObsAccessRevision initializeRow(String scopeKey) {
        try {
            return repository.saveAndFlush(newRow(scopeKey));
        } catch (DataAccessException ex) {
            return repository.findById(scopeKey)
                    .orElseThrow(() -> new AccessDeniedException("ACCESS_REVISION_UNAVAILABLE", ex));
        }
    }

    private ObsAccessRevision newRow(String scopeKey) {
        return ObsAccessRevision.builder()
                .scopeKey(scopeKey)
                .revision(1L)
                .rollupRevision(1L)
                .updatedBy("system")
                .updatedAt(Instant.now())
                .build();
    }

    private static String safeActor(String actor) {
        if (actor == null || actor.isBlank()) {
            return "system";
        }
        String trimmed = actor.trim();
        return trimmed.length() <= 64 ? trimmed : trimmed.substring(0, 64);
    }
}
