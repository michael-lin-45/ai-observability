package com.observability.metrics.catalog;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.LlmLifecycleProjection;
import com.observability.metrics.Wave5RawLifecycleProjection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Loads classpath semantic-mapping profiles once. There is no reload path (C-3).
 */
@Component
public class SemanticMappingRepository {

    public static final String LEGACY_PROFILE = "legacy-default-v1";
    static final String TRACE_SESSION_ID = "langsmith.trace.session_id";
    private static final int OPENJIUWEN_SOURCE_KEY_COUNT = 62;
    private static final java.util.Set<String> REQUIRED_OPENJIUWEN_MASK_KEYS = java.util.Set.of(
            "openjiuwen.agent.inputs",
            "openjiuwen.agent.outputs",
            "openjiuwen.http.request_body",
            "openjiuwen.http.response_summary",
            "openjiuwen.subagent.query",
            "openjiuwen.subagent.content_summary",
            "openjiuwen.va.query_description",
            "openjiuwen.va.query_intent",
            "openjiuwen.va.response_summary",
            "openjiuwen.llm.reasoning_content");
    private static final java.util.Set<String> REQUIRED_OPENJIUWEN_DROP_KEYS = java.util.Set.of(
            "openjiuwen.stream.text",
            "openjiuwen.stream.tool_call.arguments_delta",
            "openjiuwen.gen_ai.response.prompt_token_ids",
            "openjiuwen.gen_ai.response.completion_token_ids",
            "openjiuwen.gen_ai.response.logprobs",
            "openjiuwen.trajectory.payload",
            "openjiuwen.subagent.sub_agent_url");

    private final AtomicReference<Snapshot> snapshot;

    @Autowired
    public SemanticMappingRepository(BackendMetricCatalog catalog) {
        this.snapshot = new AtomicReference<>(loadClasspath(catalog));
    }

    SemanticMappingRepository(Snapshot snapshot) {
        this.snapshot = new AtomicReference<>(snapshot);
    }

    public static SemanticMappingRepository fromYaml(String yaml, BackendMetricCatalog catalog) {
        Map<String, Object> document = parseYaml(yaml);
        SemanticMappingProfile profile = compile(document, 0);
        validateSessionPolicy(profile.name(), document);
        validateForbidden(profile.name(), document);
        validateGovernedKeyGroups(profile.name(), document, profile);
        validate(List.of(profile), catalog);
        return new SemanticMappingRepository(new Snapshot(
                profile.semanticMappingVersion(),
                Map.of(profile.name(), profile)));
    }

    public SemanticMappingProfile active(String profileName) {
        Snapshot current = snapshot.get();
        if (profileName != null) {
            SemanticMappingProfile named = current.profiles().get(profileName);
            if (named != null) {
                return named;
            }
        }
        SemanticMappingProfile legacy = current.profiles().get(LEGACY_PROFILE);
        if (legacy == null) {
            throw new IllegalStateException("legacy-default-v1 semantic mapping profile is missing");
        }
        return legacy;
    }

    public SemanticMappingProfile require(String profileName) {
        SemanticMappingProfile profile = snapshot.get().profiles().get(profileName);
        if (profile == null) {
            throw new IllegalArgumentException("Unknown semantic mapping profile: " + profileName);
        }
        return profile;
    }

    public String semanticMappingVersion() {
        return snapshot.get().version();
    }

    public boolean containsReloadHook() {
        return false;
    }

