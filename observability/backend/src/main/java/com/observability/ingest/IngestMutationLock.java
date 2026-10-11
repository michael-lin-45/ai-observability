package com.observability.ingest;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Bounded coordination rows only; never stores business identities or payloads. */
@Entity
@Table(name = "obs_ingest_mutation_lock")
public class IngestMutationLock {
    @Id
    private Integer slot;
    protected IngestMutationLock() { }
}
