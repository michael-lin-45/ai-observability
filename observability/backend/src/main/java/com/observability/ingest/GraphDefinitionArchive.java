package com.observability.ingest;

import java.util.concurrent.ConcurrentHashMap;

/** Full graph.definition bodies that do not fit in the span attribute. */
public final class GraphDefinitionArchive {

    public static final String PREFIX = "ref:graph-definition:";

    private static final ConcurrentHashMap<String, String> BODIES = new ConcurrentHashMap<>();
    private static volatile Sink sink;

    private GraphDefinitionArchive() {
    }

    /** Installed at startup so a restarted process can read the full body back. */
    public static void bind(Sink next) {
        sink = next;
    }

    public static String remember(String definition) {
        String hash = CanonicalJson.sha256Hex(definition);
        BODIES.put(hash, definition);
        return PREFIX + hash;
    }

    public static void persist(String systemKey, String graphId, String definition) {
        if (definition == null || definition.isBlank()) {
            return;
        }
        String hash = CanonicalJson.sha256Hex(definition);
        BODIES.put(hash, definition);
        Sink current = sink;
        if (current == null || systemKey == null || systemKey.isBlank()
                || graphId == null || graphId.isBlank()) {
            return;
        }
        current.save(systemKey, graphId, definition, hash);
    }

    public static String lookup(String referenceOrHash) {
        if (referenceOrHash == null || referenceOrHash.isBlank()) {
            return null;
        }
        String hash = referenceOrHash.startsWith(PREFIX)
                ? referenceOrHash.substring(PREFIX.length())
                : referenceOrHash;
        String cached = BODIES.get(hash);
        if (cached != null) {
            return cached;
        }
        Sink current = sink;
        if (current == null) {
            return null;
        }
        String loaded = current.findByHash(hash);
        if (loaded != null) {
            BODIES.put(hash, loaded);
        }
        return loaded;
    }

    public interface Sink {
        void save(String systemKey, String graphId, String definition, String contentHash);

        String findByHash(String contentHash);
    }
}
