package com.observability.security;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.UserSystemScopeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/** Which systems an account may query, resolved server-side from grants plus the directory (§N.2.1). */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
@Import(SystemScopeService.class)
class SystemScopeServiceTest {

    @Autowired
    private SystemScopeService scopeService;

    @Autowired
    private UserSystemScopeRepository scopeRepository;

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
                public java.util.Optional<String> systemKeyForProducer(String producer) {
                    return java.util.Optional.empty();
                }
            };
        }
    }

    @Test
    void superAdministratorSeesEveryRegisteredSystem() {
        assertThat(scopeService.visibleSystemKeys(user(1L, "SUPER_ADMIN")))
                .containsExactlyInAnyOrder("mbank-demo", "openjiuwen");
    }

    @Test
    void grantedAccountSeesOnlyTheSystemsGrantedToIt() {
        grant(2L, "openjiuwen");

        assertThat(scopeService.visibleSystemKeys(user(2L, "VIEWER"))).containsExactly("openjiuwen");
    }

    @Test
    void anAccountWithoutGrantsSeesNothingRatherThanEverything() {
        assertThat(scopeService.visibleSystemKeys(user(3L, "VIEWER"))).isEmpty();
    }

    @Test
    void aGrantPointingAtAnUnregisteredSystemYieldsNoAccess() {
        grant(4L, "ghost-system");

        assertThat(scopeService.visibleSystemKeys(user(4L, "OPERATOR"))).isEmpty();
    }

    @Test
    void theWebPrincipalResolvesTheSameScopeAsTheEntity() {
        grant(7L, "openjiuwen");
        AuthUser entity = user(7L, "VIEWER");

        Set<String> viaPrincipal = scopeService.visibleSystemKeys(
                com.observability.security.CurrentUserPrincipal.from(entity));

        assertThat(viaPrincipal).isEqualTo(scopeService.visibleSystemKeys(entity));
    }

    @Test
    void anAdministratorPrincipalSeesTheWholeDirectory() {
        assertThat(scopeService.visibleSystemKeys(
                com.observability.security.CurrentUserPrincipal.from(user(8L, "SUPER_ADMIN"))))
                .containsExactlyInAnyOrder("mbank-demo", "openjiuwen");
    }

    private void grant(Long userId, String systemKey) {
        scopeRepository.saveAndFlush(ObsUserSystemScope.builder()
                .userId(userId)
                .systemKey(systemKey)
                .grantedBy("seed")
                .createdAt(Instant.now())
                .build());
    }

    private AuthUser user(Long id, String roleCode) {
        return AuthUser.builder()
                .id(id)
                .username("u" + id)
                .roles(Set.of(AuthRole.builder().code(roleCode).name(roleCode).build()))
                .build();
    }
}
