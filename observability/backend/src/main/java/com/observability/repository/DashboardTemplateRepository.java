package com.observability.repository;

import com.observability.model.ObsDashboardTemplate;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DashboardTemplateRepository extends JpaRepository<ObsDashboardTemplate, Long> {

    Optional<ObsDashboardTemplate> findByCode(String code);

    Optional<ObsDashboardTemplate> findBySystemDefaultTrue();

    List<ObsDashboardTemplate> findAllByOrderBySystemDefaultDescCodeAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from ObsDashboardTemplate t where t.id = :id")
    Optional<ObsDashboardTemplate> findByIdForUpdate(@Param("id") Long id);
}
