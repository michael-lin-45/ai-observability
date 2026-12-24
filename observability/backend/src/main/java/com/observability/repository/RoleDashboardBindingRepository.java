package com.observability.repository;

import com.observability.model.ObsRoleDashboardBinding;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RoleDashboardBindingRepository extends JpaRepository<ObsRoleDashboardBinding, Long> {

    Optional<ObsRoleDashboardBinding> findByRoleId(Long roleId);

    List<ObsRoleDashboardBinding> findByRoleIdIn(Collection<Long> roleIds);

    List<ObsRoleDashboardBinding> findByTemplateId(Long templateId);

    long countByTemplateId(Long templateId);

    void deleteByRoleId(Long roleId);
}
