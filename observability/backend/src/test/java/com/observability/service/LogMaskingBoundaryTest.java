package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.observability.controller.MetricRejectionController;
import com.observability.dto.OtlpLogPayload;
import com.observability.ingest.*;
import com.observability.metrics.*;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.model.*;
import com.observability.repository.*;
import com.observability.security.*;
import org.h2.api.Trigger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static com.observability.security.PermissionCodes.OBS_ADMIN_DIAGNOSTICS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Synthetic data only. Assertions report positions or counts, never payloads. */
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.sql.init.mode=never", "spring.cache.type=none"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext
@Import({LogMaskingBoundaryTest.Config.class, MetricRejectionLedger.class, MetricRejectionController.class,
        SystemScopeService.class, PairedAccessService.class})
public class LogMaskingBoundaryTest {
    @TestConfiguration(proxyBeanMethods = false)
    @EnableMethodSecurity
    static class Config {
        @Bean SystemDirectory directory() {
            var directory = mock(SystemDirectory.class);
            when(directory.systems()).thenReturn(List.of(
                    new RegisteredSystem("alpha", "legacy-default-v1", Set.of("local"), "demo", "ACTIVE"),
                    new RegisteredSystem("beta", "legacy-default-v1", Set.of("peer"), "demo", "ACTIVE")));
            return directory;
        }
    }

    private static String marker() {
        return "s" + "k-" + UUID.randomUUID().toString().replace("-", "");
    }

    private static final String FIRST = marker();
    private static final String SECOND = marker();
    private static final AtomicInteger inserts = new AtomicInteger();
    private static final AtomicInteger unsafe = new AtomicInteger();

    private static boolean safe(String text) {
        return !text.contains(FIRST.substring(0, 10)) && !text.contains(SECOND.substring(0, 10));
    }

    public static class BeforeWrite implements Trigger {
        @Override public void fire(Connection c, Object[] oldRow, Object[] newRow) throws SQLException {
            inserts.incrementAndGet();
            for (Object value : newRow) {
                String s = value instanceof Clob cl ? cl.getSubString(1, (int) cl.length()) : String.valueOf(value);
                if (!safe(s)) unsafe.incrementAndGet();
            }
        }
    }

    @Autowired JdbcTemplate db;
    @Autowired SystemDirectory directory;
    @Autowired LogRepository logs;
    @Autowired MetricRejectionLedger ledger;
    @Autowired MetricRejectionController controller;
    @Autowired AuthPermissionRepository permissions;
    @Autowired AuthRoleRepository roles;
    @Autowired AuthUserRepository users;
    @Autowired UserScopePairRepository grants;

    private final ObjectMapper mapper = new ObjectMapper();
    private OtlpParserService parser;
    private CurrentUserPrincipal reader;

    @BeforeAll void prepare() throws Exception {
        try (var connection = db.getDataSource().getConnection()) {
            assertTrue(connection.getMetaData().getURL().startsWith("jdbc:h2:mem:"));
        }
        // Deliberately pre-existing fixture, excluded from the new-write observer.
        db.update("insert into obs_metric_rejection(system_key,source_metric_name,reason,count_value,"
                + "first_seen_at,last_seen_at) values (?,?,'HISTORIC',?,current_timestamp,current_timestamp)",
                "alpha", FIRST, 3);
        db.update("insert into obs_metric_rejection(system_key,source_metric_name,reason,count_value,"
                + "first_seen_at,last_seen_at) values (?,?,'HISTORIC',?,current_timestamp,current_timestamp)",
                "beta", "ordinary", 4);
        for (String table : List.of("logs", "obs_metric_rejection")) {
            db.execute("create trigger watch_" + table + " before insert, update on " + table
                    + " for each row call '" + BeforeWrite.class.getName() + "'");
        }
        var catalog = new BackendMetricCatalog();
        parser = new OtlpParserService(mock(RedisMetricsService.class), mock(MetricsAggRepository.class),
                mock(SpanRepository.class), logs, mapper, mock(MetricIngestPort.class), catalog,
                mock(MetricCompatibilityGuard.class), false, new SystemResolver(directory), directory,
                new SemanticMappingRepository(catalog), ledger, new IngestMaskingPolicy(), false);
        var role = AuthRole.builder().code("MASK_READER").name("local").build();
        role.addPermission(permissions.saveAndFlush(AuthPermission.builder().code(OBS_ADMIN_DIAGNOSTICS)
                .name("read").permissionGroup("local").displayOrder(1).build()));
        reader = CurrentUserPrincipal.from(users.saveAndFlush(AuthUser.builder().username("isolated")
                .passwordHash(UUID.randomUUID().toString()).displayName("local").enabled(true)
                .roles(Set.of(roles.saveAndFlush(role))).build()));
    }

