package com.observability.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.DifyNativeAdmission;
import com.observability.ingest.DifySourceDomain;
import com.observability.ingest.GraphIdentitySafety;
import com.observability.ingest.GraphRunBindingRepository;
import com.observability.ingest.GraphRunExecutionRepository;
import com.observability.model.SpanEntity;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Resolves only after complete Trace authorization. This service never writes telemetry. */
@Service
public class DifyNativeRunResolver {
    private static final int MAX_CANDIDATES = 256;
    private static final int MAX_SPANS = 4096;
    private final DifyNativeAdmission admission;
    private final GraphRunBindingRepository bindings;
    private final GraphRunExecutionRepository executions;
    private final ObjectMapper mapper;

    public DifyNativeRunResolver(DifyNativeAdmission admission, GraphRunBindingRepository bindings,
                                 GraphRunExecutionRepository executions, ObjectMapper mapper) {
        this.admission = admission;
        this.bindings = bindings;
        this.executions = executions;
        this.mapper = mapper;
    }

    record Node(String id, String type, String executionId) {}

    record Link(com.observability.ingest.GraphRunBinding binding,
                List<com.observability.ingest.GraphRunExecution> rows, String workflowSpanId,
                Map<String, Node> nodes) {
        String system() { return binding.getSystemKey(); }
        String run() { return binding.getRunId(); }
    }

    record ListScope(String system, String registration) {}

    Optional<ListScope> listScope(List<String> readable) {
        String system = admission.system();
        if (!readable.contains(system)) return Optional.empty();
        return admission.currentRegistration().map(registration -> new ListScope(system, registration));
    }

    boolean nativeTrace(List<SpanEntity> spans) {
        return spans.stream().anyMatch(s -> s.getDifyNativeRegistration() != null
                || admission.manifestManaged(s.getSystemKey())
                || admission.configuredResource(s.getSystemKey(), s.getServiceName()));
    }

