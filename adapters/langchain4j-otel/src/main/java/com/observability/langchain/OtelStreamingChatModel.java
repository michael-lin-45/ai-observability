package com.observability.langchain;

import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Installs the cancel wrapper on the handler the model will call.
 * The listener copies the span into this call's map during onRequest,
 * which runs on this same thread before streaming callbacks.
 */
public final class OtelStreamingChatModel implements StreamingChatModel {

    private final StreamingChatModel delegate;

    public OtelStreamingChatModel(StreamingChatModel delegate) {
        this.delegate = delegate;
    }

    @Override
    public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
        Map<Object, Object> sink = new ConcurrentHashMap<>();
        OtelChatModelListener.streamingSink(sink);
        try {
            delegate.chat(request, new ObservingStreamingHandler(handler, sink));
        } finally {
            OtelChatModelListener.streamingSink(null);
        }
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return delegate.defaultRequestParameters();
    }
}
