package com.observability.repository;

import com.observability.model.ObsAccessHistoricalAdjudication;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AccessHistoricalAdjudicationRepository
        extends JpaRepository<ObsAccessHistoricalAdjudication, Long> {

    Optional<ObsAccessHistoricalAdjudication> findByPairId(Long pairId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ObsAccessHistoricalAdjudication a where a.pairId = :pairId")
    Optional<ObsAccessHistoricalAdjudication> findByPairIdForUpdate(@Param("pairId") Long pairId);

    List<ObsAccessHistoricalAdjudication> findByStatusOrderByIdAsc(String status);

    boolean existsByStatus(String status);
}
