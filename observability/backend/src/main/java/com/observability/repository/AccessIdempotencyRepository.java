package com.observability.repository;

import com.observability.model.ObsAccessIdempotency;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccessIdempotencyRepository extends JpaRepository<ObsAccessIdempotency, String> {
}
