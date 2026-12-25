package com.observability.repository;

import com.observability.model.ObsAccessPreview;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccessPreviewRepository extends JpaRepository<ObsAccessPreview, String> {
}
