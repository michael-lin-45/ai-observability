package com.observability.repository;

import com.observability.model.ObsUserDashboardBinding;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserDashboardBindingRepository extends JpaRepository<ObsUserDashboardBinding, Long> {

    Optional<ObsUserDashboardBinding> findByUserId(Long userId);

    List<ObsUserDashboardBinding> findByTemplateId(Long templateId);

    long countByTemplateId(Long templateId);

    void deleteByUserId(Long userId);
}
