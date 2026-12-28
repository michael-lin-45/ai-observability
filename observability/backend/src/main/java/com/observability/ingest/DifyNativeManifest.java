package com.observability.ingest;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Reads a deployment-owned publication ledger into a bounded, immutable authorization snapshot. */
final class DifyNativeManifest {
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_PUBLICATIONS = 1024;
    private static final long MAX_VALIDITY_SECONDS = 600;
    private static final long REFRESH_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final String VERSION = "(?:[A-Za-z0-9][A-Za-z0-9_.-]{0,63}"
            + "|[0-9]{4}-[0-9]{2}-[0-9]{2}[ T][0-9]{2}:[0-9]{2}:[0-9]{2}"
            + "(?:[.][0-9]{1,9})?(?:Z|[+-][0-9]{2}:[0-9]{2})?)";
    private static final Set<String> ROOT_FIELDS = Set.of(
            "schema", "system", "tenant", "registration", "generatedAt", "expiresAt", "publications");
    private static final Set<String> PUBLICATION_FIELDS = Set.of("app", "release", "version", "graphId", "writable");
    private static final Set<AclEntryPermission> EDIT_PERMISSIONS = Set.of(
            AclEntryPermission.WRITE_DATA, AclEntryPermission.APPEND_DATA, AclEntryPermission.WRITE_NAMED_ATTRS,
            AclEntryPermission.WRITE_ATTRIBUTES, AclEntryPermission.DELETE, AclEntryPermission.DELETE_CHILD,
            AclEntryPermission.WRITE_ACL, AclEntryPermission.WRITE_OWNER);
    private static final ObjectReader READER = new ObjectMapper().reader()
            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    record Publication(String version, String graphId, boolean writable) {}

    record Snapshot(long generatedAt, long expiresAt, Map<DifySourceDomain, Publication> publications,
                    Map<String, Publication> graphs) implements DifyNativeAdmission.ManifestAccess {
        @Override public boolean allowsDomain(DifySourceDomain domain) {
            return domain != null && publications.containsKey(domain);
        }

        @Override public boolean allowsPublication(DifySourceDomain domain, String version, String graphId, boolean write) {
            Publication entry = domain == null ? null : publications.get(domain);
            return matches(entry, version, graphId, write);
        }

        @Override public boolean allowsGraph(String version, String graphId, boolean write) {
            return graphId != null && matches(graphs.get(graphId), version, graphId, write);
        }

        boolean hasWritable() { return graphs.values().stream().anyMatch(Publication::writable); }

        private static boolean matches(Publication entry, String version, String graphId, boolean write) {
            return entry != null && entry.version().equals(version) && entry.graphId().equals(graphId)
                    && (!write || entry.writable());
        }
    }

    static final Snapshot CLOSED = new Snapshot(0, 0, Map.of(), Map.of());
    private record Cache(long checkedAt, Snapshot current, Snapshot highest) {}

    private final Path path;
    private final String system;
    private final String tenant;
    private final String registration;
    private final Clock clock;
    private final LongSupplier ticker;
    private final AtomicLong latestEpochSecond = new AtomicLong();
    private volatile Cache cache;

    DifyNativeManifest(Path path, String system, String tenant, String registration, Clock clock, LongSupplier ticker) {
        if (!path.isAbsolute() || !path.equals(path.normalize()) || path.getParent() == null) {
            throw new IllegalStateException("INVALID_DIFY_NATIVE_MANIFEST_PATH");
        }
        this.path = path;
        this.system = system;
        this.tenant = tenant;
        this.registration = registration;
        this.clock = clock;
        this.ticker = ticker;
    }

    Snapshot snapshot() {
        long tick = ticker.getAsLong();
        Cache observed = cache;
        if (observed == null || tick - observed.checkedAt() >= REFRESH_NANOS) {
            observed = refresh();
        }
        long now = currentEpochSecond();
        Snapshot current = observed.current();
        return current.generatedAt() <= now && now < current.expiresAt() ? current : CLOSED;
    }

    private long currentEpochSecond() {
        return latestEpochSecond.accumulateAndGet(clock.instant().getEpochSecond(), Math::max);
    }

    private synchronized Cache refresh() {
        long tick = ticker.getAsLong();
        Cache previous = cache;
        if (previous != null && tick - previous.checkedAt() < REFRESH_NANOS) return previous;
        Snapshot highest = previous == null ? CLOSED : previous.highest();
        Snapshot current = CLOSED;
        try {
            Snapshot loaded = parse(readTrustedFile(), currentEpochSecond());
            if (loaded.generatedAt() > highest.generatedAt() || loaded.equals(highest)) {
                highest = loaded;
                current = loaded;
            }
        } catch (IOException | RuntimeException unreadable) {
            // Keep the generation barrier even when no publication can be reloaded.
        }
        cache = new Cache(tick, current, highest);
        return cache;
    }

