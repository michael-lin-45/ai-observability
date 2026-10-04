package com.observability.security;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsMigrationState;
import com.observability.repository.ObsMigrationStateRepository;
import com.observability.session.SessionIdentityMigration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.assertj.core.api.Assertions.*;

@DataJpaTest(showSql = false, properties = {
        "spring.application.name=t4-query-gate", "spring.jpa.hibernate.ddl-auto=create-drop"})
@Import(SystemScopeService.class)
class SystemScopeServiceMigrationGateTest {
    @Autowired SystemScopeService scopes;
    @Autowired ObsMigrationStateRepository states;
    @Autowired JdbcTemplate jdbc;

    private final CurrentUserPrincipal admin = CurrentUserPrincipal.from(AuthUser.builder()
            .id(1L).username("gate-admin")
            .roles(Set.of(AuthRole.builder().code("SUPER_ADMIN").build())).build());

    @TestConfiguration
    static class Directory {
        @Bean SystemDirectory systemDirectory() {
            return new SystemDirectory() {
                public List<RegisteredSystem> systems() {
                    return List.of(new RegisteredSystem("a", "profile", Set.of(), "demo", "ACTIVE"),
                            new RegisteredSystem("b", "profile", Set.of(), "demo", "ACTIVE"));
                }
                public java.util.Optional<String> systemKeyForProducer(String producer) {
                    return java.util.Optional.empty();
                }
            };
        }
    }

    @Test void absentCheckpointBlocksMergedReadButNotMeOrSingleSystem() {
        assertThat(scopes.snapshot(admin).readableSystemKeys()).containsExactly("a", "b");
        assertThat(scopes.requireReadableSystems("a", admin)).containsExactly("a");
        assertThatThrownBy(() -> scopes.requireReadableSystems(null, admin))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("MIGRATION");
    }

    @Test void failedCheckpointBlocksMergedReadEvenWithGrayProbeDisabled() {
        checkpoint("FAILED");
        assertThatThrownBy(() -> scopes.requireReadableSystems(null, admin))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test void completedHealthyMigrationAllowsAuthorizedMergedRead() {
        checkpoint("COMPLETED");
        assertThat(scopes.requireReadableSystems(null, admin)).containsExactly("a", "b");
        assertThatThrownBy(() -> scopes.requireReadableSystems("ghost", admin))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test void completedFlagCannotHideUnknownRows() {
        checkpoint("COMPLETED");
        jdbc.update("INSERT INTO sessions (system_key, producer, session_id, start_time) VALUES ('a','unknown','legacy',CURRENT_TIMESTAMP)");
        assertThatThrownBy(() -> scopes.requireReadableSystems(null, admin))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(scopes.requireReadableSystems("a", admin)).containsExactly("a");
    }

    @Test void completedFlagCannotHideAnIsolationRecord() {
        checkpoint("COMPLETED");
        jdbc.update("INSERT INTO obs_migration_isolation (migration_key, system_key, session_id, reason_code, created_at) VALUES (?,'a','legacy','NO_RELIABLE_PROVENANCE',CURRENT_TIMESTAMP)", SessionIdentityMigration.MIGRATION_KEY);
        assertThatThrownBy(() -> scopes.requireReadableSystems(null, admin))
                .isInstanceOf(AccessDeniedException.class);
    }

    private void checkpoint(String state) {
        states.saveAndFlush(ObsMigrationState.builder().migrationKey(SessionIdentityMigration.MIGRATION_KEY)
                .batchId("gate-test").state(state).completedAt(Instant.now()).build());
    }
}
