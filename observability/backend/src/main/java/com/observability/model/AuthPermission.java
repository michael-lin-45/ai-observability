package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Fixed permission catalog entry used by RBAC roles. */
@Entity
@Table(name = "auth_permission")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuthPermission {

    @Id
    @Column(name = "code", nullable = false, length = 64)
    private String code;

    @Column(name = "name", nullable = false, length = 128)
    private String name;

    @Column(name = "permission_group", nullable = false, length = 64)
    private String permissionGroup;

    @Column(name = "description", length = 512)
    private String description;

    @Column(name = "display_order", nullable = false)
    private Integer displayOrder;
}
