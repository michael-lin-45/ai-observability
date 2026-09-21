package com.observability.security.dto;

import java.util.List;

public record UserRolesRequest(List<String> roleCodes, Long version) {
}
