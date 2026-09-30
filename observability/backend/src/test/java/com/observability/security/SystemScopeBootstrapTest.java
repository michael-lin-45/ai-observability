package com.observability.security;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.UserSystemScopeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Accounts that predate the system-scope table must not be locked out of the console by the
 * upgrade itself (design §N.2.1 residual L-6); accounts created afterwards stay denied.
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
@Import({SystemScopeBootstrap.class, SystemScopeService.class})
class SystemScopeBootstrapTest {

    @Autowired
    private SystemScopeBootstrap bootstrap;

    @Autowired
    private SystemScopeService scopeService;

    @Autowired
    private AuthUserRepository userRepository;

    @Autowired
    private UserSystemScopeRepository scopeRepository;

    @Autowired
    private AuthRoleRepository roleRepository;

    @TestConfiguration
    static class DirectoryConfig {

        @Bean
        SystemDirectory systemDirectory() {
            return new SystemDirectory() {
                @Override
                public List<RegisteredSystem> systems() {
                    return List.of(
                            new RegisteredSystem("mbank-demo", "legacy-default-v1", Set.of(), "demo", "ACTIVE"),
                            new RegisteredSystem("openjiuwen", "openjiuwen-v1", Set.of(), "demo", "ACTIVE"));
                }

                @Override
                public Optional<String> systemKeyForProducer(String producer) {
                    return Optional.empty();
                }
            };
        }
    }

    @Test
    void anExistingNonAdminAccountIsSeededWithTheRegisteredSystems() {
        AuthUser operator = userRepository.saveAndFlush(account("operator-legacy", "OPERATOR"));

        bootstrap.seedExistingAccounts();

        assertThat(scopeService.visibleSystemKeys(require(operator.getId())))
                .containsExactlyInAnyOrder("mbank-demo", "openjiuwen");
    }

    @Test
    void seedingIsRepeatableAndDoesNotDuplicateGrants() {
        AuthUser viewer = userRepository.saveAndFlush(account("viewer-legacy", "VIEWER"));

        bootstrap.seedExistingAccounts();
        int afterFirst = scopeRepository.findByUserIdOrderBySystemKeyAsc(viewer.getId()).size();
        bootstrap.seedExistingAccounts();

        assertThat(scopeRepository.findByUserIdOrderBySystemKeyAsc(viewer.getId())).hasSize(afterFirst);
    }

    @Test
    void aDeliberatelyEmptiedScopeIsNotRestoredOnTheNextStart() {
        AuthUser auditor = userRepository.saveAndFlush(account("auditor-revoked", "AUDITOR"));
        bootstrap.seedExistingAccounts();
        revokeEverythingButTheMarker(auditor.getId());

        bootstrap.seedExistingAccounts();

        assertThat(scopeService.visibleSystemKeys(require(auditor.getId()))).isEmpty();
    }

    @Test
    void theMarkerRowIsNeverTreatedAsAnAuthorizedSystem() {
        AuthUser operator = userRepository.saveAndFlush(account("operator-marker", "OPERATOR"));

        bootstrap.seedExistingAccounts();

        assertThat(scopeRepository.findByUserIdOrderBySystemKeyAsc(operator.getId()))
                .anySatisfy(row -> assertThat(row.getSystemKey()).isEqualTo(SystemScopeBootstrap.SEEDED_MARKER));
        assertThat(scopeService.visibleSystemKeys(require(operator.getId())))
                .doesNotContain(SystemScopeBootstrap.SEEDED_MARKER);
    }

    private void revokeEverythingButTheMarker(Long userId) {
        List<ObsUserSystemScope> rows = scopeRepository.findByUserIdOrderBySystemKeyAsc(userId);
        rows.stream()
                .filter(row -> !SystemScopeBootstrap.SEEDED_MARKER.equals(row.getSystemKey()))
                .forEach(scopeRepository::delete);
        scopeRepository.flush();
    }

    private AuthUser require(Long id) {
        return userRepository.findById(id).orElseThrow();
    }

    private AuthRole persistedRole(String roleCode) {
        return roleRepository.findByCode(roleCode).orElseGet(() -> roleRepository.saveAndFlush(
                AuthRole.builder().code(roleCode).name(roleCode).systemRole(true)
                        .createdAt(Instant.now()).updatedAt(Instant.now()).build()));
    }

    private AuthUser account(String username, String roleCode) {
        AuthUser user = new AuthUser();
        user.setUsername(username);
        user.setDisplayName(username);
        user.setPasswordHash("{noop}x");
        user.setEnabled(true);
        user.setMustChangePassword(false);
        user.setRoles(new LinkedHashSet<>(List.of(persistedRole(roleCode))));
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        return user;
    }
}
