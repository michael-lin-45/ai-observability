package com.observability.metrics;

import java.util.List;
import java.util.regex.Pattern;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;

/**
 * System ranges that are resolved without an authenticated account.
 *
 * <p>Alert evaluation and AI-insight evidence are machine paths: they aggregate the whole registered
 * estate and have no caller who could narrow them. That range is read from the system directory -
 * never from a request parameter - and is attached to the query explicitly, so no read path has to
 * interpret "no range on the query" as "every system" (ruling R-41, invariant I-14).</p>
 *
 * <p>A missing directory resolves to an empty range, which reads nothing: fail closed like the
 * governed HTTP reads, instead of silently widening to the whole estate.</p>
 */
public final class MetricSystemScopes {

    private static final Pattern SYSTEM_KEY = Pattern.compile(com.observability.ingest.SystemIdentifiers.SYSTEM_PATTERN);

    private MetricSystemScopes() {
    }

    /** The registered systems a machine-level governed read may aggregate over. */
    public static List<String> machineSystemKeys(SystemDirectory directory) {
        if (directory == null) {
            return List.of();
        }
        List<RegisteredSystem> registered = directory.systems();
        if (registered == null) {
            return List.of();
        }
        return registered.stream()
                .map(RegisteredSystem::systemKey)
                .filter(key -> key != null && SYSTEM_KEY.matcher(key).matches())
                .sorted()
                .toList();
    }
}
