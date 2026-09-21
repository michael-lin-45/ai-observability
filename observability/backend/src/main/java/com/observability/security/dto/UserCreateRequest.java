package com.observability.security.dto;

import java.util.List;

public record UserCreateRequest(String username, String displayName, String password, List<String> roles) {
}
