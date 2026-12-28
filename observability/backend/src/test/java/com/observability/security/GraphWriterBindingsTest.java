package com.observability.security;

import com.observability.ingest.GraphIngestRejected;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GraphWriterBindingsTest {
    private final IngestServicePrincipal named = new IngestServicePrincipal("ingest", Set.of("df"), "agent");
    private final IngestServicePrincipal shared = new IngestServicePrincipal("ingest", Set.of("*"));

    @Test
    void noImplicitOwnerOrCrossSystemLookup() {
        var legacy = new GraphWriterBindings("");
        legacy.require(shared, "df", false);
        assertThatThrownBy(() -> legacy.require(shared, "df", true)).isInstanceOf(GraphIngestRejected.class);
        assertThatThrownBy(() -> legacy.require(named, "df", true)).isInstanceOf(GraphIngestRejected.class);
        var graph = new GraphWriterBindings("df:agent");
        graph.validate(List.of(named));
        graph.require(named, "df", true);
        graph.require(shared, "legacy", false);
        assertThatThrownBy(() -> graph.require(shared, "df", false)).isInstanceOf(GraphIngestRejected.class);
        assertThatThrownBy(() -> graph.require(named, "legacy", true)).isInstanceOf(GraphIngestRejected.class);
        assertThatThrownBy(() -> graph.require(new IngestServicePrincipal("ingest", Set.of("df"), "other"),
                "df", true)).isInstanceOf(GraphIngestRejected.class);
    }

    @Test
    void rejectAmbiguousMalformedAndUnregisteredOwners() {
        for (String value : List.of("df:a,df:b", "df:agent,", "df:*", "df", "df:", ":agent", "df:a:b")) {
            assertThatThrownBy(() -> new GraphWriterBindings(value)).isInstanceOf(IllegalStateException.class);
        }
        for (String value : List.of("df:other", "other:agent")) {
            assertThatThrownBy(() -> new GraphWriterBindings(value).validate(List.of(named, shared)))
                    .isInstanceOf(IllegalStateException.class);
        }
    }
}
