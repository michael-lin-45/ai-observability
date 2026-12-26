package com.observability.security;

import org.junit.jupiter.api.Test;
import java.util.Set;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class IngestWriterBindingTest {
    @Test void onlyOnePrimaryPerSystemAndNoSharedCredential() {
        String a = UUID.randomUUID().toString();
        String b = UUID.randomUUID().toString();
        String first = IngestTokenFilter.digest(a) + ":one:worker";
        String other = IngestTokenFilter.digest(b) + ":two:second";
        var systems = Set.of("one", "two");
        var writers = IngestTokenFilter.parseBindings(first + "," + other, systems, "");
        var writer = writers.get(IngestTokenFilter.digest(a));
        assertThat(writer.allowsSystem("one")).isTrue();
        assertThat(writer.allowsSystem("two")).isFalse();
        assertThat(writer.allowsWriter("worker")).isTrue();
        assertThat(writer.allowsWriter("shadow")).isFalse();
        assertThat(writer.allowsWriter(null)).isFalse();
        for (String bad : new String[]{first + "," + other.replace("two", "one"), first + "," + first,
                first.replace("one", "three"), "invalid", first + ","}) {
            assertThatThrownBy(() -> IngestTokenFilter.parseBindings(bad, systems, ""))
                    .hasMessage("INVALID_INGEST_WRITER_BINDING");
        }
        assertThatThrownBy(() -> IngestTokenFilter.parseBindings(first, systems, a))
                .hasMessage("INVALID_INGEST_WRITER_BINDING");
    }
}