    boolean manifestManaged(String systemKey) {
        return admission.manifestManaged(systemKey);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Link> resolve(String traceId, List<SpanEntity> spans) {
        if (spans.isEmpty() || spans.size() > MAX_SPANS || traceId == null) return Optional.empty();
        SpanEntity first = spans.get(0);
        String system = first.getSystemKey();
        String registration = first.getDifyNativeRegistration();
        if (!admission.current(system, registration)) return Optional.empty();
        var manifest = admission.manifestAccess(system);
        DifySourceDomain domain = null;

        var byId = new HashMap<String, SpanEntity>();
        String workflowRoot = null;
        var terminalKeys = new HashMap<String, String>();
        var allKeys = new HashMap<String, String>();
        var iterationKeys = new HashSet<String>();
        var nodes = new HashMap<String, Node>();
        for (var span : spans) {
            if (!traceId.equals(span.getTraceId()) || !system.equals(span.getSystemKey())
                    || !registration.equals(span.getDifyNativeRegistration())
                    || !spanId(span.getSpanId()) || byId.putIfAbsent(span.getSpanId(), span) != null) {
                return Optional.empty();
            }
            JsonNode attrs = attrs(span);
            if (attrs == null) return Optional.empty();
            boolean hasWorkflow = DifyNativeAdmission.ROOT_FIELDS.stream().anyMatch(attrs::has);
            if (hasWorkflow) {
                DifySourceDomain candidateDomain = rootDomain(attrs);
                if (!(manifest == null ? admission.allowsDomain(candidateDomain) : manifest.allowsDomain(candidateDomain))
                        || (domain != null && !domain.equals(candidateDomain))) return Optional.empty();
                domain = candidateDomain;
                if (admission.workflowOperation(span.getOperationName())) {
                    if (workflowRoot != null) return Optional.empty();
                    workflowRoot = span.getSpanId();
                }
            }
            boolean hasExecution = attrs.has("node.execution_id") || attrs.has("node.id") || attrs.has("node.type");
            if (!hasExecution) continue;
            String key = text(attrs, "node.execution_id");
            String node = text(attrs, "node.id");
            String type = text(attrs, "node.type");
            if (!identifier(key) || !identifier(node) || !identifier(type)) return Optional.empty();
            String previous = allKeys.putIfAbsent(key, node);
            if (previous != null && !node.equals(previous)) return Optional.empty();
            if ("iteration-start".equals(type)) {
                if (terminalKeys.containsKey(key)) return Optional.empty();
                iterationKeys.add(key);
            } else {
                if (iterationKeys.contains(key)) return Optional.empty();
                terminalKeys.put(key, node);
            }
            nodes.put(span.getSpanId(), new Node(node, type, key));
        }
        if (terminalKeys.isEmpty() || !connected(spans, byId)) return Optional.empty();
        var nodeSpans = nodes.keySet().stream().map(byId::get).toList();
        var parents = nodeSpans.stream().map(SpanEntity::getParentSpanId).distinct().toList();
        if (domain == null || parents.size() != 1) return Optional.empty();
        SpanEntity workflow = byId.get(parents.get(0));
        if (workflow == null || nodes.containsKey(workflow.getSpanId()) || !"INTERNAL".equals(workflow.getKind())
                || nodeSpans.stream().anyMatch(node -> !"INTERNAL".equals(node.getKind()))) return Optional.empty();
        JsonNode rootAttributes = attrs(workflow);
        if (rootAttributes == null || !domain.equals(rootDomain(rootAttributes))) return Optional.empty();
        if (admission.usesStructuralRoot()) {
            // A generic wrapper can carry the same domain. Require the native runner's
            // direct CONSUMER/PRODUCER ancestry and all exact child executions.
            SpanEntity consumer = byId.get(workflow.getParentSpanId());
            SpanEntity producer = consumer == null ? null : byId.get(consumer.getParentSpanId());
            if (consumer == null || !"CONSUMER".equals(consumer.getKind())
                    || producer == null || !"PRODUCER".equals(producer.getKind())) return Optional.empty();
        } else if (!workflow.getSpanId().equals(workflowRoot)) {
            return Optional.empty();
        }

        // A terminal key must occur in every eligible run. Query all versions by that exact key.
        String anchor = terminalKeys.keySet().stream().min(String::compareTo).orElseThrow();
        var candidates = bindings.candidates(system, domain.tenant(), domain.app(), domain.release(),
                anchor, PageRequest.of(0, MAX_CANDIDATES + 1));
        if (candidates.size() > MAX_CANDIDATES) return Optional.empty();
        Link answer = null;
        for (var candidate : candidates) {
            if (!system.equals(candidate.getSystemKey()) || !domain.equals(candidate.sourceDomain())
                    || !identifier(candidate.getDifyWorkflowVersion())
                    || !identifier(candidate.getRunId()) || candidate.getFinishedAt() == null
                    || candidate.getSourceStatus() == null) continue;
            var rows = executions.findBySystemKeyAndRunIdOrderByStepIndexAsc(system, candidate.getRunId());
            if (rows.size() != terminalKeys.size()) continue;
            Map<String, String> stored = new HashMap<>();
            boolean consistent = true;
            for (var row : rows) {
                String key = row.getExecutionId();
                if (!system.equals(row.getSystemKey()) || !candidate.getRunId().equals(row.getRunId())
                        || !Objects.equals(terminalKeys.get(key), row.getNodeId()) || row.getNodeId() == null
                        || stored.putIfAbsent(key, row.getNodeId()) != null) {
                    consistent = false;
                    break;
                }
            }
            if (!consistent || !stored.keySet().containsAll(terminalKeys.keySet())) continue;
            if (answer != null) return Optional.empty();
            answer = new Link(candidate, List.copyOf(rows), workflow.getSpanId(), Map.copyOf(nodes));
        }
        if (answer != null && manifest != null && !manifest.allowsPublication(domain,
                answer.binding().getDifyWorkflowVersion(), answer.binding().getGraphId(), false)) return Optional.empty();
        return Optional.ofNullable(answer);
    }

    private JsonNode attrs(SpanEntity span) {
        try {
            var tree = mapper.reader().with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .readTree(span.getAttributes());
            return tree.isObject() ? tree : null;
        } catch (Exception invalid) {
            return null;
        }
    }

    private static DifySourceDomain rootDomain(JsonNode attrs) {
        return new DifySourceDomain(text(attrs, "dify.tenant_id"), text(attrs, "dify.app_id"),
                text(attrs, "dify.workflow_id"));
    }

    private static String text(JsonNode attrs, String key) {
        var node = attrs.get(key);
        return node != null && node.isTextual() ? node.textValue() : null;
    }

    private static boolean identifier(String value) {
        return value != null && !value.isBlank() && value.length() <= 128
                && !GraphIdentitySafety.isUnsafeIdentifier(value);
    }

    private static boolean spanId(String value) {
        return value != null && value.matches("[0-9a-f]{16}") && !value.equals("0000000000000000");
    }

    private static boolean connected(List<SpanEntity> spans, Map<String, SpanEntity> byId) {
        var roots = spans.stream().filter(s -> s.getParentSpanId() == null || s.getParentSpanId().isEmpty()
                || "0000000000000000".equals(s.getParentSpanId())).toList();
        if (roots.size() != 1) return false;
        Set<String> connected = new HashSet<>(Set.of(roots.get(0).getSpanId()));
        for (var span : spans) {
            Set<String> path = new HashSet<>();
            var cursor = span;
            while (!connected.contains(cursor.getSpanId())) {
                if (!path.add(cursor.getSpanId())) return false;
                cursor = byId.get(cursor.getParentSpanId());
                if (cursor == null) return false;
            }
            connected.addAll(path);
        }
        return true;
    }
}
