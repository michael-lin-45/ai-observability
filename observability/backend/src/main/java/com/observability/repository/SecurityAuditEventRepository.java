package com.observability.repository;

import com.observability.model.SecurityAuditEvent;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SecurityAuditEventRepository extends JpaRepository<SecurityAuditEvent, String>,
        JpaSpecificationExecutor<SecurityAuditEvent> {
}
