package com.observability.repository;

import com.observability.model.ObsDashboardTemplatePreview;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DashboardTemplatePreviewRepository extends JpaRepository<ObsDashboardTemplatePreview, String> {

    void deleteByTemplateId(Long templateId);
}
