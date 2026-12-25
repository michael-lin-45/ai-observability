package com.observability.repository;

import com.observability.model.ObsDashboardTemplateVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DashboardTemplateVersionRepository extends JpaRepository<ObsDashboardTemplateVersion, Long> {

    List<ObsDashboardTemplateVersion> findByTemplateIdOrderByVersionNoDesc(Long templateId);

    Optional<ObsDashboardTemplateVersion> findByTemplateIdAndVersionNo(Long templateId, int versionNo);

    long countByTemplateId(Long templateId);
}
