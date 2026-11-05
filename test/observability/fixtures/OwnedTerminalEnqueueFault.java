package com.openjiuwen.service.app.controller.a2a;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.a2aproject.sdk.jsonrpc.common.json.JsonUtil;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.events.EventQueue;
import org.a2aproject.sdk.server.events.EventQueueClosedException;
import org.a2aproject.sdk.server.events.EventQueueItem;
import org.a2aproject.sdk.server.requesthandlers.DefaultRequestHandler;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.springframework.beans.factory.config.BeanPostProcessor;

/** 149 test-only fault/observation. No Task/journal/permit/lease writer is exposed here. */
public final class OwnedTerminalEnqueueFault {
    private static State state;
    private OwnedTerminalEnqueueFault() {}

    public static synchronized BeanPostProcessor create(Map<String,Object> config) {
        if (state != null || !"root".equals(config.get("role"))
                || !(config.get("sdkEnqueueFault") instanceof String mode)
                || !List.of("before", "after", "healthy").contains(mode)
                || !(config.get("sdkEnqueueFaultSid") instanceof String sid) || sid.isBlank()) {
            throw new IllegalArgumentException("OWNED_ENQUEUE_CONFIG");
        }
        state = new State(mode, sid, Path.of((String)config.get("workspace")));
        return state;
    }

    public static synchronized void arm(String sid, String task) {
        if (state == null || !state.installed || state.task != null || !state.sid.equals(sid)
                || task == null || task.isBlank()) throw new IllegalArgumentException("OWNED_ENQUEUE_ARM");
        Task original = state.raw.get(task);
        if (original == null || !sid.equals(original.contextId()) || original.status() == null
                || original.status().state() != TaskState.TASK_STATE_INPUT_REQUIRED) {
            throw new IllegalStateException("OWNED_ENQUEUE_ORIGINAL_WAIT_REQUIRED");
        }
        state.task = task;
        state.append("ARM", null, null, false);
    }

    public static synchronized Map<String,Object> snapshot() {
        if (state == null || !state.installed) throw new IllegalStateException("OWNED_ENQUEUE_NOT_INSTALLED");
        return Map.of("installed", true, "mode", state.mode, "sid", state.sid,
                "originalExecutorClass", state.owner.getClass().getName(),
                "sdkExecutorClass", state.wrapper.getClass().getName());
    }

    private static final class State implements BeanPostProcessor {
        final String mode, sid;
        final Path workspace;
        final AtomicBoolean fired = new AtomicBoolean();
        volatile String task;
        volatile boolean installed;
        A2AAgentExecutor owner;
        ObservedExecutor wrapper;
        TerminalDeliveryJournal journal;
        RedisTaskStore raw;
        State(String mode, String sid, Path workspace) {
            this.mode = mode; this.sid = sid; this.workspace = workspace;
        }
        @Override public Object postProcessAfterInitialization(Object bean, String name) {
            if (!(bean instanceof TerminalDeliveryRequestHandler handler)) return bean;
            try {
                if (installed) throw new IllegalStateException("OWNED_ENQUEUE_DUPLICATE_HANDLER");
                Field delegate = TerminalDeliveryRequestHandler.class.getDeclaredField("delegate");
                delegate.setAccessible(true);
                Object sdk = delegate.get(handler);
                if (!(sdk instanceof DefaultRequestHandler)) throw new IllegalStateException("OWNED_ENQUEUE_SDK_HANDLER");
                Field executor = DefaultRequestHandler.class.getDeclaredField("agentExecutor");
                executor.setAccessible(true);
                if (!(executor.get(sdk) instanceof A2AAgentExecutor actual)) throw new IllegalStateException("OWNED_ENQUEUE_EXECUTOR_TYPE");
                owner = actual;
                TerminalDeliveryPipeline pipeline = handler.sourceStore().pipeline();
                if (pipeline == null || pipeline.profile() != TerminalDeliveryPipeline.Profile.ROOT)
                    throw new IllegalStateException("OWNED_ENQUEUE_ROOT_PIPELINE");
                journal = pipeline.journal();
                Field original = TerminalDeliveryPipeline.class.getDeclaredField("original");
                original.setAccessible(true);
                raw = (RedisTaskStore)original.get(pipeline);
                wrapper = new ObservedExecutor(actual, this);
                executor.set(sdk, wrapper);
                installed = true;
                append("INSTALLED", null, null, false);
                return bean;
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("OWNED_ENQUEUE_SDK_LAYOUT", failure);
            }
        }

        synchronized void append(String phase, TerminalDeliveryQueueItem item, RequestContext context,
                                 boolean forwarded) {
            try {
                var row = new LinkedHashMap<String,Object>();
                row.put("phase", phase); row.put("pid", ProcessHandle.current().pid());
                row.put("mode", mode); row.put("sid", sid); row.put("task", task);
                row.put("forwarded", forwarded); row.put("atUtc", Instant.now().toString());
                if (item != null) {
                    var h = item.handle(); var b = h.binding(); var c = item.claim().orElseThrow();
                    var current = journal.readCurrent(h);
                    row.put("itemClass", item.getClass().getName());
                    row.put("binding", List.of(b.systemKey(),b.agentId(),b.taskId(),b.contextId(),
                            b.conversationId(),b.inputId(),b.sourceOwner()));
                    row.put("generation", h.generation()); row.put("source", h.sourceDigest());
                    row.put("claimWorker", c.worker()); row.put("claimFence", c.fence());
                    row.put("event", item.eventJson()); row.put("readStatus", current.status().name());
                    if (current.value().isPresent()) {
                        var entry = current.value().get();
                        row.put("journalState", entry.state()); row.put("fingerprint", entry.fingerprint());
                        row.put("journalEvent", entry.eventJson());
                    }
                    Task actual = raw.get(task);
                    row.put("sdkTask", actual == null ? null : JsonUtil.OBJECT_MAPPER.toJson(actual));
                    row.put("contextTask", context.getTaskId()); row.put("contextId", context.getContextId());
                }
                Files.writeString(workspace.resolve("sdk-enqueue-fault.jsonl"),
                        JsonUtil.OBJECT_MAPPER.toJson(row)+"\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (Exception failure) {
                throw new IllegalStateException("OWNED_ENQUEUE_OBSERVATION", failure);
            }
        }
    }

