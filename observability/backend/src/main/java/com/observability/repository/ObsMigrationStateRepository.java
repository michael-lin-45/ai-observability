package com.observability.repository;

import com.observability.model.ObsMigrationState;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ObsMigrationStateRepository extends JpaRepository<ObsMigrationState,String> { }
