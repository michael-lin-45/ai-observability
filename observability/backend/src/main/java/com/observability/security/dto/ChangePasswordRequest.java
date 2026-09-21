package com.observability.security.dto;

public record ChangePasswordRequest(String oldPassword, String newPassword) {
}
