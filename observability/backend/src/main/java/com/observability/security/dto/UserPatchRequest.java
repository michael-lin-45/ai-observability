package com.observability.security.dto;

public record UserPatchRequest(String displayName, Boolean enabled, Long version) {
}
