package com.observability.repository;

import com.observability.model.ObsAccessRevision;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface AccessRevisionRepository extends JpaRepository<ObsAccessRevision, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ObsAccessRevision r where r.scopeKey = :key")
    Optional<ObsAccessRevision> findByIdForUpdate(@Param("key") String key);
}