    private static Snapshot loadClasspath(BackendMetricCatalog catalog) {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:semantic-mapping/*.yaml");
            List<SemanticMappingProfile> profiles = new ArrayList<>();
            String version = "unversioned";
            for (Resource resource : resources) {
                try (InputStream in = resource.getInputStream()) {
                    Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(in);
                    if (!(loaded instanceof Map<?, ?> raw)) {
                        throw new IllegalStateException("Semantic mapping profile is not a map: " + resource.getFilename());
                    }
                    Map<String, Object> document = castMap(raw);
                    SemanticMappingProfile profile = compile(document, profiles.size());
                    validateSessionPolicy(profile.name(), document);
                    validateForbidden(profile.name(), document);
                    validateGovernedKeyGroups(profile.name(), document, profile);
                    profiles.add(profile);
                    if (LEGACY_PROFILE.equals(profile.name()) && profile.semanticMappingVersion() != null) {
                        version = profile.semanticMappingVersion();
                    }
                }
            }
            validate(profiles, catalog);
            Map<String, SemanticMappingProfile> byName = new LinkedHashMap<>();
            for (SemanticMappingProfile profile : profiles) {
                if (byName.put(profile.name(), profile) != null) {
                    throw new IllegalStateException("Duplicate semantic mapping profile: " + profile.name());
                }
            }
            if (!byName.containsKey(LEGACY_PROFILE)) {
                throw new IllegalStateException("legacy-default-v1 semantic mapping profile is missing");
            }
            return new Snapshot(version, Map.copyOf(byName));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load semantic mapping profiles", e);
        }
    }

    private static void validateSessionPolicy(String name, Map<String, Object> document) {
        Object raw = document.get("session_policy");
        if (!(raw instanceof Map<?, ?> policy)) {
            return;
        }
        java.util.List<String> accept = stringList(policy.get("accept"));
        java.util.List<String> reject = stringList(policy.get("reject"));
        if (accept.contains(TRACE_SESSION_ID)) {
            throw new IllegalStateException("Profile " + name + " rejects session source " + TRACE_SESSION_ID);
        }
        for (String rejected : reject) {
            if (accept.contains(rejected)) {
                throw new IllegalStateException(
                        "Profile " + name + " rejects session source " + rejected);
            }
        }
    }

    private static void validateForbidden(String name, Map<String, Object> document) {
        java.util.List<String> forbidden = stringList(document.get("forbidden_metrics"));
        if (forbidden.isEmpty()) {
            return;
        }
        Object rules = document.get("match_rules");
        if (!(rules instanceof java.util.List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> raw)) {
                continue;
            }
            String metricId = string(raw.get("metric_id"));
            if (metricId != null && forbidden.contains(metricId)) {
                throw new IllegalStateException("Profile " + name + " maps forbidden metric " + metricId);
            }
            Object onAttr = raw.get("on_attr");
            if (!(onAttr instanceof Map<?, ?> onMap)) {
                continue;
            }
            for (Object value : onMap.values()) {
                if (!(value instanceof Map<?, ?> nested)) {
                    continue;
                }
                for (Object id : nested.values()) {
                    if (forbidden.contains(String.valueOf(id))) {
                        throw new IllegalStateException(
                                "Profile " + name + " maps forbidden metric " + id);
                    }
                }
            }
        }
    }

    private static List<String> aliasSpecSources(String profile, String logical, Map<?, ?> spec) {
        List<String> sources = new ArrayList<>();
        Object from = spec.get("from");
        if (from instanceof String text && !text.isBlank()) {
            sources.add(text);
        }
        sources.addAll(stringList(from));
        sources.addAll(stringList(spec.get("accept")));
        List<String> reject = stringList(spec.get("reject"));
        for (String source : sources) {
            if (reject.contains(source) || ("session".equals(logical) && TRACE_SESSION_ID.equals(source))) {
                throw new IllegalStateException("Profile " + profile + " rejects session source " + source);
            }
        }
        return List.copyOf(sources);
    }

    static void validate(List<SemanticMappingProfile> profiles, BackendMetricCatalog catalog) {
        for (SemanticMappingProfile profile : profiles) {
            Map<String, List<Integer>> sourceOwners = new LinkedHashMap<>();
            for (MappingRule rule : profile.rules()) {
                if (rule.metricId() != null && !rule.metricId().isBlank()) {
                    requireKnown(catalog, profile, rule, rule.metricId());
                }
                rule.onAttr().values().forEach(targets -> targets.values()
                        .forEach(metricId -> requireKnown(catalog, profile, rule, metricId)));
                if ("substring_any".equals(rule.match()) && (rule.variants() == null || rule.variants().isEmpty())) {
                    throw new IllegalStateException(locate(profile, rule) + " variants must not be empty");
                }
                if (rule.sourceName() != null) {
                    sourceOwners.computeIfAbsent(rule.sourceName(), key -> new ArrayList<>()).add(rule.index());
                }
            }
            for (Map.Entry<String, List<Integer>> entry : sourceOwners.entrySet()) {
                if (entry.getValue().size() < 2) {
                    continue;
                }
                List<MappingRule> sameName = profile.rules().stream()
                        .filter(rule -> entry.getKey().equals(rule.sourceName()))
                        .toList();
                boolean allExclusive = sameName.stream().allMatch(rule -> !rule.onAttr().isEmpty());
                if (!allExclusive) {
                    throw new IllegalStateException("Profile " + profile.name()
                            + " has conflicting rules for source_name " + entry.getKey()
                            + " at indexes " + entry.getValue()
                            + " without mutually exclusive on_attr");
                }
            }
            Map<String, String> aliasOwner = new LinkedHashMap<>();
            profile.aliasGroups().forEach((logical, sources) -> {
                if (sources == null) {
                    return;
                }
                for (String source : sources) {
                    String previous = aliasOwner.put(source, logical);
                    if (previous != null && !previous.equals(logical)) {
                        throw new IllegalStateException("Profile " + profile.name()
                                + " alias source " + source + " maps to both " + previous + " and " + logical);
                    }
                }
            });
        }
    }

    private static void requireKnown(
            BackendMetricCatalog catalog, SemanticMappingProfile profile, MappingRule rule, String metricId) {
        if (LlmLifecycleProjection.isInternalMetricId(metricId)
                || Wave5RawLifecycleProjection.isInternalMetricId(metricId)) {
            return;
        }
        try {
            catalog.describe(metricId);
        } catch (RuntimeException e) {
            throw new IllegalStateException(locate(profile, rule) + " unknown metric_id " + metricId, e);
        }
    }

    private static String locate(SemanticMappingProfile profile, MappingRule rule) {
        return "Profile " + profile.name() + " rule " + rule.index();
    }

    @SuppressWarnings("unchecked")
    private static SemanticMappingProfile compile(Map<String, Object> document, int ordinal) {
        String name = string(document.get("profile"));
        if (name == null || name.isBlank()) {
            throw new IllegalStateException("Semantic mapping profile name is missing at document " + ordinal);
        }
        List<String> prefixes = stringList(map(document.get("source_namespace")).get("strip_prefixes"));
        Map<String, List<String>> aliases = new LinkedHashMap<>();
        Object aliasRaw = map(document.get("source_namespace")).get("alias_groups");
        if (aliasRaw instanceof Map<?, ?> aliasMap) {
            aliasMap.forEach((key, value) -> {
                String logical = String.valueOf(key);
                if (value instanceof Map<?, ?> spec) {
                    aliases.put(logical, aliasSpecSources(name, logical, spec));
                } else {
                    aliases.put(logical, stringList(value));
                }
            });
        }
        List<MappingRule> rules = new ArrayList<>();
        Object rulesRaw = document.get("match_rules");
        if (rulesRaw instanceof List<?> list) {
            int index = 1;
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> raw)) {
                    throw new IllegalStateException("Profile " + name + " rule " + index + " is not a map");
                }
                rules.add(compileRule(name, index, castMap(raw)));
                index++;
            }
        }
        Map<String, ValueFormat> formats = new LinkedHashMap<>();
        Object formatsRaw = document.get("value_formats");
        if (formatsRaw instanceof Map<?, ?> formatMap) {
            formatMap.forEach((key, value) -> formats.put(
                    String.valueOf(key), ValueFormat.parse(String.valueOf(value))));
        }
        GovernedKeyGroups governedKeyGroups = compileGovernedKeyGroups(document.get("governed_key_groups"));
        return new SemanticMappingProfile(
                name,
                string(document.get("schema_version")),
                string(document.get("semantic_mapping_version")),
                prefixes,
                aliases,
                rules,
                formats,
                governedKeyGroups);
    }

    private static GovernedKeyGroups compileGovernedKeyGroups(Object raw) {
        if (!(raw instanceof Map<?, ?> groups)) {
            return null;
        }
        Map<String, Object> entries = castMap(groups);
        return new GovernedKeyGroups(
                new java.util.LinkedHashSet<>(stringList(entries.get("source_inventory"))),
                new java.util.LinkedHashSet<>(stringList(entries.get("mask"))),
                new java.util.LinkedHashSet<>(stringList(entries.get("drop"))),
                new java.util.LinkedHashSet<>(stringList(entries.get("retain"))));
    }

    private static void validateGovernedKeyGroups(
            String profileName, Map<String, Object> document, SemanticMappingProfile profile) {
        boolean required = "openjiuwen-v1".equals(profileName);
        GovernedKeyGroups groups = profile.governedKeyGroups();
        if (groups == null) {
            if (required) {
                throw new IllegalStateException("Profile " + profileName + " is missing governed_key_groups");
            }
            return;
        }

        Map<String, Object> rawGroups = map(document.get("governed_key_groups"));
        for (String name : List.of("source_inventory", "mask", "drop", "retain")) {
            List<String> raw = stringList(rawGroups.get(name));
            Set<String> parsed = switch (name) {
                case "source_inventory" -> groups.inventory();
                case "mask" -> groups.mask();
                case "drop" -> groups.drop();
                default -> groups.retain();
            };
            if (raw.size() != parsed.size()) {
                throw new IllegalStateException("Profile " + profileName
                        + " governed_key_groups." + name + " contains duplicate or invalid keys");
            }
        }
        if (!required) {
            return;
        }
        if (groups.inventory().size() != OPENJIUWEN_SOURCE_KEY_COUNT
                || groups.inventory().stream().anyMatch(key -> !key.startsWith("openjiuwen."))) {
            throw new IllegalStateException("Profile " + profileName
                    + " governed_key_groups source_inventory must enumerate exactly 62 openjiuwen.* keys");
        }
        Set<String> allClassified = new java.util.LinkedHashSet<>();
        allClassified.addAll(groups.mask());
        allClassified.addAll(groups.drop());
        allClassified.addAll(groups.retain());
        Set<String> expected = new java.util.LinkedHashSet<>(groups.inventory());
        expected.addAll(REQUIRED_OPENJIUWEN_MASK_KEYS);
        expected.addAll(REQUIRED_OPENJIUWEN_DROP_KEYS);
        if (groups.mask().size() != REQUIRED_OPENJIUWEN_MASK_KEYS.size()
                || !groups.mask().equals(REQUIRED_OPENJIUWEN_MASK_KEYS)
                || !groups.drop().equals(REQUIRED_OPENJIUWEN_DROP_KEYS)
                || !allClassified.equals(expected)) {
            Set<String> missing = new java.util.LinkedHashSet<>(expected);
            missing.removeAll(allClassified);
            Set<String> extra = new java.util.LinkedHashSet<>(allClassified);
            extra.removeAll(expected);
            throw new IllegalStateException("Profile " + profileName
                    + " governed_key_groups must classify each source/sensitive key exactly once; missing="
                    + missing + ", extra=" + extra);
        }
        Set<String> overlap = new java.util.LinkedHashSet<>(groups.mask());
        overlap.retainAll(groups.drop());
        Set<String> otherOverlap = new java.util.LinkedHashSet<>(groups.mask());
        otherOverlap.retainAll(groups.retain());
        overlap.addAll(otherOverlap);
        otherOverlap = new java.util.LinkedHashSet<>(groups.drop());
        otherOverlap.retainAll(groups.retain());
        overlap.addAll(otherOverlap);
        if (!overlap.isEmpty()) {
            throw new IllegalStateException("Profile " + profileName
                    + " governed_key_groups overlap: " + overlap);
        }
        if (java.util.stream.Stream.of(groups.mask(), groups.drop(), groups.retain())
                .flatMap(Set::stream).anyMatch(key -> !key.startsWith("openjiuwen."))) {
            throw new IllegalStateException("Profile " + profileName
                    + " governed_key_groups contains a non-openjiuwen key");
        }
    }

    private static MappingRule compileRule(String profile, int index, Map<String, Object> raw) {
        String match = string(raw.get("match"));
        if (match == null || match.isBlank()) {
            match = raw.get("when_attr") != null ? "when_attr" : "exact";
        }
        Pattern regex = null;
        if ("regex".equals(match)) {
            String expression = string(raw.get("regex"));
            if (expression == null || expression.isBlank()) {
                expression = string(raw.get("source_name"));
            }
            try {
                regex = Pattern.compile(expression == null ? "" : expression);
            } catch (PatternSyntaxException e) {
                throw new IllegalStateException(
                        "Profile " + profile + " rule " + index + " regex failed to compile", e);
            }
        }
        Map<String, Map<String, String>> onAttr = new LinkedHashMap<>();
        Object onAttrRaw = raw.get("on_attr");
        if (onAttrRaw instanceof Map<?, ?> onMap) {
            onMap.forEach((key, value) -> {
                Map<String, String> targets = new LinkedHashMap<>();
                if (value instanceof Map<?, ?> nested) {
                    nested.forEach((innerKey, innerValue) ->
                            targets.put(String.valueOf(innerKey), String.valueOf(innerValue)));
                }
                onAttr.put(String.valueOf(key), Map.copyOf(targets));
            });
        }
        Map<String, String> fixed = new LinkedHashMap<>();
        Object fixedRaw = raw.get("fixed_tags");
        if (fixedRaw instanceof Map<?, ?> fixedMap) {
            fixedMap.forEach((key, value) -> fixed.put(String.valueOf(key), String.valueOf(value)));
        }
        Object writeAs = raw.get("write_as");
        String metricId = string(raw.get("metric_id"));
        if (writeAs instanceof Map<?, ?> writeMap) {
            if (writeMap.get("metric_id") != null) {
                metricId = String.valueOf(writeMap.get("metric_id"));
            }
            Object tags = writeMap.get("tags");
            if (tags instanceof Map<?, ?> tagMap) {
                tagMap.forEach((key, value) -> fixed.put(String.valueOf(key), String.valueOf(value)));
            }
        }
        return new MappingRule(
                index,
                string(raw.get("when_attr")),
                Boolean.TRUE.equals(raw.get("use_attr_value")) || raw.get("when_attr") != null,
                string(raw.get("source_name")),
                match,
                stringList(raw.get("variants")),
                regex,
                metricId,
                string(raw.get("rename_canonical_to")),
                onAttr,
                fixed);
    }

    private static Map<String, Object> parseYaml(String yaml) {
        Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);
        if (!(loaded instanceof Map<?, ?> raw)) {
            throw new IllegalArgumentException("Semantic mapping document is not a map");
        }
        return castMap(raw);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> raw) {
        Map<String, Object> copy = new LinkedHashMap<>();
        raw.forEach((key, value) -> copy.put(String.valueOf(key), value));
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        if (!(value instanceof Map<?, ?> raw)) {
            return Map.of();
        }
        return castMap(raw);
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Object item : list) {
            if (item != null) {
                result.add(String.valueOf(item));
            }
        }
        return List.copyOf(result);
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    public record Snapshot(String version, Map<String, SemanticMappingProfile> profiles) {
        public Snapshot {
            profiles = profiles == null ? Map.of() : Map.copyOf(profiles);
        }
    }
}
