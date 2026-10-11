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
        String reference = OtlpParserService.storedSpanAttribute("graph.definition", "x".repeat(8193));
        assertThat(reference).startsWith("ref:graph-definition:");
        assertThat(reference).doesNotContain("truncated");
        assertThat(com.observability.ingest.GraphDefinitionArchive.lookup(reference)).hasSize(8193);
        assertThat(OtlpParserService.storedSpanAttribute("http.url", "x".repeat(4097))).contains("truncated");
        assertThat(OtlpParserService.spanAttributeCharLimit("http.url")).isEqualTo(4096);
    }

    @Test
    void oversizedDefinitionIsWrittenToTheTopologySinkAndReadBackByHash() {
        String body = "{\"graphId\":\"g-big\",\"nodes\":[{\"id\":\"a\"}],\"pad\":\"" + "x".repeat(8300) + "\"}";
        String[] saved = new String[1];
        com.observability.ingest.GraphDefinitionArchive.bind(new com.observability.ingest.GraphDefinitionArchive.Sink() {
            @Override
            public void save(String systemKey, String graphId, String definition, String contentHash) {
                saved[0] = systemKey + "|" + graphId + "|" + definition.length();
            }

            @Override
            public String findByHash(String contentHash) {
                return "from-table".equals(contentHash) ? body : null;
            }
        });
        try {
            com.observability.model.SpanEntity entity = new com.observability.model.SpanEntity();
            entity.setSystemKey("java-jiuwen");
            String reference = OtlpParserService.storedSpanAttribute("graph.definition", body, entity);
            assertThat(reference).startsWith("ref:graph-definition:");
            assertThat(reference).doesNotContain("truncated");
            assertThat(saved[0]).isEqualTo("java-jiuwen|g-big|" + body.length());
            assertThat(com.observability.ingest.GraphDefinitionArchive.lookup("from-table")).isEqualTo(body);
        } finally {
            com.observability.ingest.GraphDefinitionArchive.bind(null);
        }
    }

    @Test
    void oversizedDefinitionWithoutBodyGraphIdUsesTheSpanGraphId() {
        String body = "{\"nodes\":[{\"id\":\"a\"}],\"pad\":\"" + "x".repeat(8300) + "\"}";
        String[] saved = new String[1];
        com.observability.ingest.GraphDefinitionArchive.bind(new com.observability.ingest.GraphDefinitionArchive.Sink() {
            @Override
            public void save(String systemKey, String graphId, String definition, String contentHash) {
                saved[0] = systemKey + "|" + graphId;
            }

            @Override
            public String findByHash(String contentHash) {
                return null;
            }
        });
        try {
            com.observability.model.SpanEntity entity = new com.observability.model.SpanEntity();
            entity.setSystemKey("java-jiuwen");
            OtlpParserService.storedSpanAttribute("graph.definition", body, entity, "g-span");
            assertThat(saved[0]).isEqualTo("java-jiuwen|g-span");
        } finally {
            com.observability.ingest.GraphDefinitionArchive.bind(null);
        }
    }

    @Test
    void conflictingSpanAndBodyGraphIdsAreNotStored() {
        String body = "{\"graphId\":\"g-body\",\"nodes\":[{\"id\":\"a\"}],\"pad\":\"" + "x".repeat(8300) + "\"}";
        boolean[] saved = new boolean[1];
        com.observability.ingest.GraphDefinitionArchive.bind(new com.observability.ingest.GraphDefinitionArchive.Sink() {
            @Override
            public void save(String systemKey, String graphId, String definition, String contentHash) {
                saved[0] = true;
            }

            @Override
            public String findByHash(String contentHash) {
                return null;
            }
        });
        try {
            com.observability.model.SpanEntity entity = new com.observability.model.SpanEntity();
            entity.setSystemKey("java-jiuwen");
            String reference = OtlpParserService.storedSpanAttribute("graph.definition", body, entity, "g-span");
            assertThat(reference).startsWith("ref:graph-definition:");
            assertThat(saved[0]).isFalse();
        } finally {
            com.observability.ingest.GraphDefinitionArchive.bind(null);
        }
    }
}
