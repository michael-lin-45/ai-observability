package com.observability.langchain;

import dev.langchain4j.model.chat.response.PartialResponse;
import dev.langchain4j.model.chat.response.PartialResponseContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.chat.response.StreamingHandle;
import io.opentelemetry.api.trace.StatusCode;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Replaces the streaming cancel handle so cancel, success, and error end the
 * span at most once. If this wrapper is not installed, cancel stays unobserved.
 */
public final class ObservingStreamingHandler implements StreamingChatResponseHandler {

    private final StreamingChatResponseHandler downstream;
    private final Map<Object, Object> attributes;

    public ObservingStreamingHandler(StreamingChatResponseHandler downstream, Map<Object, Object> attributes) {
        this.downstream = downstream;
        this.attributes = attributes;
    }

    @Override
    public void onPartialResponse(String partialResponse) {
        downstream.onPartialResponse(partialResponse);
    }

    @Override
    public void onPartialResponse(PartialResponse partialResponse, PartialResponseContext context) {
        downstream.onPartialResponse(partialResponse, new PartialResponseContext(wrap(context.streamingHandle())));
    }

    @Override
    public void onPartialThinking(dev.langchain4j.model.chat.response.PartialThinking partialThinking,
                                  dev.langchain4j.model.chat.response.PartialThinkingContext context) {
        downstream.onPartialThinking(partialThinking,
                new dev.langchain4j.model.chat.response.PartialThinkingContext(wrap(context.streamingHandle())));
    }

    @Override
    public void onPartialToolCall(dev.langchain4j.model.chat.response.PartialToolCall partialToolCall,
                                  dev.langchain4j.model.chat.response.PartialToolCallContext context) {
        downstream.onPartialToolCall(partialToolCall,
                new dev.langchain4j.model.chat.response.PartialToolCallContext(wrap(context.streamingHandle())));
    }

    @Override
    public void onCompleteResponse(dev.langchain4j.model.chat.response.ChatResponse response) {
        downstream.onCompleteResponse(response);
    }

    @Override
    public void onError(Throwable error) {
        downstream.onError(error);
    }

    private StreamingHandle wrap(StreamingHandle delegate) {
        return new StreamingHandle() {
            @Override
            public void cancel() {
                OtelChatModelListener.end(
                        (io.opentelemetry.api.trace.Span) attributes.get(OtelChatModelListener.SPAN_KEY),
                        (AtomicBoolean) attributes.get(OtelChatModelListener.ENDED_KEY),
                        (io.opentelemetry.context.Context) attributes.get(OtelChatModelListener.CONTEXT_KEY),
                        StatusCode.ERROR,
                        null);
                if (delegate != null) {
                    delegate.cancel();
                }
            }

            @Override
            public boolean isCancelled() {
                return delegate != null && delegate.isCancelled();
            }
        };
    }
}
