package com.observability.ingest;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Component
public class JpaSystemDirectory implements SystemDirectory {

    private static final TypeReference<List<String>> NAMES = new TypeReference<>() { };

    private final ObsSystemRepository systems;
    private final ObsSystemProducerRepository producers;
    private final ObjectMapper objectMapper;

    public JpaSystemDirectory(
            ObsSystemRepository systems,
            ObsSystemProducerRepository producers,
            ObjectMapper objectMapper) {
        this.systems = systems;
        this.producers = producers;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<RegisteredSystem> systems() {
        return systems.findAll().stream()
                .map(row -> new RegisteredSystem(
                        row.getSystemKey(),
                        row.getMappingProfile(),
                        parseNames(row.getResourceServiceNames()),
                        row.getDeploymentEnvironment(),
                        row.getStatus(),
                        row.getUpstreamSystemCode()))
                .toList();
    }

    @Override
    public Optional<String> systemKeyForProducer(String producer) {
        return producers.findById(producer).map(ObsSystemProducer::getSystemKey);
    }

    private Set<String> parseNames(String json) {
        if (json == null || json.isBlank()) {
            return Set.of();
        }
        try {
            List<String> names = objectMapper.readValue(json, NAMES);
            return new LinkedHashSet<>(names);
        } catch (Exception e) {
            return Set.of();
        }
    }
}
