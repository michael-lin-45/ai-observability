package com.observability.session;

import java.util.Map;

public record SessionEventIngestResponse(String code, Map<String, Object> data) {
}
