package com.observability.repository;

import java.util.List;

import com.observability.model.ObsUserSystemScope;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserSystemScopeRepository extends JpaRepository<ObsUserSystemScope, Long> {

    List<ObsUserSystemScope> findByUserIdOrderBySystemKeyAsc(Long userId);

    boolean existsByUserIdAndSystemKey(Long userId, String systemKey);

    long countByUserId(Long userId);
}