    private static final class ObservedExecutor implements AgentExecutor {
        final AgentExecutor delegate;
        final State state;
        ObservedExecutor(AgentExecutor delegate, State state) {this.delegate=delegate;this.state=state;}
        @Override public void execute(RequestContext context, AgentEmitter emitter) throws A2AError {
            try {
                EventQueue queue = A2AAgentExecutor.emitterEventQueue(emitter).orElseThrow();
                delegate.execute(context, new AgentEmitter(context, new ObservedQueue(queue, context, state)));
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("OWNED_ENQUEUE_EMITTER_LAYOUT", failure);
            }
        }
        @Override public void cancel(RequestContext context, AgentEmitter emitter) throws A2AError {
            delegate.cancel(context, emitter);
        }
    }

    private static final class ObservedQueue extends EventQueue {
        final EventQueue delegate;
        // The production drain inspector reads this field. Keep the actual SDK MainQueue.
        final EventQueue parent;
        final RequestContext context;
        final State state;
        ObservedQueue(EventQueue delegate, RequestContext context, State state) throws ReflectiveOperationException {
            super(delegate); this.delegate=delegate;this.context=context;this.state=state;
            if (delegate.getClass().getName().equals("org.a2aproject.sdk.server.events.MainQueue")) parent=delegate;
            else {
                Field field=delegate.getClass().getDeclaredField("parent");field.setAccessible(true);
                if (!(field.get(delegate) instanceof EventQueue actual)) throw new IllegalStateException("OWNED_ENQUEUE_MAIN_QUEUE");
                parent=actual;
            }
        }
        @Override public void enqueueItem(EventQueueItem item) {
            TerminalDeliveryQueueItem owned = eligible(item);
            if (owned == null || !state.fired.compareAndSet(false,true)) {delegate.enqueueItem(item);return;}
            state.append("BEFORE", owned, context, false);
            if (state.mode.equals("before")) {
                state.append("REJECT_BEFORE", owned, context, false);
                throw new IllegalStateException("OWNED_ENQUEUE_BEFORE");
            }
            delegate.enqueueItem(item);
            state.append("FORWARDED", owned, context, true);
            if (state.mode.equals("after")) {
                state.append("DROP_RETURN", owned, context, true);
                throw new IllegalStateException("OWNED_ENQUEUE_RETURN_LOST");
            }
        }
        private TerminalDeliveryQueueItem eligible(EventQueueItem item) {
            if (state.task == null || !(item instanceof TerminalDeliveryQueueItem owned)
                    || !state.sid.equals(context.getContextId()) || !state.task.equals(context.getTaskId())) return null;
            boolean actualProducer=StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames ->
                    frames.anyMatch(frame -> frame.getDeclaringClass()==TerminalDeliveryEventQueue.class
                            && frame.getMethodName().equals("enqueueItem")));
            if (!actualProducer || owned.claim().isEmpty()) return null;
            var h=owned.handle(); var b=h.binding(); var claim=owned.claim().get();
            if (!List.of(b.systemKey(),b.agentId(),b.taskId(),b.contextId(),b.conversationId(),b.sourceOwner())
                    .equals(List.of("mobile-bank-jiuwen-java","intent-bank-router",state.task,state.sid,state.sid,"joint-root"))
                    || h.generation()!=2 || !claim.handle().equals(h)) return null;
            var event=JsonUtil.OBJECT_MAPPER.fromJson(owned.eventJson(), StreamingEventKind.class);
            if (!(event instanceof TaskStatusUpdateEvent update) || update.status()==null
                    || update.status().state()!=TaskState.TASK_STATE_FAILED) return null;
            var read=state.journal.readCurrent(h);
            if (read.status()!=TerminalDeliveryJournal.CurrentReadStatus.FOUND
                    || !read.value().orElseThrow().state().equals("SEALED")
                    || !read.value().orElseThrow().eventJson().equals(owned.eventJson()))
                throw new IllegalStateException("OWNED_ENQUEUE_PRIVATE_SOURCE_REQUIRED");
            return owned;
        }
        @Override public void awaitQueuePollerStart() throws InterruptedException {delegate.awaitQueuePollerStart();}
        @Override public void signalQueuePollerStarted(){delegate.signalQueuePollerStarted();}
        @Override public EventQueue tap(){return delegate.tap();}
        @Override public EventQueueItem dequeueEventItem(int timeout) throws EventQueueClosedException {return delegate.dequeueEventItem(timeout);}
        @Override public void enqueueLocalOnly(EventQueueItem item){delegate.enqueueLocalOnly(item);}
        @Override public void taskDone(){delegate.taskDone();}
        @Override public int size(){return delegate.size();}
        @Override public boolean isAwaitingFinalEvent(){return delegate.isAwaitingFinalEvent();}
        @Override public void clearAwaitingFinalEvent(){delegate.clearAwaitingFinalEvent();}
        @Override public boolean isClosed(){return delegate.isClosed();}
        @Override public void close(){delegate.close();}
        @Override public void close(boolean immediate){delegate.close(immediate);}
        @Override public void close(boolean immediate,boolean awaitFinal){delegate.close(immediate,awaitFinal);}
    }
}
