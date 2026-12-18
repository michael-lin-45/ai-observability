package com.observability.security;

import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.SecurityAuditEvent;
import com.observability.model.AuthUser;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.SecurityAuditEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.aop.support.AopUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.context.TestPropertySource;

import javax.sql.DataSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SecurityBootstrapInitializerTest {

    @Test
    void createsNormalizedBootstrapAdminWithDelegatingHashAndForcedPasswordChange() {
        AuthUserRepository users = mock(AuthUserRepository.class);
        AuthRoleRepository roles = mock(AuthRoleRepository.class);
        AuthPermissionRepository permissions = mock(AuthPermissionRepository.class);
        SecurityAuditEventRepository audits = mock(SecurityAuditEventRepository.class);
        Environment environment = mock(Environment.class);
        String bootstrapPassword = randomPassword();
        when(users.count()).thenReturn(0L);
        when(environment.getProperty("OBS_BOOTSTRAP_ADMIN_USERNAME"))
                .thenReturn("  Alice.Admin  ");
        when(environment.getProperty("OBS_BOOTSTRAP_ADMIN_PASSWORD"))
                .thenReturn(bootstrapPassword);
        when(roles.findByCode(anyString())).thenReturn(Optional.empty());
        when(permissions.findById(anyString())).thenReturn(Optional.empty());
        when(roles.save(any(AuthRole.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(permissions.save(any(AuthPermission.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(users.save(any(AuthUser.class))).thenAnswer(invocation -> invocation.getArgument(0));

        new SecurityBootstrapInitializer(users, roles, permissions, audits, environment, null)
                .initialize();

        var userCaptor = org.mockito.ArgumentCaptor.forClass(AuthUser.class);
        verify(users).save(userCaptor.capture());
        AuthUser saved = userCaptor.getValue();
        assertThat(saved.getUsername()).isEqualTo("alice.admin");
        assertThat(saved.getPasswordHash()).startsWith("{bcrypt}");
        assertThat(saved.isMustChangePassword()).isTrue();
        assertThat(saved.getRoles()).extracting(AuthRole::getCode)
                .contains("SUPER_ADMIN");

        var permissionCaptor = org.mockito.ArgumentCaptor.forClass(AuthPermission.class);
        verify(permissions, times(PermissionCodes.ORDERED.size())).save(permissionCaptor.capture());
        assertThat(permissionCaptor.getAllValues()).extracting(AuthPermission::getCode)
                .containsExactlyElementsOf(PermissionCodes.ORDERED);
        assertThat(permissionCaptor.getAllValues()).extracting(AuthPermission::getDisplayOrder)
                .containsExactlyElementsOf(IntStream.range(0, PermissionCodes.ORDERED.size())
                        .boxed().toList());

        var auditCaptor = org.mockito.ArgumentCaptor.forClass(SecurityAuditEvent.class);
        verify(audits).save(auditCaptor.capture());
        SecurityAuditEvent audit = auditCaptor.getValue();
        assertThat(audit.getTargetId()).isEqualTo("alice.admin");
        // 用户名只在 target_id 上留一份；details 只承载类型化白名单键（AUTH-D-020）。
        assertThat(audit.getDetailsJson()).isEqualTo("{\"source\":\"bootstrap\"}")
                .doesNotContain(bootstrapPassword)
                .doesNotContain("{bcrypt}");
    }

    @Test
    void failsClosedWhenTheEmptyDatabaseHasNoBootstrapCredentials() {
        AuthUserRepository users = mock(AuthUserRepository.class);
        AuthRoleRepository roles = mock(AuthRoleRepository.class);
        AuthPermissionRepository permissions = mock(AuthPermissionRepository.class);
        SecurityAuditEventRepository audits = mock(SecurityAuditEventRepository.class);
        Environment environment = mock(Environment.class);
        when(users.count()).thenReturn(0L);

        assertThatThrownBy(() -> new SecurityBootstrapInitializer(
                users, roles, permissions, audits, environment, null).initialize())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("bootstrap administrator credentials are missing or invalid");

        verify(users, never()).save(any(AuthUser.class));
        verifyNoInteractions(roles, permissions, audits);
    }

    @Test
    void failsClosedForAWeakBootstrapPasswordWithoutPersistingAnAdmin() {
        AuthUserRepository users = mock(AuthUserRepository.class);
        AuthRoleRepository roles = mock(AuthRoleRepository.class);
        AuthPermissionRepository permissions = mock(AuthPermissionRepository.class);
        SecurityAuditEventRepository audits = mock(SecurityAuditEventRepository.class);
        Environment environment = mock(Environment.class);
        when(users.count()).thenReturn(0L);
        when(environment.getProperty("OBS_BOOTSTRAP_ADMIN_USERNAME")).thenReturn("admin");
        when(environment.getProperty("OBS_BOOTSTRAP_ADMIN_PASSWORD")).thenReturn(randomWeakPassword());

        assertThatThrownBy(() -> new SecurityBootstrapInitializer(
                users, roles, permissions, audits, environment, null).initialize())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("bootstrap administrator credentials are missing or invalid");

        verify(users, never()).save(any(AuthUser.class));
        verifyNoInteractions(roles, permissions, audits);
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }

    private static String randomWeakPassword() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 7);
    }
}

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema.sql",
        "spring.datasource.url=jdbc:h2:mem:securityLifecycle;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@Import(SecurityBootstrapInitializer.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SecurityBootstrapInitializerLifecycleTest {

    private static final String ADMIN_PASSWORD = randomPassword();

    static {
        // DataJpaTest loads the Spring Boot application and calls its
        // ApplicationRunner beans during context startup.  Give that startup
        // runner an isolated test-only credential; each test then resets the
        // schema and controls its own credentials.
        System.setProperty("OBS_BOOTSTRAP_ADMIN_USERNAME", "Lifecycle.Admin");
        System.setProperty("OBS_BOOTSTRAP_ADMIN_PASSWORD", ADMIN_PASSWORD);
    }

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private SecurityBootstrapInitializer initializer;
    @Autowired
    private AuthUserRepository userRepository;
    @Autowired
    private AuthRoleRepository roleRepository;
    @Autowired
    private AuthPermissionRepository permissionRepository;
    @SpyBean
    private SecurityAuditEventRepository auditRepository;
    @SpyBean
    private AuthRoleRepository roleRepositorySpy;

    @org.junit.jupiter.api.BeforeEach
    void resetSecuritySchema() {
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(dataSource);
        jdbcTemplate.update("DELETE FROM security_audit_event");
        jdbcTemplate.update("DELETE FROM auth_user_role");
        jdbcTemplate.update("DELETE FROM auth_role_permission");
        jdbcTemplate.update("DELETE FROM auth_user");
        jdbcTemplate.update("DELETE FROM auth_role");
        jdbcTemplate.update("DELETE FROM auth_permission");
        org.mockito.Mockito.reset(auditRepository, roleRepositorySpy);
        System.clearProperty("OBS_BOOTSTRAP_ADMIN_USERNAME");
        System.clearProperty("OBS_BOOTSTRAP_ADMIN_PASSWORD");
    }

    @org.junit.jupiter.api.AfterEach
    void clearBootstrapProperties() {
        System.clearProperty("OBS_BOOTSTRAP_ADMIN_USERNAME");
        System.clearProperty("OBS_BOOTSTRAP_ADMIN_PASSWORD");
    }

    @org.junit.jupiter.api.Test
    void missingCredentialsFailThroughTheSpringRunnerProxy() {
        assertThat(AopUtils.isAopProxy(initializer)).isTrue();

        assertThatThrownBy(this::runInitializer)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("bootstrap administrator credentials are missing or invalid");
        assertThat(userRepository.count()).isZero();
        assertThat(roleRepository.count()).isZero();
        assertThat(permissionRepository.count()).isZero();
        assertThat(auditRepository.count()).isZero();
    }

    @org.junit.jupiter.api.Test
    void validCredentialsPersistCatalogRolesAdminAndNonSecretAudit() {
        setBootstrapCredentials();

        runInitializer();

        assertThat(permissionRepository.count()).isEqualTo(PermissionCodes.ORDERED.size());
        assertThat(roleRepository.count()).isEqualTo(4);
        assertThat(userRepository.count()).isEqualTo(1);
        assertThat(auditRepository.count()).isEqualTo(1);
        AuthUser admin = userRepository.findByUsername("lifecycle.admin").orElseThrow();
        assertThat(admin.isMustChangePassword()).isTrue();
        assertThat(admin.getPasswordHash()).startsWith("{bcrypt}");
        SecurityAuditEvent audit = auditRepository.findAll().get(0);
        assertThat(audit.getTargetId()).isEqualTo("lifecycle.admin");
        assertThat(audit.getDetailsJson()).isEqualTo("{\"source\":\"bootstrap\"}")
                .doesNotContain(ADMIN_PASSWORD)
                .doesNotContain("{bcrypt}");
    }

    @org.junit.jupiter.api.Test
    void secondRunnerIsIdempotentAndKeepsPermissionDisplayOrderStable() {
        setBootstrapCredentials();
        runInitializer();
        List<String> orderedCodes = jdbcTemplate.query(
                "SELECT code FROM auth_permission ORDER BY display_order",
                (resultSet, rowNumber) -> resultSet.getString("code"));
        List<Integer> orderedValues = jdbcTemplate.query(
                "SELECT display_order FROM auth_permission ORDER BY display_order",
                (resultSet, rowNumber) -> resultSet.getInt("display_order"));
        long[] firstCounts = securityCounts();

        runInitializer();

        assertThat(securityCounts()).containsExactly(firstCounts[0], firstCounts[1], firstCounts[2], firstCounts[3],
                firstCounts[4], firstCounts[5]);
        assertThat(jdbcTemplate.query("SELECT code FROM auth_permission ORDER BY display_order",
                (resultSet, rowNumber) -> resultSet.getString("code"))).containsExactlyElementsOf(orderedCodes);
        assertThat(jdbcTemplate.query("SELECT display_order FROM auth_permission ORDER BY display_order",
                (resultSet, rowNumber) -> resultSet.getInt("display_order"))).containsExactlyElementsOf(orderedValues);
    }

    @org.junit.jupiter.api.Test
    void seedFailureRollsBackPermissionsRolesAdminAndAudit() {
        setBootstrapCredentials();
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    throw new IllegalStateException("seed failed");
                })
                .when(roleRepositorySpy).save(any(AuthRole.class));

        assertThatThrownBy(this::runInitializer)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("seed failed");
        assertThat(userRepository.count()).isZero();
        assertThat(roleRepository.count()).isZero();
        assertThat(permissionRepository.count()).isZero();
        assertThat(auditRepository.count()).isZero();
    }

    @org.junit.jupiter.api.Test
    void auditFailureRollsBackTheWholeBootstrapTransaction() {
        setBootstrapCredentials();
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    throw new IllegalStateException("audit failed");
                })
                .when(auditRepository).save(any(SecurityAuditEvent.class));

        assertThatThrownBy(this::runInitializer)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("audit failed");
        assertThat(userRepository.count()).isZero();
        assertThat(roleRepository.count()).isZero();
        assertThat(permissionRepository.count()).isZero();
        assertThat(auditRepository.count()).isZero();
    }

    private void runInitializer() {
        // Mutation guard: removing production @Transactional makes this false
        // assertion fail inside the repository failure answers below; no outer
        // test transaction is allowed to mask that mutation.
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        initializer.run(new DefaultApplicationArguments());
    }

    private void setBootstrapCredentials() {
        System.setProperty("OBS_BOOTSTRAP_ADMIN_USERNAME", "Lifecycle.Admin");
        System.setProperty("OBS_BOOTSTRAP_ADMIN_PASSWORD", ADMIN_PASSWORD);
    }

    private long[] securityCounts() {
        return new long[]{
                permissionRepository.count(),
                roleRepository.count(),
                userRepository.count(),
                auditRepository.count(),
                jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_user_role", Long.class),
                jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_role_permission", Long.class)};
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }
}

