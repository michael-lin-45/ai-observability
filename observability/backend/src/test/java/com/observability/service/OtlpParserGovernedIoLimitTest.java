package com.observability.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OtlpParserGovernedIoLimitTest {

    @Test
    void governedIoUses32kSoTrailingUserIsNotHeadChopped() {
        assertThat(OtlpParserService.spanAttributeCharLimit("ai.io.prompt")).isEqualTo(32768);
        assertThat(OtlpParserService.spanAttributeCharLimit("ai.io.response")).isEqualTo(32768);
        assertThat(OtlpParserService.spanAttributeCharLimit("graph.node.input")).isEqualTo(32768);
        assertThat(OtlpParserService.spanAttributeCharLimit("graph.node.output")).isEqualTo(32768);
        assertThat(OtlpParserService.spanAttributeCharLimit("graph.definition")).isEqualTo(8192);
        assertThat(OtlpParserService.spanAttributeCharLimit("http.url")).isEqualTo(4096);
    }
}
