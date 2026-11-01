import java.io.*;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openjiuwen.core.graph.store.Serializer;
import com.openjiuwen.core.session.state.AgentStateCollection;

/** Fail-closed readback oracle tests. No Redis, server, model or production mutation. */
public class NativeBankPendingCaptureReadbackTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String SID = "owned-reader-session";
    static int passed;

    static Map<String, Object> pending() {
        Map<String, Object> operation = new LinkedHashMap<>(Map.of("toolCallId", "call-original",
            "operationId", "op-original", "toolName", "execute_transfer", "attempt", 1));
        Map<String, Object> registry = new LinkedHashMap<>(Map.of("operations", new ArrayList<>(List.of(operation)),
            "claimed", List.of(), "frozen", List.of()));
        Map<String, Object> capture = new LinkedHashMap<>(Map.of("version", "1", "scope", "DEMO",
            "registry", registry, "accumulator", List.of()));
        return new LinkedHashMap<>(Map.of("version", "1", "agentId", "transfer-agent",
            "conversationId", SID, "parentTaskId", "original-task", "toolCallId", "call-original", "capture", capture));
    }

    static Map<String, Object> state(Map<String, Object> pending) {
        AgentStateCollection state = new AgentStateCollection();
        state.updateGlobal(Map.of("bank.businessResult.pendingCapture", pending));
        return state.getState();
    }

    static Map<?, ?> run(byte[] bytes, String sid) throws Exception {
        InputStream oldIn = System.in;
        PrintStream oldOut = System.out;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            System.setIn(new ByteArrayInputStream(bytes));
            System.setOut(new PrintStream(output, true, java.nio.charset.StandardCharsets.UTF_8));
            NativeBankPendingCaptureReadback.main(new String[]{sid});
            return JSON.readValue(output.toByteArray(), Map.class);
        } finally {
            System.setIn(oldIn);
            System.setOut(oldOut);
        }
    }

    static Map<?, ?> run(Object value, String sid) throws Exception {
        return run(Serializer.create("java").dumpsTyped(value).data(), sid);
    }

    static void rejects(Object value, String sid, String reason) throws Exception {
        rejectsBytes(Serializer.create("java").dumpsTyped(value).data(), sid, reason);
    }

    static void rejectsBytes(byte[] value, String sid, String reason) throws Exception {
        try {
            run(value, sid);
            throw new AssertionError("READER_ACCEPTED_INVALID_STATE: " + reason);
        } catch (IllegalStateException expected) {
            if (!expected.getMessage().equals(reason)) throw new AssertionError("wrong controlled rejection", expected);
        }
        passed++;
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        Map<?, ?> valid = run(state(pending()), SID);
        if (!valid.get("parentTaskId").equals("original-task") || !valid.get("toolCallId").equals("call-original"))
            throw new AssertionError("identity lost");
        passed++;
        rejects(state(pending()), "wrong-session", "PENDING_IDENTITY_MISMATCH");
        var wrongAgent = pending(); wrongAgent.put("agentId", "other-agent");
        rejects(state(wrongAgent), SID, "PENDING_IDENTITY_MISMATCH");
        rejects(Map.of("user_arguments", Map.of("pendingCapture", pending())), SID, "PENDING_CAPTURE_ABSENT");
        AgentStateCollection wrongPartition = new AgentStateCollection();
        wrongPartition.update(Map.of("bank.businessResult.pendingCapture", pending()));
        rejects(wrongPartition.getState(), SID, "PENDING_CAPTURE_ABSENT");
        var decided = pending();
        var registry = (Map<String, Object>) ((Map<?, ?>) decided.get("capture")).get("registry");
        ((List<Map<String, Object>>) registry.get("operations")).get(0).put("confirmationDecision", "CONFIRMED");
        rejects(state(decided), SID, "PENDING_ALREADY_DECIDED");
        var none = pending();
        ((Map<String, Object>) ((Map<?, ?>) none.get("capture")).get("registry")).put("operations", List.of());
        rejects(state(none), SID, "PENDING_OPERATION_INVALID");
        var duplicate = pending();
        registry = (Map<String, Object>) ((Map<?, ?>) duplicate.get("capture")).get("registry");
        var operations = (List<Map<String, Object>>) registry.get("operations"); operations.add(operations.get(0));
        rejects(state(duplicate), SID, "PENDING_OPERATION_INVALID");
        var wrongCall = pending(); wrongCall.put("toolCallId", "different-call");
        rejects(state(wrongCall), SID, "PENDING_OPERATION_INVALID");
        var frozen = pending(); ((Map<String, Object>) frozen.get("capture")).put("accumulator", List.of(Map.of("outcome", "COMPLETED")));
        rejects(state(frozen), SID, "PENDING_NOT_UNRESOLVED");
        rejectsBytes(new byte[]{0, 1, 2}, SID, "PENDING_STATE_UNREADABLE");
        if (passed != 11) throw new AssertionError("test count mismatch");
        System.out.println("PASS " + passed + " reader cases; does not prove body count or execution permission");
    }
}
