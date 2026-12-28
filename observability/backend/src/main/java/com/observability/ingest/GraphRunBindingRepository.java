package com.observability.ingest;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface GraphRunBindingRepository extends JpaRepository<GraphRunBinding, Long> {

    @org.springframework.data.jpa.repository.Query("""
            select b from GraphRunBinding b
            where b.systemKey = :system and b.difyTenant = :tenant and b.difyApp = :app
              and b.difyRelease = :release and exists (
                select e.id from GraphRunExecution e
                where e.systemKey = b.systemKey and e.runId = b.runId and e.executionId = :key
              )
            """)
    java.util.List<GraphRunBinding> candidates(
            @org.springframework.data.repository.query.Param("system") String system,
            @org.springframework.data.repository.query.Param("tenant") String tenant,
            @org.springframework.data.repository.query.Param("app") String app,
            @org.springframework.data.repository.query.Param("release") String release,
            @org.springframework.data.repository.query.Param("key") String key,
            org.springframework.data.domain.Pageable limit);

    Optional<GraphRunBinding> findBySystemKeyAndRunId(String systemKey, String runId);
}
