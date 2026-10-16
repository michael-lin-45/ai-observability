package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.util.*;

/** Approved mapping candidates, not a claim that every producer emits every metric. */
@Component
public final class ProfileMetricDispositionView {
    private final String profile;
    private final List<Map<String, String>> rows;
    public ProfileMetricDispositionView(ObjectMapper mapper) {
        try (var input = new ClassPathResource("semantic-mapping/openjiuwen-disposition-v1.json").getInputStream()) {
            var document = mapper.readTree(input);
            profile = document.path("profile").asText();
            if (!profile.matches("[A-Za-z0-9-]{1,64}") || !document.path("metrics").isArray()) throw new IllegalArgumentException();
            List<Map<String,String>> projected = new ArrayList<>();
            Set<String> names = new HashSet<>();
            for (var metric : document.path("metrics")) {
                String name = metric.path("name").asText(), disposition = metric.path("disposition").asText();
                if (!name.matches("[A-Za-z0-9_.-]{1,128}") || !disposition.matches("[A-Z_]{1,64}") || !names.add(name)) throw new IllegalArgumentException();
                String readiness = disposition.startsWith("MAPPED") && !metric.has("catalog_gate")
                        ? "MAPPING_DECLARED" : "WAITING_SOURCE";
                projected.add(Map.of("name", name, "unit", metric.path("unit").asText(), "disposition", disposition, "readiness", readiness));
            }
            rows = List.copyOf(projected);
        } catch (Exception invalid) { throw new IllegalArgumentException("SOURCE_DISPOSITION_MANIFEST_INVALID"); }
    }
    public Map<String, List<Map<String, String>>> forProfiles(Set<String> authorizedProfiles) {
        return authorizedProfiles.contains(profile) ? Map.of(profile, rows) : Map.of();
    }
}