class SecurityBootstrapInitializerSpringApplicationTest {

    private static final String ADMIN_PASSWORD = randomPassword();

    @org.junit.jupiter.api.Test
    void missingBootstrapCredentialsFailTheRealSpringApplicationRun() {
        java.util.concurrent.atomic.AtomicReference<ConfigurableApplicationContext> returnedContext =
                new java.util.concurrent.atomic.AtomicReference<>();

        Throwable failure = catchThrowable(() -> returnedContext.set(startApplication(
                "securityStartupMissing", null, null)));

        assertThat(failure).isNotNull();
        assertThat(hasMessage(failure, "bootstrap administrator credentials are missing or invalid")).isTrue();
        assertThat(returnedContext.get()).isNull();
    }

    @org.junit.jupiter.api.Test
    void validBootstrapCredentialsCompleteTheRealSpringApplicationRun() {
        ConfigurableApplicationContext context = startApplication(
                "securityStartupValid", "Spring.Admin", ADMIN_PASSWORD);
        try {
            assertThat(context.isRunning()).isTrue();
            assertThat(context.getBean(AuthPermissionRepository.class).count())
                    .isEqualTo(PermissionCodes.ORDERED.size());
            assertThat(context.getBean(AuthRoleRepository.class).count()).isEqualTo(4);
            assertThat(context.getBean(AuthUserRepository.class).count()).isEqualTo(1);
            assertThat(context.getBean(SecurityAuditEventRepository.class).count()).isEqualTo(1);
            AuthUser admin = context.getBean(AuthUserRepository.class)
                    .findByUsername("spring.admin").orElseThrow();
            assertThat(admin.isMustChangePassword()).isTrue();
        } finally {
            context.close();
        }
    }

