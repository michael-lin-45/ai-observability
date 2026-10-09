import com.openjiuwen.core.session.BaseSession;
import com.openjiuwen.core.session.callback.CallbackManager;
import com.openjiuwen.core.session.config.Config;
import com.openjiuwen.core.session.state.State;
import com.openjiuwen.core.session.stream.StreamWriterManager;
import com.openjiuwen.core.session.tracer.Span;
import com.openjiuwen.core.session.tracer.TraceAgentSpan;
import com.openjiuwen.core.session.tracer.Tracer;
import com.openjiuwen.core.singleagent.rail.AgentCallbackContext;
import com.openjiuwen.extensions.tracerotel.OtelRail;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;

/**
 * OJ-JAVA-07 after the 0.1.16 patch.
 * Root span lives on the callback context, so one shared OtelRail can serve
 * two overlapping calls without mixing parent links.
 */
public final class RealRailParentRace {
    public static void main(String[] args) throws Exception {
        for (Field field : OtelRail.class.getDeclaredFields()) {
            if ("rootSpan".equals(field.getName())) {
                throw new IllegalStateException("instance field rootSpan is still present");
            }
        }
        OtelRail shared = new OtelRail();
        Outcome sharedOutcome = race(shared, shared);
        Outcome splitOutcome = race(new OtelRail(), new OtelRail());
        System.out.println("SHARED " + sharedOutcome);
        System.out.println("PER_REQUEST " + splitOutcome);
        System.out.println("SHARED_ISOLATED=" + sharedOutcome.isolated());
        System.out.println("PER_REQUEST_ISOLATED=" + splitOutcome.isolated());
        if (!sharedOutcome.isolated() || !splitOutcome.isolated()) {
            throw new IllegalStateException("parent links still cross");
        }
    }

    private static Outcome race(OtelRail railA, OtelRail railB) throws Exception {
        CyclicBarrier entered = new CyclicBarrier(2);
        CyclicBarrier rootsReady = new CyclicBarrier(2);
        AtomicReference<String> rootA = new AtomicReference<>();
        AtomicReference<String> rootB = new AtomicReference<>();
        AtomicReference<String> parentA = new AtomicReference<>();
        AtomicReference<String> parentB = new AtomicReference<>();
        AtomicReference<String> errorA = new AtomicReference<>();
        AtomicReference<String> errorB = new AtomicReference<>();
        Thread threadA = new Thread(() -> runOne(railA, "sess-a", entered, rootsReady, rootA, parentA, errorA), "a");
        Thread threadB = new Thread(() -> runOne(railB, "sess-b", entered, rootsReady, rootB, parentB, errorB), "b");
        threadA.start();
        threadB.start();
        threadA.join();
        threadB.join();
        return new Outcome(rootA.get(), rootB.get(), parentA.get(), parentB.get(), errorA.get(), errorB.get());
    }

    private static void runOne(OtelRail rail, String sessionId, CyclicBarrier entered, CyclicBarrier rootsReady,
                               AtomicReference<String> rootId, AtomicReference<String> parentId,
                               AtomicReference<String> error) {
        ProbeSession session = new ProbeSession(sessionId);
        AgentCallbackContext ctx = AgentCallbackContext.builder()
                .session(session)
                .extra(new HashMap<>())
                .build();
        try {
            entered.await();
            try {
                rail.beforeInvoke(ctx);
            } catch (Throwable failure) {
                error.set("beforeInvoke " + failure.getClass().getSimpleName());
            }
            Object root = ctx.getExtra().get("_otel_root_span");
            rootId.set(root instanceof TraceAgentSpan span ? span.getInvokeId() : "NO_ROOT");
            rootsReady.await();
            try {
                rail.beforeModelCall(ctx);
            } catch (Throwable failure) {
                if (error.get() == null) {
                    error.set("beforeModelCall " + failure.getClass().getSimpleName());
                }
            }
        } catch (Throwable failure) {
            error.set(failure.getClass().getSimpleName() + ":" + failure.getMessage());
        }
        Object child = ctx.getExtra() == null ? null : ctx.getExtra().get("_otel_llm_span");
        parentId.set(child instanceof Span span ? span.getParentInvokeId() : "NO_CHILD");
    }

    private static final class ProbeSession extends BaseSession {
        private final Tracer tracer = new Tracer();
        private final String sessionId;

        private ProbeSession(String sessionId) {
            this.sessionId = sessionId;
        }

        @Override
        public Config config() {
            return null;
        }

        @Override
        public State state() {
            return null;
        }

        @Override
        public Object tracer() {
            return tracer;
        }

        @Override
        public StreamWriterManager streamWriterManager() {
            return null;
        }

        @Override
        public CallbackManager callbackManager() {
            return null;
        }

        @Override
        public String sessionId() {
            return sessionId;
        }

        @Override
        public Object checkpointer() {
            return null;
        }
    }

    private record Outcome(String rootA, String rootB, String parentA, String parentB,
                           String errorA, String errorB) {
        boolean distinctRoots() {
            return rootA != null && rootB != null && !rootA.equals(rootB) && !rootA.startsWith("NO_");
        }

        boolean sameParent() {
            return parentA != null && parentA.equals(parentB) && !parentA.startsWith("NO_");
        }

        boolean isolated() {
            return distinctRoots() && rootA.equals(parentA) && rootB.equals(parentB);
        }

        @Override
        public String toString() {
            return "rootA=" + rootA + " parentA=" + parentA + " rootB=" + rootB + " parentB=" + parentB
                    + " errorA=" + errorA + " errorB=" + errorB;
        }
    }
}
