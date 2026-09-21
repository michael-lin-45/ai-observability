package com.observability.security.dto;

public record RoleUpdateRequest(String code, String name, String description, Long version) {
}
