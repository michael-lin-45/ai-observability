package com.observability.ingest;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/** Database, not JVM, serialization. Hash collisions reduce concurrency only, not identity. */
@Component
public class IngestMutationCoordinator {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate initialize;
    private final TransactionTemplate mutate;

    public IngestMutationCoordinator(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        initialize = new TransactionTemplate(manager);
        initialize.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        initialize.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        mutate = new TransactionTemplate(manager);
        mutate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        mutate.setTimeout(30);
    }

    public <T> T execute(String domain, String first, String second, Supplier<T> action) {
        int slot = slot(domain, first, second);
        // Establish the row before taking the mutation transaction/lock. An absent session
        // or run therefore has the same protection as an existing one. At most 256 rows.
        Integer present = jdbc.queryForObject("select count(*) from obs_ingest_mutation_lock where slot = ?", Integer.class, slot);
        if (present == null || present == 0) {
            try {
                initialize.executeWithoutResult(status -> jdbc.update("insert into obs_ingest_mutation_lock(slot) values (?)", slot));
            } catch (DuplicateKeyException race) {
                // The failed initializer transaction has already rolled back here.
                Integer winner = jdbc.queryForObject("select count(*) from obs_ingest_mutation_lock where slot = ?", Integer.class, slot);
                if (winner == null || winner != 1) throw race;
            }
        }
        return mutate.execute(status -> {
            Integer isolation = jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Integer>)
                    java.sql.Connection::getTransactionIsolation);
            if (isolation == null || isolation != java.sql.Connection.TRANSACTION_READ_COMMITTED) {
                throw new IllegalStateException("INGEST_REQUIRES_READ_COMMITTED");
            }
            Integer locked = jdbc.queryForObject("select slot from obs_ingest_mutation_lock where slot = ? for update", Integer.class, slot);
            if (locked == null || locked != slot) throw new IllegalStateException("INGEST_COORDINATION_MISSING");
            return action.get();
        });
    }

    /** Caller already holds the exclusive M3 domain lock. Keep first-slot creation in its transaction. */
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void prepareIsolatedSession(String producer, String sessionId) {
        int slot = slot("session", producer, sessionId);
        jdbc.update("insert into obs_ingest_mutation_lock(slot) select ? where not exists "
                + "(select 1 from obs_ingest_mutation_lock where slot=?)", slot, slot);
    }

    private static int slot(String... pieces) {
        StringBuilder framed = new StringBuilder();
        for (String piece : pieces) {
            String text = piece == null ? "" : piece;
            framed.append(text.length()).append(':').append(text);
        }
        return Integer.parseInt(CanonicalJson.sha256Hex(framed.toString()).substring(0, 4), 16) % 256;
    }
}
