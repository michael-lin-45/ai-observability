package com.observability.metrics.catalog;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * One match rule. {@code whenAttr} is the explicit-id rule. {@code onAttr} disambiguates
 * one source name into several metric ids. {@code fixedTags} is how a counter is written
 * onto an existing series (for example {@code result=error}) without occupying another id.
 */
public record MappingRule(
        int index,
        String whenAttr,
        boolean useAttrValue,
        String sourceName,
        String match,
        List<String> variants,
        Pattern regex,
        String metricId,
        String renameCanonicalTo,
        Map<String, Map<String, String>> onAttr,
        Map<String, String> fixedTags) {

    public MappingRule {
        variants = variants == null ? List.of() : List.copyOf(variants);
        onAttr = onAttr == null ? Map.of() : Map.copyOf(onAttr);
        fixedTags = fixedTags == null ? Map.of() : Map.copyOf(fixedTags);
    }
}
