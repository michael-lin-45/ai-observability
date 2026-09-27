package com.observability.ingest;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ObsSystemProducerRepository extends JpaRepository<ObsSystemProducer, String> {
}
