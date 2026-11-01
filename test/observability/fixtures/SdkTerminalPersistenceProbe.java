import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.openjiuwen.service.adapters.common.middleware.redis.JedisPooledRuntimeRedisClient;
import com.openjiuwen.service.app.autoconfigure.A2AAutoConfiguration;
import com.openjiuwen.service.app.controller.a2a.RedisTaskStore;
import com.openjiuwen.service.app.controller.a2a.WriteThrottlingTaskStore;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksResult;
import org.a2aproject.sdk.server.events.*;
import org.a2aproject.sdk.server.tasks.TaskStore;
import org.a2aproject.sdk.spec.*;
import redis.clients.jedis.JedisPooled;

/** Same-version production event pipeline; fixture only rejects one original save and reads Redis. */
public final class SdkTerminalPersistenceProbe {
    private static final String TASK = "p02-original-task";
    private static final String CONTEXT = "p02-original-context";

    private static final class FaultStore implements TaskStore {
        private final TaskStore original;
        private final boolean rejectOnce;
        private final AtomicInteger terminalAttempts = new AtomicInteger();
        FaultStore(TaskStore original, boolean rejectOnce) {
            this.original = original;
            this.rejectOnce = rejectOnce;
        }
        public void save(Task task, boolean overwrite) {
            if (TASK.equals(task.id()) && task.status().state() == TaskState.TASK_STATE_FAILED
                    && terminalAttempts.incrementAndGet() == 1 && rejectOnce) {
                throw new IllegalStateException("P02_INJECTED_TERMINAL_PERSISTENCE_FAILURE");
            }
            original.save(task, overwrite);
        }
        public Task get(String id) { return original.get(id); }
        public void delete(String id) { original.delete(id); }
        public ListTasksResult list(ListTasksParams params) { return original.list(params); }
    }

    private static String digest(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3 || !Set.of("healthy", "reject-terminal").contains(args[1]))
            throw new IllegalArgumentException("P02_PROBE_ARGUMENTS");
        int exit;
        try (JedisPooled jedis = new JedisPooled("127.0.0.1", Integer.parseInt(args[0]))) {
            var redis = new JedisPooledRuntimeRedisClient(jedis);
            RedisTaskStore original = new RedisTaskStore(redis, 3600);
            // Seed only a new, explicit test identity. No terminal is written by the probe.
            Task working = Task.builder().id(TASK).contextId(CONTEXT)
                    .status(new TaskStatus(TaskState.TASK_STATE_WORKING)).build();
            if (original.get(TASK) != null) throw new IllegalStateException("P02_TASK_ALREADY_EXISTS");
            original.save(working, true);
            String before = jedis.get("a2a:task:" + TASK);
            if (before == null) throw new IllegalStateException("P02_ORIGINAL_RAW_TASK_MISSING");
            FaultStore faults = new FaultStore(original, args[1].equals("reject-terminal"));
            WriteThrottlingTaskStore store = new WriteThrottlingTaskStore(faults, 200L);
            MainEventBus bus = new MainEventBus();
            var configuration = new A2AAutoConfiguration();
            QueueManager manager = configuration.a2aQueueManager(store, bus);
            var processor = A2AAutoConfiguration.createEventProcessor(bus, store, (event, task) -> {}, manager);
            EventQueue child = manager.createOrTap(TASK);
            Thread worker = new Thread(processor, "p02-owned-sdk-event-processor");
            worker.setDaemon(true);
            worker.start();
            try {
                child.signalQueuePollerStarted();
                child.enqueueEvent(new TaskStatusUpdateEvent(TASK,
                        new TaskStatus(TaskState.TASK_STATE_FAILED), CONTEXT, Map.of()));
                EventQueueItem delivered = child.dequeueEventItem(5000);
                if (delivered == null) throw new IllegalStateException("P02_NO_DELIVERED_EVENT");
                // The injected error has already returned. Allow the original processor to
                // recover by itself; never re-enqueue or force a terminal from the fixture.
                if (args[1].equals("reject-terminal")) Thread.sleep(1000L);
                RedisTaskStore independent = new RedisTaskStore(redis, 3600);
                Task durable = independent.get(TASK);
                if (durable == null || !TASK.equals(durable.id()) || !CONTEXT.equals(durable.contextId()))
                    throw new IllegalStateException("P02_DURABLE_IDENTITY_CHANGED");
                String after = jedis.get("a2a:task:" + TASK);
                Task cached = store.get(TASK);
                boolean terminalDurable = durable.status().state() == TaskState.TASK_STATE_FAILED;
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("mode", args[1]);
                result.put("taskId", TASK); result.put("contextId", CONTEXT);
                result.put("deliveredEventClass", delivered.getEvent().getClass().getSimpleName());
                result.put("durableState", durable.status().state().name());
                result.put("cachedState", cached.status().state().name());
                result.put("terminalSaveAttempts", faults.terminalAttempts.get());
                result.put("rawBeforeSha256", digest(before)); result.put("rawAfterSha256", digest(after));
                result.put("rawUnchanged", before.equals(after));
                result.put("terminalDurable", terminalDurable);
                result.put("loadedStoreCodeSource", WriteThrottlingTaskStore.class.getProtectionDomain()
                        .getCodeSource().getLocation().toString());
                try (var code = WriteThrottlingTaskStore.class.getResourceAsStream("WriteThrottlingTaskStore.class")) {
                    if (code == null) throw new IllegalStateException("P02_STORE_CLASS_RESOURCE_MISSING");
                    result.put("loadedStoreClassSha256", HexFormat.of().formatHex(
                            MessageDigest.getInstance("SHA-256").digest(code.readAllBytes())));
                }
                result.put("fixtureTerminalWrites", 0); result.put("fixtureReEnqueues", 0);
                result.put("scope", "SDK and Redis component only; no Root business or funds claim");
                result.put("verdict", terminalDurable ? "PASS_TERMINAL_DURABLE" : "FAIL_OPEN_TERMINAL_NOT_DURABLE");
                new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[2]).toFile(), result);
                System.out.println("P02_MODE=" + args[1] + " DURABLE=" + durable.status().state()
                        + " CACHED=" + cached.status().state() + " EVENT=" + result.get("deliveredEventClass"));
                exit = terminalDurable ? 0 : 3;
            } finally {
                worker.interrupt(); worker.join(5000L);
                if (worker.isAlive()) throw new IllegalStateException("P02_OWNED_PROCESSOR_NOT_STOPPED");
            }
        }
        System.exit(exit);
    }
}
