package com.observability.langchain;

import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One application model call is one span. The span ends from the Context stored
 * on the request, because streaming callbacks run on another thread.
 */
public final class OtelChatModelListener implements ChatModelListener {

    static final String CONTEXT_KEY = "otel.context";
    static final String SPAN_KEY = "otel.span";
    static final String ENDED_KEY = "otel.ended";
    private static final ThreadLocal<Map<Object, Object>> STREAMING_SINK = new ThreadLocal<>();

    private final Tracer tracer;

    public OtelChatModelListener(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    public void onRequest(ChatModelRequestContext requestContext) {
        Context parent = Context.current();
        Span span = tracer.spanBuilder("langchain4j.chat").setParent(parent).startSpan();
        requestContext.attributes().put(CONTEXT_KEY, parent.with(span));
        requestContext.attributes().put(SPAN_KEY, span);
        requestContext.attributes().put(ENDED_KEY, new AtomicBoolean(false));
        Map<Object, Object> sink = STREAMING_SINK.get();
        if (sink != null) {
            sink.put(CONTEXT_KEY, requestContext.attributes().get(CONTEXT_KEY));
            sink.put(SPAN_KEY, span);
            sink.put(ENDED_KEY, requestContext.attributes().get(ENDED_KEY));
        }
    }

    static void streamingSink(Map<Object, Object> sink) {
        if (sink == null) {
            STREAMING_SINK.remove();
        } else {
            STREAMING_SINK.set(sink);
        }
    }

    @Override
    public void onResponse(ChatModelResponseContext responseContext) {
        end((Span) responseContext.attributes().get(SPAN_KEY),
                (AtomicBoolean) responseContext.attributes().get(ENDED_KEY),
                (Context) responseContext.attributes().get(CONTEXT_KEY),
                StatusCode.OK,
                null);
    }

    @Override
    public void onError(ChatModelErrorContext errorContext) {
        end((Span) errorContext.attributes().get(SPAN_KEY),
                (AtomicBoolean) errorContext.attributes().get(ENDED_KEY),
                (Context) errorContext.attributes().get(CONTEXT_KEY),
                StatusCode.ERROR,
                errorContext.error());
    }

    static void end(Span span, AtomicBoolean ended, Context stored, StatusCode status, Throwable error) {
        if (span == null || ended == null || stored == null || !ended.compareAndSet(false, true)) {
            return;
        }
        try (Scope ignored = stored.makeCurrent()) {
            if (error != null) {
                span.recordException(error);
            }
            span.setStatus(status);
            span.end();
        }
    }
}
