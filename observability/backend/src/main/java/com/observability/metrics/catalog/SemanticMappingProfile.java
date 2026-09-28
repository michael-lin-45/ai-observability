package com.observability.metrics.catalog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Loaded semantic-mapping profile. Matching is first-hit. */
public record SemanticMappingProfile(
        String name,
        String schemaVersion,
        String semanticMappingVersion,
        List<String> stripPrefixes,
        Map<String, List<String>> aliasGroups,
        List<MappingRule> rules,
        Map<String, ValueFormat> valueFormats,
        GovernedKeyGroups governedKeyGroups) {

    public SemanticMappingProfile {
        stripPrefixes = stripPrefixes == null ? List.of() : List.copyOf(stripPrefixes);
        aliasGroups = aliasGroups == null ? Map.of() : Map.copyOf(aliasGroups);
        rules = rules == null ? List.of() : List.copyOf(rules);
        valueFormats = valueFormats == null ? Map.of() : Map.copyOf(valueFormats);
    }

    public ResolvedMapping resolve(String metricName, Map<String, String> attributes) {
        Map<String, String> attrs = attributes == null ? Map.of() : attributes;
        String stripped = strip(metricName);
        for (MappingRule rule : rules) {
            if (rule.whenAttr() != null) {
                String explicit = attrs.get(rule.whenAttr());
                if (explicit != null && !explicit.isBlank() && rule.useAttrValue()) {
                    return new ResolvedMapping(explicit.trim(), null, rule.fixedTags());
                }
                continue;
            }
            if (!nameMatches(rule, metricName, stripped)) {
                continue;
            }
            if (!rule.onAttr().isEmpty()) {
                for (Map.Entry<String, Map<String, String>> entry : rule.onAttr().entrySet()) {
                    String actual = attrs.get(entry.getKey());
                    if (actual == null) {
                        continue;
                    }
                    String metricId = entry.getValue().get(actual);
                    if (metricId != null) {
                        return new ResolvedMapping(metricId, rule.renameCanonicalTo(), rule.fixedTags());
                    }
                }
                continue;
            }
            return new ResolvedMapping(rule.metricId(), rule.renameCanonicalTo(), rule.fixedTags());
        }
        return ResolvedMapping.unmapped();
    }

    public String strip(String metricName) {
        if (metricName == null) {
            return "";
        }
        String current = metricName;
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String prefix : stripPrefixes) {
                if (prefix != null && !prefix.isEmpty() && current.startsWith(prefix)) {
                    current = current.substring(prefix.length());
                    changed = true;
                }
            }
        }
        return current;
    }

    private static boolean nameMatches(MappingRule rule, String raw, String stripped) {
        return matchesOne(rule, raw) || (!raw.equals(stripped) && matchesOne(rule, stripped));
    }

    private static boolean matchesOne(MappingRule rule, String name) {
        if (name == null) {
            return false;
        }
        String mode = rule.match() == null ? "exact" : rule.match();
        return switch (mode) {
            case "exact" -> name.equals(rule.sourceName());
            case "substring", "substring_any" -> substringMatch(rule, name);
            case "regex" -> rule.regex() != null && rule.regex().matcher(name).find();
            default -> false;
        };
    }

    private static boolean substringMatch(MappingRule rule, String name) {
        String folded = name.toLowerCase(Locale.ROOT);
        List<String> needles = new ArrayList<>();
        if (rule.variants() != null) {
            needles.addAll(rule.variants());
        }
        if (needles.isEmpty() && rule.sourceName() != null) {
            needles.add(rule.sourceName());
        }
        for (String needle : needles) {
            if (needle != null && !needle.isBlank() && folded.contains(needle.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** Profile aliases first; callers still fall back to the catalog built-in table. */
    public Map<String, String> aliasTargets() {
        Map<String, String> targets = new LinkedHashMap<>();
        aliasGroups.forEach((logical, sources) -> {
            if (sources == null) {
                return;
            }
            for (String source : sources) {
                targets.put(source, logical);
            }
        });
        return Map.copyOf(targets);
    }
}
