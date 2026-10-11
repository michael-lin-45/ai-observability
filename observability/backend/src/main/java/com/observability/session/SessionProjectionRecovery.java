package com.observability.session;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Explicit maintenance only; deliberately not a Spring component or an HTTP endpoint. */
public final class SessionProjectionRecovery {
    private static final String BATCH_PREFIX = "session-recovery-v1/";
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Consumer<SessionIdentity> insertMissingParent;

    public SessionProjectionRecovery(JdbcTemplate jdbc, PlatformTransactionManager transactions,
                                     Consumer<SessionIdentity> insertMissingParent) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.insertMissingParent = Objects.requireNonNull(insertMissingParent);
        transaction = new TransactionTemplate(transactions);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
    }

    public record Plan(String fingerprint, int sessionUpdates, int turnUpdates, int missingParents,
                       List<String> blockers) {
        public Plan { blockers = List.copyOf(blockers); }
    }

    /** No DML/DDL; the fingerprint covers content as well as attribution evidence. */
    public Plan preview() { return transaction.execute(status -> inspect().plan()); }

    /**
     * Explicit stopped-writer maintenance. The caller must first retain a consistent backup and
     * its manifest; this API deliberately neither invents backup evidence nor changes startup gates.
     * Only row identities and missing parent rows are written, with a separate audit checkpoint.
     */
    public void apply(String batchId, String expectedFingerprint) {
        if (batchId == null || !batchId.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
            throw new IllegalArgumentException("INVALID_RECOVERY_BATCH");
        }
        if (expectedFingerprint == null || !expectedFingerprint.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("INVALID_RECOVERY_FINGERPRINT");
        }
        transaction.executeWithoutResult(status -> {
            Prepared prepared = inspect();
            Plan plan = prepared.plan();
            String key = BATCH_PREFIX + batchId;
            List<String> used = jdbc.query("SELECT evidence_ref FROM obs_migration_state WHERE migration_key=?",
                    (rs, n) -> rs.getString(1), key);
            if (!used.isEmpty()) {
                if (!prepared.changes().isEmpty() || !prepared.parents().isEmpty() || !plan.blockers().isEmpty()) {
                    throw new IllegalStateException("BATCH_ALREADY_USED");
                }
                if (!Objects.equals(used.get(0), "sha256:" + expectedFingerprint)
                        && !Objects.equals(plan.fingerprint(), expectedFingerprint)) {
                    throw new IllegalStateException("STALE_PREVIEW");
                }
                return;
            }
            if (!Objects.equals(plan.fingerprint(), expectedFingerprint)) throw new IllegalStateException("STALE_PREVIEW");
            if (!plan.blockers().isEmpty()) throw new IllegalStateException("RECOVERY_BLOCKED: " + String.join(",", plan.blockers()));

            for (Change change : prepared.changes()) {
                int count = jdbc.update("UPDATE " + change.table() + " SET system_key=?,producer=? WHERE id=?",
                        change.target().systemKey(), change.target().producer(), change.id());
                if (count != 1) throw new IllegalStateException("RECOVERY_ROW_CHANGED");
            }
            for (SessionIdentity parent : prepared.parents()) insertMissingParent.accept(parent);

            // Compare every original row/column, not only counts or a few summary fields.
            assertPreserved(prepared);
            Prepared after = inspect();
            if (!after.changes().isEmpty() || !after.parents().isEmpty() || !after.plan().blockers().isEmpty()) {
                throw new IllegalStateException("RECOVERY_INCOMPLETE");
            }
            Timestamp now = Timestamp.from(Instant.now());
            jdbc.update("INSERT INTO obs_migration_state(migration_key,batch_id,state,started_at,completed_at,evidence_ref,backup_captured,frozen_fact_rows,source_config_hash) "
                            + "VALUES(?,?,'COMPLETED',?,?,?,false,?,?)", key, batchId, now, now,
                    "sha256:" + expectedFingerprint, prepared.before().get("session_fact_events").size(),
                    digest(prepared.before().get("obs_system_producer")));
        });
    }

    private record Change(String table, String id, SessionIdentity target) { }
    private record Prepared(Plan plan, List<Change> changes, Set<SessionIdentity> parents,
                            Map<String,List<Map<String,String>>> before) { }

    private Prepared inspect() {
        Map<String,List<Map<String,String>>> snapshot = snapshot();
        List<Map<String,String>> facts = snapshot.get("session_fact_events");
        Map<String,String> registrations = new LinkedHashMap<>();
        for (Map<String,String> row : snapshot.get("obs_system_producer")) {
            registrations.put(row.get("producer"), row.get("system_key"));
        }
        List<String> blockers = new ArrayList<>();
        List<Change> changes = new ArrayList<>();
        Map<String,Set<SessionIdentity>> bySession = new LinkedHashMap<>();
        Map<List<String>,Set<SessionIdentity>> byTurn = new LinkedHashMap<>();
        for (Map<String,String> fact : facts) {
            SessionIdentity identity = rawIdentity(fact);
            bySession.computeIfAbsent(fact.get("session_id"), ignored -> new LinkedHashSet<>()).add(identity);
            if (fact.get("turn_id") != null) {
                byTurn.computeIfAbsent(List.of(fact.get("session_id"), fact.get("turn_id")), ignored -> new LinkedHashSet<>()).add(identity);
            }
        }

        Map<String,Map<String,String>> changedSessions = prepareRows("sessions", snapshot.get("sessions"),
                bySession, byTurn, registrations, blockers, changes);
        Map<String,Map<String,String>> changedTurns = prepareRows("session_turns", snapshot.get("session_turns"),
                bySession, byTurn, registrations, blockers, changes);
        Set<SessionIdentity> parents = new LinkedHashSet<>();
        Set<SessionIdentity> existing = new LinkedHashSet<>();
        for (Map<String,String> row : changedSessions.values()) if (known(row)) existing.add(rawIdentity(row));
        for (Map<String,String> row : changedTurns.values()) {
            if (!known(row)) continue;
            SessionIdentity identity = rawIdentity(row);
            if (!existing.contains(identity)) {
                if (!Objects.equals(registrations.get(identity.producer()), identity.systemKey())) {
                    blockers.add("REGISTRATION_CONFLICT:parent");
                } else if (!bySession.getOrDefault(identity.sessionId(), Set.of()).contains(identity)) {
                    blockers.add("NO_RELIABLE_IDENTITY:parent");
                } else parents.add(identity);
            }
        }
        int sessions = (int) changes.stream().filter(change -> change.table().equals("sessions")).count();
        String fingerprint = digest(snapshot.entrySet().stream().map(entry ->
                Map.of("table", entry.getKey(), "rows", digest(entry.getValue()))).toList());
        Plan plan = new Plan(fingerprint, sessions, changes.size() - sessions, parents.size(), blockers);
        return new Prepared(plan, List.copyOf(changes), Set.copyOf(parents), snapshot);
    }

    private Map<String,Map<String,String>> prepareRows(String table, List<Map<String,String>> rows,
            Map<String,Set<SessionIdentity>> bySession, Map<List<String>,Set<SessionIdentity>> byTurn,
            Map<String,String> registrations, List<String> blockers, List<Change> changes) {
        Map<String,Map<String,String>> result = new LinkedHashMap<>();
        Map<List<String>,String> targets = new LinkedHashMap<>();
        for (Map<String,String> original : rows) {
            Map<String,String> row = new TreeMap<>(original);
            String id = row.get("id");
            if (!known(row)) {
                Set<SessionIdentity> candidates = table.equals("sessions")
                        ? bySession.getOrDefault(row.get("session_id"), Set.of())
                        : row.get("turn_id") == null ? Set.of()
                        : byTurn.getOrDefault(List.of(row.get("session_id"), row.get("turn_id")), Set.of());
                if (candidates.size() != 1) {
                    blockers.add((candidates.isEmpty() ? "NO_RELIABLE_IDENTITY:" : "AMBIGUOUS_IDENTITY:") + table + ":" + id);
                } else {
                    SessionIdentity candidate = candidates.iterator().next();
                    if (!canonical(candidate) || !Objects.equals(registrations.get(candidate.producer()), candidate.systemKey())) {
                        blockers.add("REGISTRATION_CONFLICT:" + table + ":" + id);
                    } else if (!unknownSystem(row.get("system_key")) && !Objects.equals(row.get("system_key"), candidate.systemKey())) {
                        blockers.add("SYSTEM_CONFLICT:" + table + ":" + id);
                    } else if (!unknownProducer(row.get("producer")) && !Objects.equals(row.get("producer"), candidate.producer())) {
                        blockers.add("PRODUCER_CONFLICT:" + table + ":" + id);
                    } else {
                        row.put("system_key", candidate.systemKey()); row.put("producer", candidate.producer());
                        changes.add(new Change(table, id, candidate));
                    }
                }
            }
            if (known(row)) {
                List<String> target = new ArrayList<>(List.of(row.get("system_key"), row.get("producer"), row.get("session_id")));
                if (table.equals("session_turns")) target.add(row.get("turn_id"));
                if (targets.putIfAbsent(target, id) != null) blockers.add("TARGET_CONFLICT:" + table + ":" + id);
            }
            result.put(id, row);
        }
        return result;
    }

    private Map<String,List<Map<String,String>>> snapshot() {
        Map<String,List<Map<String,String>>> snapshot = new LinkedHashMap<>();
        for (String table : List.of("sessions", "session_turns", "session_fact_events", "obs_system_producer")) {
            snapshot.put(table, readRows(table));
        }
        return snapshot;
    }

    private List<Map<String,String>> readRows(String table) {
        String order = table.equals("obs_system_producer") ? "producer" : "id";
        return jdbc.query("SELECT * FROM " + table + " ORDER BY " + order, (rs, n) -> {
            Map<String,String> row = new TreeMap<>();
            for (int column = 1; column <= rs.getMetaData().getColumnCount(); column++) {
                row.put(rs.getMetaData().getColumnLabel(column).toLowerCase(Locale.ROOT), rs.getString(column));
            }
            return row;
        });
    }

    private void assertPreserved(Prepared prepared) {
        for (String table : List.of("sessions", "session_turns")) {
            Map<String,Map<String,String>> after = new LinkedHashMap<>();
            for (Map<String,String> row : readRows(table)) after.put(row.get("id"), row);
            for (Map<String,String> original : prepared.before().get(table)) {
                Map<String,String> expected = new TreeMap<>(original);
                prepared.changes().stream().filter(change -> change.table().equals(table) && change.id().equals(original.get("id")))
                        .findFirst().ifPresent(change -> {
                            expected.put("system_key", change.target().systemKey()); expected.put("producer", change.target().producer());
                        });
                if (!expected.equals(after.get(original.get("id")))) throw new IllegalStateException("RECOVERY_CONTENT_CHANGED:" + table);
            }
            int expectedSize = prepared.before().get(table).size() + (table.equals("sessions") ? prepared.parents().size() : 0);
            if (after.size() != expectedSize) throw new IllegalStateException("RECOVERY_ROW_COUNT_CHANGED:" + table);
        }
        for (String table : List.of("session_fact_events", "obs_system_producer")) {
            if (!prepared.before().get(table).equals(readRows(table))) throw new IllegalStateException("RECOVERY_EVIDENCE_CHANGED");
        }
    }

    private static SessionIdentity rawIdentity(Map<String,String> row) {
        return new SessionIdentity(row.get("system_key"), row.get("producer"), row.get("session_id"));
    }
    private static boolean unknownSystem(String system) { return system == null || system.isBlank() || system.trim().equals("UNKNOWN"); }
    private static boolean unknownProducer(String producer) { return producer == null || producer.isBlank() || producer.trim().equals("unknown"); }
    private static boolean known(Map<String,String> row) {
        return !unknownSystem(row.get("system_key")) && !unknownProducer(row.get("producer"))
                && row.get("session_id") != null && !row.get("session_id").isBlank();
    }
    private static boolean canonical(SessionIdentity identity) {
        return !unknownSystem(identity.systemKey()) && identity.producer() != null && !identity.producer().isBlank()
                && !identity.producer().equals("unknown") && identity.sessionId() != null && !identity.sessionId().isBlank()
                && identity.systemKey().equals(identity.systemKey().trim()) && identity.producer().equals(identity.producer().trim())
                && identity.sessionId().equals(identity.sessionId().trim());
    }
    private static String digest(List<? extends Map<String,String>> rows) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Map<String,String> row : rows) {
                digest.update(ByteBuffer.allocate(4).putInt(row.size()).array());
                for (var entry : new TreeMap<>(row).entrySet()) {
                    for (String value : new String[]{entry.getKey(), entry.getValue()}) {
                        byte[] bytes = value == null ? null : value.getBytes(StandardCharsets.UTF_8);
                        digest.update(ByteBuffer.allocate(4).putInt(bytes == null ? -1 : bytes.length).array());
                        if (bytes != null) digest.update(bytes);
                    }
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
