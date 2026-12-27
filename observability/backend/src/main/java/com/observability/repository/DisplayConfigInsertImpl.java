package com.observability.repository;

import com.observability.model.DisplayConfigRecord;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;

class DisplayConfigInsertImpl implements DisplayConfigInsert {
    private final JdbcTemplate jdbc;

    DisplayConfigInsertImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(DisplayConfigRecord record) {
        // A row lock cannot protect a missing singleton. Use the primary key as
        // the arbiter and keep a lost insert out of Hibernate's flush queue.
        try {
            return jdbc.update("""
                    insert into display_config (id, payload_json, config_version, updated_at)
                    values (?, ?, ?, ?)
                    """, record.getId(), record.getPayloadJson(), record.getVersion(),
                    Timestamp.from(record.getUpdatedAt())) == 1;
        } catch (DuplicateKeyException alreadyInitialized) {
            return false;
        }
    }
}
