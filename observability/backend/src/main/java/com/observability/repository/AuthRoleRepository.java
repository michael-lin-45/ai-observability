package com.observability.repository;

import com.observability.model.AuthRole;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AuthRoleRepository extends JpaRepository<AuthRole, Long> {

    @EntityGraph(attributePaths = "permissions")
    Optional<AuthRole> findByCode(String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = "permissions")
    @Query("select r from AuthRole r where r.id = :id")
    Optional<AuthRole> findByIdForUpdate(@Param("id") Long id);
}
