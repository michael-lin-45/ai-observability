package com.observability.ingest;

import com.observability.dto.OtlpMetricPayload;
import com.observability.security.IngestServicePrincipal;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Deployment-owned sources. Each app/release pair shares one registration; a new authorization requires a new registration ID. */
@Component
public final class DifyNativeAdmission {
    private final SystemResolver resolver;
    private final String system;
    private final String registration;
    private final Set<DifySourceDomain> domains;
    private final String service;
    private final String workflowOperation;
    private final String workflowScope;
    private final DifyNativeManifest manifest;

    /** One immutable read authorization within a query. */
    public interface ManifestAccess {
        boolean allowsDomain(DifySourceDomain domain);
        boolean allowsPublication(DifySourceDomain domain, String version, String graphId, boolean write);
        boolean allowsGraph(String version, String graphId, boolean write);
    }

    public static final Set<String> ROOT_FIELDS = Set.of("dify.tenant_id", "dify.app_id", "dify.workflow_id");
    private static final Set<String> NODE_FIELDS = Set.of("node.id", "node.execution_id", "node.type");

    public DifyNativeAdmission(SystemResolver resolver, String config) {
        this(resolver, config, "");
    }

    @Autowired
    public DifyNativeAdmission(SystemResolver resolver, @Value("${obs.dify.native-source:}") String config,
                               @Value("${obs.dify.native-manifest:}") String manifestPath) {
        this(resolver, config, manifestPath, Clock.systemUTC(), System::nanoTime);
    }

    DifyNativeAdmission(SystemResolver resolver, String config, String manifestPath, Clock clock, LongSupplier ticker) {
        this.resolver = resolver;
        boolean manifestConfigured = !manifestPath.isEmpty();
        if (config.isEmpty()) {
            if (manifestConfigured) throw new IllegalStateException("DIFY_NATIVE_MANIFEST_REQUIRES_SOURCE");
            system = null;
            registration = null;
            domains = Set.of();
            service = null;
            workflowOperation = null;
            workflowScope = null;
            manifest = null;
            return;
        }
        var fields = config.split(",", -1);
        if (fields.length != 8 || !fields[0].matches("[A-Za-z0-9_.-]{1,64}")
                || !fields[4].matches("[A-Za-z0-9_.-]{1,64}")
                || !fields[5].matches("[A-Za-z0-9_.-]{1,64}")
                || !fields[6].matches("[A-Za-z0-9_./:-]{1,128}")
                || !fields[7].matches("[A-Za-z0-9_./:-]{1,128}")) {
            throw new IllegalStateException("INVALID_DIFY_NATIVE_SOURCE");
        }
        var allowed = new HashSet<DifySourceDomain>();
        if (manifestConfigured && "-".equals(fields[2]) && "-".equals(fields[3])) {
            if (!new DifySourceDomain(fields[1], fields[1], fields[1]).valid()) {
                throw new IllegalStateException("INVALID_DIFY_NATIVE_SOURCE");
            }
        } else {
            var apps = fields[2].split("\\+", -1);
            var releases = fields[3].split("\\+", -1);
            if ((apps.length != 1 && apps.length != releases.length) || releases.length > 32) {
                throw new IllegalStateException("INVALID_DIFY_NATIVE_SOURCE");
            }
            for (int i = 0; i < releases.length; i++) {
                var candidate = new DifySourceDomain(fields[1], apps[apps.length == 1 ? 0 : i], releases[i]);
                if (!candidate.valid() || !allowed.add(candidate)) {
                    throw new IllegalStateException("INVALID_DIFY_NATIVE_SOURCE");
                }
            }
        }
        if ("-".equals(fields[6]) != "-".equals(fields[7])) {
            throw new IllegalStateException("INVALID_DIFY_NATIVE_SOURCE");
        }
        system = fields[0];
        registration = fields[4];
        domains = Set.copyOf(allowed);
        service = fields[5];
        workflowOperation = "-".equals(fields[6]) ? null : fields[6];
        workflowScope = "-".equals(fields[7]) ? null : fields[7];
        manifest = manifestConfigured ? new DifyNativeManifest(
                Path.of(manifestPath), system, fields[1], registration, clock, ticker) : null;
    }

