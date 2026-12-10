package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.util.UriComponentsBuilder;

@Configuration(proxyBeanMethods = false)
class NativeRunCohortConfiguration {
    private static final String PREFIX = "observability.metrics.native-run-cohort.";
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final String PATH = "/internal/v1/native-turn-roster";

    @Bean
    NativeRunCohortQuery nativeRunCohortQuery(Environment environment, ObjectMapper mapper) {
        Map<String, Reader> readers = new HashMap<>();
        register(readers, environment, "spring", "mbank-demo");
        register(readers, environment, "jiuwen", "mobile-bank-jiuwen-java");
        var client = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
        return new NativeRunCohortQuery((system, producer, from, to) -> {
            Reader reader = readers.get(system);
            if (reader == null) return Optional.empty();
            return read(client, mapper, reader, system, producer, from, to);
        }, Set.copyOf(readers.keySet()));
    }

    private static void register(Map<String, Reader> readers, Environment environment, String stack, String system) {
        String base = environment.getProperty(PREFIX + stack + ".base-url", "");
        String token = environment.getProperty(PREFIX + stack + ".read-token", "");
        if (base.isBlank() && token.isBlank()) return;
        URI address = URI.create(base);
        boolean allowedTransport = "https".equals(address.getScheme())
                || ("http".equals(address.getScheme()) && "127.0.0.1".equals(address.getHost()));
        if (!allowedTransport || address.getHost() == null || address.getUserInfo() != null
                || address.getQuery() != null || address.getFragment() != null
                || !java.util.Set.of("", "/").contains(address.getPath()) || token.length() < 32) {
            throw new IllegalArgumentException("Invalid native run cohort owner configuration for " + stack);
        }
        readers.put(system, new Reader(address.resolve(PATH), token));
    }

    private static Optional<NativeRunCohortQuery.Snapshot> read(HttpClient client, ObjectMapper mapper, Reader reader,
            String system, String producer, Instant from, Instant to) {
        URI address = UriComponentsBuilder.fromUri(reader.address())
                .queryParam("system", system).queryParam("producer", producer)
                .queryParam("from", from).queryParam("to", to).build().encode().toUri();
        var request = HttpRequest.newBuilder(address).timeout(TIMEOUT)
                .header("Authorization", "Bearer " + reader.token()).GET().build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200 || response.body().length > 2_500_000) return Optional.empty();
            return Optional.ofNullable(mapper.readValue(response.body(), NativeRunCohortQuery.Snapshot.class));
        } catch (IOException | IllegalArgumentException unavailable) {
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private record Reader(URI address, String token) { }
}
