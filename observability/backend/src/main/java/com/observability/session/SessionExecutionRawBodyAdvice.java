package com.observability.session;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.observability.ingest.BankInputExecutionIdentity;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;

@ControllerAdvice(assignableTypes = SessionEventIngestController.class)
public final class SessionExecutionRawBodyAdvice extends RequestBodyAdviceAdapter {
    private final ObjectMapper mapper;

    public SessionExecutionRawBodyAdvice(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public boolean supports(MethodParameter parameter, Type targetType,
                            Class<? extends HttpMessageConverter<?>> converterType) {
        return parameter.getDeclaringClass() == SessionEventIngestController.class
                && ("ingest".equals(parameter.getMethod().getName()) || "ingestBatch".equals(parameter.getMethod().getName()));
    }

    @Override
    public HttpInputMessage beforeBodyRead(HttpInputMessage input, MethodParameter parameter, Type targetType,
                                           Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
        byte[] bytes = input.getBody().readAllBytes();
        BankInputExecutionIdentity.checkRaw(bytes, true, "ingestBatch".equals(parameter.getMethod().getName()), mapper);
        return new BufferedInput(bytes, input.getHeaders());
    }

    @Override
    public Object afterBodyRead(Object body, HttpInputMessage input, MethodParameter parameter, Type targetType,
                                Class<? extends HttpMessageConverter<?>> converterType) {
        if (!(input instanceof BufferedInput buffered)) return body;
        try {
            if (body instanceof SessionEventIngestRequest event
                    && SpringTransferSessionReceipt.VERSION.equals(event.schemaVersion())) {
                return mapper.readerFor(SessionEventIngestRequest.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                        .readValue(buffered.bytes());
            }
            if (body instanceof ArrayNode batch && batch.valueStream().anyMatch(SessionExecutionRawBodyAdvice::isTransfer)) {
                JsonNode exact = mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                        .readTree(buffered.bytes());
                for (int index = 0; index < batch.size(); index++) {
                    if (isTransfer(batch.get(index))) batch.set(index, exact.get(index));
                }
            }
            return body;
        } catch (IOException malformed) {
            throw new HttpMessageNotReadableException("Invalid Session event", malformed, input);
        }
    }

    private static boolean isTransfer(JsonNode event) {
        return SpringTransferSessionReceipt.VERSION.equals(event.path("schema_version").asText());
    }

    private record BufferedInput(byte[] bytes, HttpHeaders headers) implements HttpInputMessage {
        @Override public InputStream getBody() { return new ByteArrayInputStream(bytes); }
        @Override public HttpHeaders getHeaders() { return headers; }
    }
}
