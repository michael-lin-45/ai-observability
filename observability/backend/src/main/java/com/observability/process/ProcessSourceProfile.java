package com.observability.process;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * ProcessSourceProfileV1 解析与来源诊断（设计 §7、§8）。
 *
 * <p>只声明受控 adapter 的来源能力，不授予访问权。启用时 profile 缺失或非法直接拒绝启用。
 * 未启用时允许为空；但若提供内容仍按同一严格 schema 解析。</p>
 */
@Component
public class ProcessSourceProfile {

    public record Source(String systemKey, String producer, String serviceName, String scopeName,
                         String scopeVersion, String framework, Set<String> channels,
                         Set<String> kinds, String implementationRef, String readableSummarySource,
                         String readableSummaryVersion) {
        public Source(String systemKey, String producer, String serviceName, String scopeName,
                      String scopeVersion, String framework, Set<String> channels, Set<String> kinds,
                      String implementationRef) {
            this(systemKey, producer, serviceName, scopeName, scopeVersion, framework, channels, kinds,
                    implementationRef, null, null);
        }
        public boolean allows(String channel, String recordKind) {
            if (!channels.contains(channel)) {
                return false;
            }
            for (Map.Entry<String, Set<String>> entry : ProcessVocabulary.KINDS_BY_SOURCE.entrySet()) {
                String sourceKind = entry.getKey();
                if (entry.getValue().contains(recordKind)
                        && kinds.contains(sourceKind)
                        && ProcessVocabulary.CHANNELS_BY_SOURCE.getOrDefault(sourceKind, Set.of()).contains(channel)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");
    private static final Set<String> SOURCE_FIELDS = Set.of(
            "system_key", "producer", "service_name", "scope_name", "scope_version",
            "framework", "source_channels", "source_kinds", "implementation_ref", "readable_summary");

    private record Binding(String systemKey, String serviceName, String producer, String scopeName,
                           String scopeVersion) { }

    private final TraceProcessProperties properties;
    private final Map<String, List<Source>> bySystemKey = new LinkedHashMap<>();
    private boolean configured;

    public ProcessSourceProfile(TraceProcessProperties properties) {
        this.properties = properties;
    }

    @PostConstruct
    void parse() {
        String raw = properties.getProfileV1();
        if (raw == null || raw.isBlank()) {
            this.configured = false;
            return;
        }
        ObjectMapper strict = JsonMapper.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build();
        try {
            JsonNode root = strict.readTree(raw);
            if (root == null || !root.isObject()) {
                throw invalid("profile must be a JSON object");
            }
            Set<String> rootFields = fieldNames(root);
            if (!rootFields.equals(Set.of("schema_version", "sources"))) {
                throw invalid("profile top-level fields must be schema_version and sources");
            }
            if (!ProcessVocabulary.SCHEMA_VERSION.equals(text(root.get("schema_version")))) {
                throw invalid("schema_version must be \"1\"");
            }
            JsonNode sources = root.get("sources");
            if (sources == null || !sources.isArray() || sources.size() < 1 || sources.size() > 32) {
                throw invalid("sources must be an array of 1..32 items");
            }
            Set<Binding> seenBindings = new LinkedHashSet<>();
            for (JsonNode node : sources) {
                Source source = parseSource(node);
                if (!seenBindings.add(new Binding(source.systemKey(), source.serviceName(), source.producer(),
                        source.scopeName(), source.scopeVersion()))) {
                    throw invalid("duplicate source binding for system_key: " + source.systemKey());
                }
                bySystemKey.computeIfAbsent(source.systemKey(), k -> new ArrayList<>()).add(source);
            }
            this.configured = true;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw invalid("profile is not valid JSON");
        }
    }

    private Source parseSource(JsonNode node) {
        if (!node.isObject()) {
            throw invalid("source must be an object");
        }
        Set<String> fields = fieldNames(node);
        if (!SOURCE_FIELDS.containsAll(fields)) {
            throw invalid("unknown source field");
        }
        String systemKey = requiredIdentifier(node, "system_key");
        String producer = requiredIdentifier(node, "producer");
        String serviceName = requiredIdentifier(node, "service_name");
        String scopeName = requiredIdentifier(node, "scope_name");
        String scopeVersion = requiredIdentifier(node, "scope_version");
        String framework = text(node.get("framework"));
        if (!"SAA".equals(framework) && !"JIUWEN".equals(framework)) {
            throw invalid("framework must be SAA or JIUWEN");
        }
        String implementationRef = null;
        if (node.has("implementation_ref")) {
            implementationRef = text(node.get("implementation_ref"));
            if (implementationRef == null || !SHA256.matcher(implementationRef).matches()) {
                throw invalid("implementation_ref must be a lowercase SHA256");
            }
        }
        Set<String> channels = enumList(node.get("source_channels"), ProcessVocabulary.CHANNELS, "source_channels");
        Set<String> kinds = enumList(node.get("source_kinds"), ProcessVocabulary.ALL_SOURCE_KINDS, "source_kinds");
        boolean everyKindHasChannel = kinds.stream().allMatch(kind -> ProcessVocabulary.CHANNELS_BY_SOURCE
                .getOrDefault(kind, Set.of()).stream().anyMatch(channels::contains));
        if (!everyKindHasChannel) {
            throw invalid("source_kinds have no compatible channel");
        }
        boolean everyChannelHasKind = channels.stream().allMatch(channel -> kinds.stream()
                .anyMatch(kind -> ProcessVocabulary.CHANNELS_BY_SOURCE.getOrDefault(kind, Set.of()).contains(channel)));
        if (!everyChannelHasKind) {
            throw invalid("source_channels have no compatible kind");
        }
        String summarySource = null;
        String summaryVersion = null;
        if (node.has("readable_summary")) {
            JsonNode approval = node.get("readable_summary");
            if (!approval.isObject() || !fieldNames(approval).equals(Set.of("source", "redaction_version"))
                    || implementationRef == null || !kinds.contains("MODEL_STAGE")) {
                throw invalid("readable_summary requires an implementation_ref and MODEL_STAGE");
            }
            summarySource = text(approval.get("source"));
            summaryVersion = requiredIdentifier(approval, "redaction_version");
            if (summarySource == null || !ProcessVocabulary.CONTENT_SOURCES.contains(summarySource)) {
                throw invalid("unknown readable_summary source");
            }
        }
        return new Source(systemKey, producer, serviceName, scopeName, scopeVersion, framework,
                channels, kinds, implementationRef, summarySource, summaryVersion);
    }

    private Set<String> enumList(JsonNode node, Set<String> allowed, String name) {
        if (node == null || !node.isArray() || node.size() == 0 || node.size() > 16) {
            throw invalid(name + " must be a non-empty array");
        }
        Set<String> values = new LinkedHashSet<>();
        for (JsonNode item : node) {
            String value = text(item);
            if (value == null || !allowed.contains(value)) {
                throw invalid(name + " contains an unknown value");
            }
            if (!values.add(value)) {
                throw invalid(name + " contains duplicates");
            }
        }
        return values;
    }

    private String requiredIdentifier(JsonNode node, String field) {
        String value = text(node.get(field));
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw invalid(field + " must be a valid identifier");
        }
        return value;
    }

    private static String text(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new LinkedHashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private IllegalStateException invalid(String detail) {
        return new IllegalStateException("Invalid observability.trace-process.profile-v1: " + detail);
    }

    public boolean isConfigured() {
        return configured;
    }

    public Collection<Source> sources() {
        List<Source> all = new ArrayList<>();
        bySystemKey.values().forEach(all::addAll);
        return all;
    }

    public Set<String> configuredSystemKeys() {
        return bySystemKey.keySet();
    }

    Optional<Source> resolve(String systemKey, String serviceName, String producer,
                             String scopeName, String scopeVersion) {
        return sourcesFor(systemKey, serviceName)
                .filter(source -> source.producer().equals(producer) && scopeMatches(source, scopeName, scopeVersion))
                .findFirst();
    }

    Optional<Source> resolveLegacyIngest(String systemKey, String serviceName, String scopeName, String scopeVersion) {
        if (!configured || systemKey == null || bySystemKey.getOrDefault(systemKey, List.of()).size() != 1) {
            return Optional.empty();
        }
        return sourcesFor(systemKey, serviceName)
                .filter(source -> scopeMatches(source, scopeName, scopeVersion))
                .findFirst();
    }

    Optional<Source> resolveLegacyRead(String systemKey, String serviceName, String scopeName, String scopeVersion) {
        List<Source> matches = sourcesFor(systemKey, serviceName)
                .filter(source -> (scopeName == null && scopeVersion == null)
                        || scopeMatches(source, scopeName, scopeVersion))
                .limit(2)
                .toList();
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    private static boolean scopeMatches(Source source, String scopeName, String scopeVersion) {
        return source.scopeName().equals(scopeName) && source.scopeVersion().equals(scopeVersion);
    }

    private java.util.stream.Stream<Source> sourcesFor(String systemKey, String serviceName) {
        if (!configured || systemKey == null) return java.util.stream.Stream.empty();
        return bySystemKey.getOrDefault(systemKey, List.of()).stream()
                .filter(source -> source.serviceName().equals(serviceName));
    }
}