    @BeforeEach void resetCounts() {
        inserts.set(0);
        unsafe.set(0);
    }

    @AfterEach void resetAuth() {
        SecurityContextHolder.clearContext();
        db.update("update obs_user_scope_pair set status='REVOKED', revoked_at=current_timestamp "
                + "where user_id=? and status='ACTIVE'", reader.getUserId());
    }

    private void grant(String system) {
        grants.saveAndFlush(ObsUserScopePair.builder().userId(reader.getUserId()).systemKey(system)
                .permissionCode(OBS_ADMIN_DIAGNOSTICS).sourceKind("USER_DIRECT").sourceRoleId(0L)
                .sourceId(UUID.randomUUID().toString()).status("ACTIVE").createdAt(Instant.now()).build());
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(reader, null, reader.getAuthorities()));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> rows(String system, String reason) {
        var data = controller.list(system, Instant.EPOCH, reader).getData();
        var rows = (List<Map<String, Object>>) data.get("rows");
        return rows.stream().filter(r -> reason.equals(r.get("reason"))).toList();
    }

    private void add(ArrayNode attrs, String name, String value) {
        attrs.addObject().put("key", name).putObject("value").put("stringValue", value);
    }

    private String commit(String label, ArrayNode attrs) throws Exception {
        var body = mapper.createObjectNode();
        var resource = body.putArray("resourceLogs").addObject();
        add(resource.putObject("resource").putArray("attributes"), "service.name", "local");
        var log = resource.putArray("scopeLogs").addObject().putArray("logRecords").addObject();
        log.put("timeUnixNano", "10000000").put("severityText", "INFO").set("attributes", attrs);
        log.putObject("body").put("stringValue", label);
        assertEquals(1, parser.parseLogs(mapper.treeToValue(body, OtlpLogPayload.class)));
        return db.queryForObject("select attributes from logs where message=?", String.class, label);
    }

    @Test void logValueMaskedBeforeCodePointLimitAndFirstInsert() throws Exception {
        var attrs = mapper.createArrayNode();
        add(attrs, "note", "界".repeat(502) + FIRST);
        add(attrs, "ordinary", "READY");
        add(attrs, "nested." + SECOND, "value");
        String stored = commit("split", attrs);
        var json = mapper.readTree(stored);
        String note = json.path("note").asText();
        assertAll(() -> assertEquals(1, inserts.get()), () -> assertEquals(0, unsafe.get(), "first write"),
                () -> assertTrue(safe(stored), "committed attributes"),
                () -> assertTrue(note.startsWith("界".repeat(502))),
                () -> assertEquals(512, note.codePointCount(0, note.length())),
                () -> assertTrue(json.path("__truncated__").asBoolean()),
                () -> assertTrue("READY".equals(json.path("ordinary").asText())));
    }

    @Test void maskedExpansionStillFitsAndRetainsNormalScalarTypes() throws Exception {
        var attrs = mapper.createArrayNode();
        add(attrs, "a", (FIRST.substring(0, 11) + " ").repeat(42));
        attrs.addObject().put("key", "b").putObject("value").put("intValue", 17);
        attrs.addObject().put("key", "c").putObject("value").put("boolValue", true);
        for (int i = 0; i < 6; i++) add(attrs, "pad." + i, "界".repeat(512));
        String stored = commit("expansion", attrs);
        var json = mapper.readTree(stored);
        String value = json.path("a").asText();
        assertAll(() -> assertTrue(safe(stored)), () -> assertEquals(0, unsafe.get()),
                () -> assertTrue(!value.isEmpty() && value.codePointCount(0, value.length()) <= 512),
                () -> assertTrue(json.path("b").isIntegralNumber() && json.path("b").asInt() == 17),
                () -> assertTrue(json.path("c").isBoolean() && json.path("c").asBoolean()),
                () -> assertTrue(json.path("__truncated__").asBoolean()),
                () -> assertTrue(stored.getBytes(StandardCharsets.UTF_8).length <= 8192));
    }

    @Test void truncationCannotExposeANewNumericBoundary() throws Exception {
        String digits = "1" + "3" + "0".repeat(9);
        var attrs = mapper.createArrayNode();
        add(attrs, "long", "界".repeat(501) + digits + "0");
        attrs.addObject().put("key", "numeric").putObject("value").put("intValue", Long.parseLong(digits));
        String stored = commit("boundary", attrs);
        var json = mapper.readTree(stored);
        assertAll(() -> assertTrue(json.path("long").isTextual()),
                () -> assertTrue(json.path("numeric").isTextual()),
                () -> assertFalse(stored.contains(digits)),
                () -> assertTrue(json.path("__truncated__").asBoolean()));
    }

