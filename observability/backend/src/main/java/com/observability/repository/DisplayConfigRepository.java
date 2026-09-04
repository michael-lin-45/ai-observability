package com.observability.repository;

import com.observability.model.DisplayConfigRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DisplayConfigRepository extends JpaRepository<DisplayConfigRecord, Long> {
}
