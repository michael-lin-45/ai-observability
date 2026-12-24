package com.observability.repository;

import com.observability.model.ObsAccessRevision;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccessRevisionRepository extends JpaRepository<ObsAccessRevision, String> {
}
