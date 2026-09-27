package com.observability.ingest;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ObsSystemRepository extends JpaRepository<ObsSystem, String> {
}
