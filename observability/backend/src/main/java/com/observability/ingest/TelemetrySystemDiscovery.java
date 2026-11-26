package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Insert-only discovery of an authenticated, explicit OTLP system/producer pair. */
@Component
public class TelemetrySystemDiscovery {
    private final SystemDirectory directory;
    private final JdbcTemplate jdbc;
    private final IngestMutationCoordinator coordinator;
    private final ObjectMapper mapper;

    public TelemetrySystemDiscovery(SystemDirectory directory, JdbcTemplate jdbc,
            IngestMutationCoordinator coordinator, ObjectMapper mapper) {
        this.directory = directory; this.jdbc = jdbc; this.coordinator = coordinator; this.mapper = mapper;
    }

    public void discover(Map<String,String> attributes) {
        String system = attributes.get("system_key"), producer = attributes.get("producer.id"), service = attributes.get("service.name");
        if (!identifier(system) || !SystemIdentifiers.producer(producer)
                || !text(service, 64) || SystemResolution.UNKNOWN.equalsIgnoreCase(system)) return;
        var mapped = directory.systemKeyForProducer(producer);
        if (mapped.isPresent()) return; // Existing mappings, including conflicts, are never rewritten.
        String code = attributes.get("system_code");
        if (text(code,64) && directory.systemKeyForUpstreamCode(code).filter(key -> !system.equals(key)).isPresent()) return;
        try {
            // The existing DB coordination row serializes first discovery across JVMs. The fast
            // path above avoids this lock after registration. SQL INSERT never merges admin rows.
            coordinator.execute("telemetry-system-discovery", "directory", "all", () -> {
                if (directory.systemKeyForProducer(producer).isPresent()) return null;
                if (text(code,64) && directory.systemKeyForUpstreamCode(code).filter(key -> !system.equals(key)).isPresent()) return null;
                Instant now = Instant.now();
                Integer exists = jdbc.queryForObject("select count(*) from obs_system where system_key=?", Integer.class, system);
                if (exists == null || exists == 0) {
                    String names;
                    try { names = mapper.writeValueAsString(List.of(service)); }
                    catch (Exception invalid) { throw new IllegalArgumentException("Invalid service identity"); }
                    String env = attributes.get("deployment.environment.name");
                    jdbc.update("insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,deployment_environment,created_at,updated_at) values (?,?,?,?,?,?,?,?)",
                            system, system, "ACTIVE", "legacy-default-v1", names, text(env,64) ? env : null, now, now);
                }
                jdbc.update("insert into obs_system_producer(producer,system_key,created_at) values (?,?,?)", producer, system, now);
                return null;
            });
        } catch (DataIntegrityViolationException concurrentAdministrator) {
            // A concurrent insert is authoritative. Its transaction won; re-resolution below
            // reports any conflict, without retrying a merge or changing a mapping.
        }
    }

    static boolean identifier(String value) { return SystemIdentifiers.system(value); }
    static boolean text(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit && value.chars().noneMatch(Character::isISOControl);
    }
}
