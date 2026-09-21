package com.observability.security.dto;

public record PasswordResetRequest(String temporaryPassword, Long version) {
}
