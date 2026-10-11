package com.observability.langchain;

import dev.langchain4j.rag.content.retriever.listener.ContentRetrieverErrorContext;
import dev.langchain4j.rag.content.retriever.listener.ContentRetrieverListener;
import dev.langchain4j.rag.content.retriever.listener.ContentRetrieverRequestContext;
import dev.langchain4j.rag.content.retriever.listener.ContentRetrieverResponseContext;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;

import java.util.concurrent.atomic.AtomicBoolean;

/** One retriever listener call is one span. Tool callbacks are not spans. */
public final class OtelContentRetrieverListener implements ContentRetrieverListener {

    private final Tracer tracer;

    public OtelContentRetrieverListener(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    public void onRequest(ContentRetrieverRequestContext requestContext) {
        var span = tracer.spanBuilder("langchain4j.retrieve").setParent(Context.current()).startSpan();
        requestContext.attributes().put(OtelChatModelListener.CONTEXT_KEY, Context.current().with(span));
        requestContext.attributes().put(OtelChatModelListener.SPAN_KEY, span);
        requestContext.attributes().put(OtelChatModelListener.ENDED_KEY, new AtomicBoolean(false));
    }

    @Override
    public void onResponse(ContentRetrieverResponseContext responseContext) {
        OtelChatModelListener.end(
                (io.opentelemetry.api.trace.Span) responseContext.attributes().get(OtelChatModelListener.SPAN_KEY),
                (AtomicBoolean) responseContext.attributes().get(OtelChatModelListener.ENDED_KEY),
                (Context) responseContext.attributes().get(OtelChatModelListener.CONTEXT_KEY),
                StatusCode.OK,
                null);
    }

    @Override
    public void onError(ContentRetrieverErrorContext errorContext) {
        OtelChatModelListener.end(
                (io.opentelemetry.api.trace.Span) errorContext.attributes().get(OtelChatModelListener.SPAN_KEY),
                (AtomicBoolean) errorContext.attributes().get(OtelChatModelListener.ENDED_KEY),
                (Context) errorContext.attributes().get(OtelChatModelListener.CONTEXT_KEY),
                StatusCode.ERROR,
                errorContext.error());
    }
}
