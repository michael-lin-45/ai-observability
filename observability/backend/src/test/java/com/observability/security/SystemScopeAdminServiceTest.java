package com.observability.security;

import java.util.List;
import java.util.Optional;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Granting visibility has to be an explicit, auditable write: today an account that is not seeded can
 * only be fixed by hand-editing the table (design §N.2.1, residual L-6b).
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
@Import({JacksonAutoConfiguration.class, SystemScopeAdminService.class, SystemScopeService.class})
class SystemScopeAdminServiceTest {

    @Autowired
    private SystemScopeAdminService admin;

    @Autowired
    private SystemScopeService scopeService;

    @TestConfiguration
    static class DirectoryConfig {

        @Bean
        SystemDirectory systemDirectory() {
            return new SystemDirectory() {
                @Override
                public List<RegisteredSystem> systems() {
                    return List.of(
                            new RegisteredSystem("mbank-demo", "legacy-default-v1", java.util.Set.of(), "demo", "ACTIVE"),
                            new RegisteredSystem("openjiuwen", "openjiuwen-v1", java.util.Set.of(), "demo", "ACTIVE"));
                }

                @Override
                public Optional<String> systemKeyForProducer(String producer) {
                    return Optional.empty();
                }
            };
        }
    }

    @Test
    void aGrantedSystemBecomesReadableThroughTheSameServiceTheQueriesUse() {
        admin.grant(21L, "openjiuwen", "admin-user");

        assertThat(admin.grantedSystemKeys(21L)).containsExactly("openjiuwen");
        assertThat(scopeService.visibleSystemKeys(
                com.observability.model.AuthUser.builder().id(21L).username("op")
                        .roles(java.util.Set.of(com.observability.model.AuthRole.builder()
                                .code("OPERATOR").name("OPERATOR").build()))
                        .build()))
                .containsExactly("openjiuwen");
    }

    @Test
    void grantingTwiceDoesNotCreateASecondRow() {
        admin.grant(22L, "openjiuwen", "admin-user");
        admin.grant(22L, "openjiuwen", "admin-user");

        assertThat(admin.grantedSystemKeys(22L)).containsExactly("openjiuwen");
    }

    @Test
    void anUnregisteredSystemCannotBeGranted() {
        assertThatThrownBy(() -> admin.grant(23L, "ghost-system", "admin-user"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ghost-system");
    }

    @Test
    void revokingTheLastGrantKeepsTheSeededMarkerSoRestartCannotRegrant() {
        admin.grant(24L, "openjiuwen", "admin-user");

        admin.revoke(24L, "openjiuwen", "admin-user");

        assertThat(admin.grantedSystemKeys(24L)).isEmpty();
        assertThat(admin.hasBeenSeeded(24L)).isTrue();
    }

    @Test
    void revokingSomethingNeverGrantedIsNotAnError() {
        assertThatCode(() -> admin.revoke(25L, "openjiuwen", "admin-user")).doesNotThrowAnyException();
    }
}