    private byte[] readTrustedFile() throws IOException {
        Path parent = path.getParent();
        if (!parent.toRealPath().equals(parent) || !Files.isDirectory(parent, NOFOLLOW_LINKS)) throw invalid();
        requireSafePermissions(parent);
        BasicFileAttributes before = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        if (!before.isRegularFile() || before.size() < 1 || before.size() > MAX_BYTES) throw invalid();
        requireSafePermissions(path);
        byte[] bytes;
        try (var stream = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            bytes = stream.readNBytes(MAX_BYTES + 1);
        }
        BasicFileAttributes after = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        requireSafePermissions(path);
        if (!after.isRegularFile() || bytes.length != before.size() || before.size() != after.size()
                || !Objects.equals(before.fileKey(), after.fileKey())
                || !before.lastModifiedTime().equals(after.lastModifiedTime())) throw invalid();
        return bytes;
    }

    private static void requireSafePermissions(Path path) throws IOException {
        var posix = Files.getFileAttributeView(path, PosixFileAttributeView.class, NOFOLLOW_LINKS);
        if (posix != null) {
            Set<PosixFilePermission> permissions = posix.readAttributes().permissions();
            if (permissions.contains(PosixFilePermission.GROUP_WRITE)
                    || permissions.contains(PosixFilePermission.OTHERS_WRITE)) throw invalid();
            return;
        }
        var acl = Files.getFileAttributeView(path, AclFileAttributeView.class, NOFOLLOW_LINKS);
        if (acl == null) throw invalid();
        Set<UserPrincipal> trusted = new HashSet<>();
        trusted.add(acl.getOwner());
        for (String name : Set.of("NT AUTHORITY\\SYSTEM", "BUILTIN\\Administrators")) {
            try {
                trusted.add(path.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByName(name));
            } catch (java.nio.file.attribute.UserPrincipalNotFoundException unknown) {
                // An unrecognized principal has no write exemption.
            }
        }
        for (var entry : acl.getAcl()) {
            if (entry.type() == AclEntryType.ALLOW && !entry.flags().contains(AclEntryFlag.INHERIT_ONLY)
                    && !trusted.contains(entry.principal())
                    && entry.permissions().stream().anyMatch(EDIT_PERMISSIONS::contains)) throw invalid();
        }
    }

    private Snapshot parse(byte[] bytes, long now) throws IOException {
        JsonNode root = READER.readTree(bytes);
        requireFields(root, ROOT_FIELDS);
        if (integer(root, "schema") != 1 || !system.equals(text(root, "system"))
                || !tenant.equals(text(root, "tenant")) || !registration.equals(text(root, "registration"))) throw invalid();
        long generatedAt = integer(root, "generatedAt");
        long expiresAt = integer(root, "expiresAt");
        if (generatedAt <= 0 || generatedAt > now || expiresAt <= now
                || expiresAt - generatedAt > MAX_VALIDITY_SECONDS) throw invalid();
        JsonNode entries = root.get("publications");
        if (!entries.isArray() || entries.size() > MAX_PUBLICATIONS) throw invalid();
        Map<DifySourceDomain, Publication> publications = new HashMap<>();
        Map<String, Publication> graphs = new HashMap<>();
        Set<String> writableApps = new HashSet<>();
        for (JsonNode item : entries) {
            requireFields(item, PUBLICATION_FIELDS);
            var domain = new DifySourceDomain(tenant, text(item, "app"), text(item, "release"));
            String version = text(item, "version");
            String graphId = text(item, "graphId");
            if (!domain.valid() || !version.matches(VERSION)
                    || !graphId.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}")
                    || GraphIdentitySafety.isUnsafeIdentifier(version) || GraphIdentitySafety.isUnsafeIdentifier(graphId)
                    || !item.get("writable").isBoolean()) throw invalid();
            boolean writable = item.get("writable").booleanValue();
            var publication = new Publication(version, graphId, writable);
            if (publications.putIfAbsent(domain, publication) != null || graphs.putIfAbsent(graphId, publication) != null
                    || writable && !writableApps.add(domain.app())) throw invalid();
        }
        return new Snapshot(generatedAt, expiresAt, Map.copyOf(publications), Map.copyOf(graphs));
    }

    private static void requireFields(JsonNode node, Set<String> fields) throws IOException {
        if (node == null || !node.isObject() || node.size() != fields.size()) throw invalid();
        for (String field : fields) if (!node.has(field)) throw invalid();
    }

    private static String text(JsonNode node, String field) throws IOException {
        JsonNode value = node.get(field);
        if (!value.isTextual() || value.textValue().isBlank()) throw invalid();
        return value.textValue();
    }

    private static long integer(JsonNode node, String field) throws IOException {
        JsonNode value = node.get(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw invalid();
        return value.longValue();
    }

    private static IOException invalid() { return new IOException("INVALID_DIFY_NATIVE_MANIFEST"); }
}
