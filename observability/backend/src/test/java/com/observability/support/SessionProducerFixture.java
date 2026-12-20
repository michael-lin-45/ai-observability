package com.observability.support;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@TestConfiguration
public class SessionProducerFixture {
    @Bean
    SystemResolver sessionResolver() {
        return new SystemResolver(new SystemDirectory() {
            public List<RegisteredSystem> systems() { return List.of(); }
            public Optional<String> systemKeyForProducer(String producer) {
                return Set.of("producer-race", "producer-a", "producer-b").contains(producer)
                        ? Optional.of("mbank-demo") : Optional.empty();
            }
        });
    }
}
