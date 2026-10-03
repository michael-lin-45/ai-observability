package com.observability.security;

import com.observability.model.ObsMigrationState;
import com.observability.repository.ObsMigrationStateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.UUID;

/** Separate transactions retain a failed checkpoint even when scope writes roll back. */
@Service
public class ScopeMigrationCheckpoint {
    public static final String KEY="system-scope-v1";
    private final ObsMigrationStateRepository states;
    public ScopeMigrationCheckpoint(ObsMigrationStateRepository states) { this.states=states; }
    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public java.util.Optional<ObsMigrationState> current() { return states.findById(KEY); }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public ObsMigrationState prepare(long cutoff) {
        return states.findById(KEY).orElseGet(() -> states.saveAndFlush(ObsMigrationState.builder()
                .migrationKey(KEY).batchId(UUID.randomUUID().toString()).cutoffUserId(cutoff)
                .state("PREPARED").evidenceRef("migration/system-scope-v1").build()));
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void transition(String state) {
        ObsMigrationState row=states.findById(KEY).orElseThrow();
        row.setState(state);
        if("RUNNING".equals(state)) row.setStartedAt(Instant.now());
        if("COMPLETED".equals(state)) row.setCompletedAt(Instant.now());
        states.saveAndFlush(row);
    }
}
