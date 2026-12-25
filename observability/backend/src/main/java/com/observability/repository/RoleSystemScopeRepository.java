package com.observability.repository;

import com.observability.model.ObsRoleSystemScope;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface RoleSystemScopeRepository extends JpaRepository<ObsRoleSystemScope, Long> {

    List<ObsRoleSystemScope> findByRoleIdOrderBySystemKeyAsc(Long roleId);

    List<ObsRoleSystemScope> findByRoleIdIn(Collection<Long> roleIds);

    boolean existsByRoleIdIn(Collection<Long> roleIds);

    void deleteByRoleId(Long roleId);
}
