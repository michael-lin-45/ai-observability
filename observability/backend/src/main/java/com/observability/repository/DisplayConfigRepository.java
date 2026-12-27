package com.observability.repository;

import com.observability.model.DisplayConfigRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.Optional;

public interface DisplayConfigRepository extends JpaRepository<DisplayConfigRecord, Long>, DisplayConfigInsert {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from DisplayConfigRecord c where c.id = :id")
    Optional<DisplayConfigRecord> findByIdForUpdate(@Param("id") Long id);
}