    private ConfigurableApplicationContext startApplication(String databaseName,
                                                             String username, String password) {
        MapPropertySource overrides = new MapPropertySource("securityBootstrapTestOverrides",
                new LinkedHashMap<>(java.util.Map.ofEntries(
                        java.util.Map.entry("spring.main.banner-mode", "off"),
                        java.util.Map.entry("spring.datasource.url", "jdbc:h2:mem:" + databaseName
                                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
                        java.util.Map.entry("spring.datasource.driver-class-name", "org.h2.Driver"),
                        java.util.Map.entry("spring.datasource.username", "sa"),
                        java.util.Map.entry("spring.datasource.password", ""),
                        java.util.Map.entry("spring.jpa.hibernate.ddl-auto", "none"),
                        java.util.Map.entry("spring.sql.init.mode", "never"),
                        java.util.Map.entry("spring.task.scheduling.enabled", "false"),
                        java.util.Map.entry("observability.alerts.scheduler-enabled", "false"),
                        java.util.Map.entry("observability.metrics.legacy-snapshot-sync.enabled", "false"),
                        java.util.Map.entry("spring.data.redis.repositories.enabled", "false"),
                        java.util.Map.entry("server.port", "0"),
                        java.util.Map.entry("OBS_BOOTSTRAP_ADMIN_USERNAME", username == null ? "" : username),
                        java.util.Map.entry("OBS_BOOTSTRAP_ADMIN_PASSWORD", password == null ? "" : password))));
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(overrides);
        return new SpringApplicationBuilder(ObservabilityBackendApplication.class)
                .environment(environment)
                .web(WebApplicationType.NONE)
                .run();
    }

    private boolean hasMessage(Throwable failure, String expected) {
        Throwable current = failure;
        while (current != null) {
            if (expected.equals(current.getMessage()) ||
                    (current.getMessage() != null && current.getMessage().contains(expected))) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }
}
