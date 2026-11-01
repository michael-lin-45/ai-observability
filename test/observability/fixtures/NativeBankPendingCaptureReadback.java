import java.util.*;
import com.openjiuwen.core.graph.store.Serializer;
import com.openjiuwen.core.session.state.AgentStateCollection;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Read only the server-owned Core pending state; never walk user maps for a fallback. */
public class NativeBankPendingCaptureReadback {
    static boolean nonblank(Object value) { return value instanceof String text && !text.isBlank(); }
    static boolean empty(Object value) { return value instanceof List<?> values && values.isEmpty(); }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || args[0].isBlank()) throw new IllegalStateException("PENDING_IDENTITY_MISMATCH");
        Object decoded;
        try {
            decoded = Serializer.create("java").loadsTyped(new Serializer.TypedBytes("java", System.in.readAllBytes()));
        } catch (RuntimeException error) {
            throw new IllegalStateException("PENDING_STATE_UNREADABLE");
        }
        if (!(decoded instanceof Map<?, ?> state)) throw new IllegalStateException("PENDING_STATE_UNREADABLE");
        AgentStateCollection collection = new AgentStateCollection();
        collection.setState((Map<String, Object>) state);
        if (!(collection.getGlobal("bank.businessResult.pendingCapture") instanceof Map<?, ?> pending))
            throw new IllegalStateException("PENDING_CAPTURE_ABSENT");
        if (!args[0].equals(pending.get("conversationId")) || !"transfer-agent".equals(pending.get("agentId"))
                || !nonblank(pending.get("parentTaskId")) || !nonblank(pending.get("toolCallId")))
            throw new IllegalStateException("PENDING_IDENTITY_MISMATCH");
        if (!"1".equals(pending.get("version")) || !(pending.get("capture") instanceof Map<?, ?> capture)
                || !"1".equals(capture.get("version")) || !"DEMO".equals(capture.get("scope"))
                || !(capture.get("registry") instanceof Map<?, ?> registry))
            throw new IllegalStateException("CAPTURE_SHAPE_INVALID");
        if (!(registry.get("operations") instanceof List<?> operations) || operations.size() != 1
                || !(operations.get(0) instanceof Map<?, ?> operation)
                || !"execute_transfer".equals(operation.get("toolName"))
                || !pending.get("toolCallId").equals(operation.get("toolCallId"))
                || !nonblank(operation.get("operationId"))
                || !(operation.get("attempt") instanceof Integer attempt) || attempt < 1)
            throw new IllegalStateException("PENDING_OPERATION_INVALID");
        if (operation.containsKey("confirmationDecision")) throw new IllegalStateException("PENDING_ALREADY_DECIDED");
        if (!empty(registry.get("claimed")) || !empty(registry.get("frozen")) || !empty(capture.get("accumulator")))
            throw new IllegalStateException("PENDING_NOT_UNRESOLVED");
        Map<String, Object> result = new LinkedHashMap<>();
        for (String name : List.of("version", "agentId", "conversationId", "parentTaskId", "toolCallId"))
            result.put(name, pending.get(name));
        Map<String, Object> identity = new LinkedHashMap<>();
        for (String name : List.of("operationId", "toolCallId", "toolName", "attempt")) identity.put(name, operation.get(name));
        result.put("operations", List.of(identity));
        result.put("claimed", List.of()); result.put("frozen", List.of()); result.put("accumulator", List.of());
        System.out.println(new ObjectMapper().writeValueAsString(result));
    }
}
