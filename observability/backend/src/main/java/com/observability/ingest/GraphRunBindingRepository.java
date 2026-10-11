package com.observability.ingest;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface GraphRunBindingRepository extends JpaRepository<GraphRunBinding, Long> {

    Optional<GraphRunBinding> findBySystemKeyAndRunId(String systemKey, String runId);
}
