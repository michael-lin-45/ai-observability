package com.observability.ingest;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface GraphRunExecutionRepository extends JpaRepository<GraphRunExecution, Long> {

    List<GraphRunExecution> findBySystemKeyAndRunIdOrderByStepIndexAsc(String systemKey, String runId);

    void deleteBySystemKeyAndRunId(String systemKey, String runId);
}
