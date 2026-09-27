package com.observability.ingest;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface GraphTopologyRepository extends JpaRepository<GraphTopology, Long> {

    Optional<GraphTopology> findFirstBySystemKeyAndGraphIdOrderByRevisionDesc(String systemKey, String graphId);
}
