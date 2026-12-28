package com.observability.service;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuxModelIoSummaryTest {
    @Test
    void exposesOnlySupportedVersionedAuxiliarySummaries() {
        var rec = Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.io.schema", "summary.v1");
        var embed = Map.of("ai.aux.kind", "EMBEDDING", "ai.aux.io.schema", "summary.v1");
        String safe = "{\"selectedCount\":1,\"selectedIds\":[\"sku-426551\"]}";
        assertThat(AuxModelIoSummary.validate(rec, "ai.io.response", safe)).isEqualTo(safe);
        assertThat(AuxModelIoSummary.validate(rec, "ai.io.prompt", safe)).isNull();
        assertThat(AuxModelIoSummary.validate(Map.of("ai.aux.kind", "RECOMMENDATION"), "ai.io.response", safe)).isNull();
        assertThat(AuxModelIoSummary.validate(rec, "ai.io.response", "{\"selectedIds\":[\"13800138000\"]}")).isNull();
        assertThat(AuxModelIoSummary.validate(rec, "ai.io.response", "{\"password\":\"fixture\"}")).isNull();
        assertThat(AuxModelIoSummary.validate(embed, "ai.io.response", "{\"dimensions\":[1536]}")).isNotNull();
        assertThat(AuxModelIoSummary.validate(embed, "ai.io.response", "{\"vectors\":[[0.123]]}")).isNull();
    }
}