    @Test void utf8BudgetUsesTheFinalEncodedShapeIncludingTheTruncationFlag() throws Exception {
        for (int budget : List.of(8191, 8192, 8193)) {
            var attrs = mapper.createArrayNode();
            var expected = mapper.createObjectNode().put("__truncated__", true);
            for (int n = 0; n < 5; n++) {
                add(attrs, "p" + n, "界".repeat(n == 0 ? 513 : 512));
                expected.put("p" + n, "界".repeat(512));
            }
            expected.put("z", "");
            int remaining = budget - mapper.writeValueAsBytes(expected).length;
            assertTrue(remaining > 0 && remaining < 512);
            add(attrs, "z", "x".repeat(remaining));
            String stored = commit("bytes-" + budget, attrs);
            var result = mapper.readTree(stored);
            assertTrue(result.path("__truncated__").asBoolean());
            assertEquals(budget <= 8192, result.has("z"));
            if (budget <= 8192) assertEquals(budget, stored.getBytes(StandardCharsets.UTF_8).length);
            else assertTrue(stored.getBytes(StandardCharsets.UTF_8).length < 8192);
        }
        assertEquals(3, inserts.get());
        assertEquals(0, unsafe.get());
    }

    @Test void rejectionSourceSafeAtInsertCommitAndReadWithCountsPreserved() throws Exception {
        var attrs = mapper.createArrayNode();
        add(attrs, "obs.process." + FIRST, "one");
        add(attrs, "obs.process." + SECOND, "two");
        add(attrs, "obs.process." + FIRST, "three");
        commit("reserved", attrs);
        ledger.flush();
        grant("alpha");
        String reason = "RESERVED_PROCESS_ATTRIBUTE";
        var current = rows("alpha", reason);
        var persisted = db.queryForList("select source_metric_name from obs_metric_rejection where reason=?",
                String.class, reason);
        assertAll(() -> assertEquals(3, inserts.get()), () -> assertEquals(0, unsafe.get(), "first write"),
                () -> assertEquals(2, persisted.size()), () -> assertTrue(persisted.stream().allMatch(LogMaskingBoundaryTest::safe)),
                () -> assertTrue(safe(current.toString()), "authorized view"),
                () -> assertEquals(List.of(1L, 2L), current.stream().map(r -> (Long) r.get("count_value")).sorted().toList()));
    }

    @Test void sourceBoundIsAppliedAfterMaskingAndKeepsOrdinaryNames() {
        String normal = "界".repeat(192);
        for (String name : List.of("x".repeat(181) + "." + FIRST, normal, "ordinary", "z".repeat(191) + "🌐")) {
            ledger.record("alpha", name, "BOUNDARY", null);
        }
        ledger.flush();
        var stored = db.queryForList("select source_metric_name from obs_metric_rejection where reason='BOUNDARY'", String.class);
        assertAll(() -> assertEquals(4, inserts.get()), () -> assertEquals(0, unsafe.get()),
                () -> assertEquals(4, stored.size()), () -> assertTrue(stored.contains(normal) && stored.contains("ordinary")),
                () -> assertTrue(stored.contains("z".repeat(191))),
                () -> assertTrue(stored.stream().allMatch(s -> safe(s) && s.length() <= 192)));
    }

    @Test void historicalSourceMaskedOnReadOnlyAndRevocationRemainsEffective() {
        grant("alpha");
        var first = rows(null, "HISTORIC");
        assertEquals(1, first.size());
        assertEquals(3L, first.get(0).get("count_value"));
        assertThrows(AccessDeniedException.class, () -> rows("beta", "HISTORIC"));
        assertEquals(1, db.update("update obs_user_scope_pair set status='REVOKED', revoked_at=current_timestamp "
                + "where user_id=? and status='ACTIVE'", reader.getUserId()));
        assertThrows(AccessDeniedException.class, () -> rows(null, "HISTORIC"));
        grant("beta");
        assertThrows(AccessDeniedException.class, () -> rows("alpha", "HISTORIC"));
        var second = rows(null, "HISTORIC");
        assertEquals(1, second.size());
        assertEquals(4L, second.get(0).get("count_value"));
        assertTrue("ordinary".equals(second.get(0).get("source_metric_name")));
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(reader, null, List.of()));
        assertThrows(AccessDeniedException.class, () -> rows("beta", "HISTORIC"));
        assertEquals(0, inserts.get());
        assertTrue(FIRST.equals(db.queryForObject("select source_metric_name from obs_metric_rejection "
                + "where reason='HISTORIC' and system_key='alpha'", String.class)));
        assertTrue(safe(first.toString()), "historical projection");
    }
}