    public String system() { return system == null ? "" : system; }

    public boolean allowsGraphSource(String systemKey, DifySourceDomain candidate) {
        return manifest == null && configuredFor(systemKey) && domains.contains(candidate)
                && system.equals(resolver.resolveProducer("df-agent").systemKey());
    }

    public boolean usesStructuralRoot() { return workflowOperation == null; }

    public boolean allowsDomain(DifySourceDomain domain) {
        return manifest == null ? domains.contains(domain) : manifest.snapshot().allowsDomain(domain);
    }

    public boolean manifestManaged(String systemKey) {
        return manifest != null && configuredFor(systemKey);
    }

    public ManifestAccess manifestAccess(String systemKey) {
        if (!manifestManaged(systemKey)) return null;
        return registered() ? manifest.snapshot() : DifyNativeManifest.CLOSED;
    }

    public boolean allowsGraphSource(String systemKey, DifySourceDomain source, String version, String graphId,
                                     boolean write) {
        ManifestAccess access = manifestAccess(systemKey);
        return access == null ? allowsGraphSource(systemKey, source)
                : access.allowsPublication(source, version, graphId, write);
    }

    public boolean workflowOperation(String name) {
        return workflowOperation != null && workflowOperation.equals(name);
    }

    public boolean workflowRole(String name, OtlpMetricPayload.Scope scope) {
        return workflowOperation(name) && scope != null && workflowScope.equals(scope.getName());
    }

    public boolean nativePrincipal(IngestServicePrincipal actor) {
        return system != null && actor != null && "df-native".equals(actor.writer())
                && actor.allowedSystems().equals(Set.of(system));
    }

    public boolean resourceAllowed(IngestServicePrincipal actor, String serviceName, String claimedProducer) {
        return nativePrincipal(actor) && service != null && service.equals(serviceName)
                && (claimedProducer == null || "df-native".equals(claimedProducer))
                && current(system, registration) && (manifest == null || manifest.snapshot().hasWritable());
    }

    public boolean configuredResource(String systemKey, String serviceName) {
        return configuredFor(systemKey) && service.equals(serviceName);
    }

    public boolean configuredFor(String systemKey) {
        return system != null && system.equals(systemKey);
    }

    public java.util.Optional<String> currentRegistration() {
        return current(system, registration) ? java.util.Optional.of(registration) : java.util.Optional.empty();
    }

    public boolean current(String systemKey, String savedRegistration) {
        return registration != null && system.equals(systemKey) && registration.equals(savedRegistration)
                && registered() && (manifest == null || !manifest.snapshot().publications().isEmpty());
    }

    private boolean registered() {
        return system.equals(resolver.resolveResource(service, java.util.Map.of()).systemKey())
                && system.equals(resolver.resolveProducer("df-native").systemKey())
                && system.equals(resolver.resolveProducer("df-agent").systemKey());
    }

    public boolean hasNativeCredential() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof IngestServicePrincipal actor && nativePrincipal(actor);
    }

    public boolean retainAttribute(String key) {
        return key != null && (ROOT_FIELDS.contains(key) || NODE_FIELDS.contains(key)
                || "http.status_code".equals(key) || "http.response.status_code".equals(key));
    }

    public String registrationFor(String systemKey, String serviceName) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !configuredFor(systemKey)
                || !(auth.getPrincipal() instanceof IngestServicePrincipal actor)
                || !resourceAllowed(actor, serviceName, null)) return null;
        return registration;
    }

    public boolean validIdentityFields(List<OtlpMetricPayload.Attribute> attributes) {
        Set<String> seen = new HashSet<>();
        if (attributes != null) for (var attribute : attributes) {
            if (attribute != null && attribute.getKey() != null && (ROOT_FIELDS.contains(attribute.getKey()) || NODE_FIELDS.contains(attribute.getKey()))
                    && (attribute.getValue() == null || !attribute.getValue().hasExactStringValue()
                        || !seen.add(attribute.getKey()))) return false;
        }
        return true;
    }
}
