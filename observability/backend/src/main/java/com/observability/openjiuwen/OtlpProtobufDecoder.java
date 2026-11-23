package com.observability.openjiuwen;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.ByteString;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Message;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/** Official wire decoder followed by a lossless OTLP-JSON projection, not a second ingest pipeline. */
@Component
public final class OtlpProtobufDecoder {
    public static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    public static final int MAX_SPANS = 2000;
    private final ObjectMapper mapper;

    public OtlpProtobufDecoder(ObjectMapper mapper) { this.mapper = mapper; }

    public ObjectNode decode(String signal, byte[] body) {
        byte[] bytes = body == null ? new byte[0] : body;
        if (bytes.length > MAX_BODY_BYTES) throw failure(HttpStatus.PAYLOAD_TOO_LARGE, "OTLP_BODY_LIMIT");
        CodedInputStream input = CodedInputStream.newInstance(bytes);
        input.setSizeLimit(MAX_BODY_BYTES);
        input.setRecursionLimit(64);
        try {
            Message request = switch (signal) {
                case "traces" -> ExportTraceServiceRequest.parseFrom(input);
                case "metrics" -> ExportMetricsServiceRequest.parseFrom(input);
                case "logs" -> ExportLogsServiceRequest.parseFrom(input);
                default -> throw failure(HttpStatus.BAD_REQUEST, "INVALID_OTLP_SIGNAL");
            };
            input.checkLastTagWas(0);
            if (!input.isAtEnd()) throw failure(HttpStatus.BAD_REQUEST, "INVALID_OTLP_PROTOBUF");
            if (request instanceof ExportTraceServiceRequest traces) {
                long count = 0;
                for (var resource : traces.getResourceSpansList()) for (var scope : resource.getScopeSpansList()) {
                    count += scope.getSpansCount();
                    if (count > MAX_SPANS) throw failure(HttpStatus.PAYLOAD_TOO_LARGE, "OTLP_SPAN_LIMIT");
                }
            }
            return project(request);
        } catch (IOException invalid) {
            // Never expose wire bytes, attribute values, or parser exception messages.
            throw failure(HttpStatus.BAD_REQUEST, "INVALID_OTLP_PROTOBUF");
        }
    }

    private ObjectNode project(Message message) {
        if (isLogRecord(message) && message.getUnknownFields().hasField(3)) {
            // Field 3 is the known string severity_text; a different wire type is malformed, not absent.
            throw failure(HttpStatus.BAD_REQUEST, "INVALID_OTLP_PROTOBUF");
        }
        ObjectNode node = mapper.createObjectNode();
        for (FieldDescriptor field : message.getDescriptorForType().getFields()) {
            if (field.hasPresence() && !message.hasField(field)) continue;
            if (implicitEmptyLogSeverityText(message, field)) continue;
            if (field.isRepeated()) {
                ArrayNode values = node.putArray(field.getJsonName());
                for (Object item : (List<?>) message.getField(field)) values.add(value(field, item));
            } else node.set(field.getJsonName(), value(field, message.getField(field)));
        }
        return node;
    }

    private static boolean isLogRecord(Message message) {
        return "opentelemetry.proto.logs.v1.LogRecord".equals(message.getDescriptorForType().getFullName());
    }

    private static boolean implicitEmptyLogSeverityText(Message message, FieldDescriptor field) {
        // In proto3 this scalar has no presence. Empty is the wire-level default and means omitted.
        return isLogRecord(message)
                && field.getNumber() == 3
                && "severity_text".equals(field.getName())
                && !field.hasPresence()
                && field.getType() == FieldDescriptor.Type.STRING
                && "".equals(message.getField(field));
    }

    private com.fasterxml.jackson.databind.JsonNode value(FieldDescriptor field, Object value) {
        if (value instanceof Message message) return project(message);
        if (value instanceof ByteString bytes) {
            String text = switch (field.getJsonName()) {
                case "traceId", "spanId", "parentSpanId" -> HexFormat.of().formatHex(bytes.toByteArray());
                default -> Base64.getEncoder().encodeToString(bytes.toByteArray());
            };
            return mapper.getNodeFactory().textNode(text);
        }
        if (value instanceof EnumValueDescriptor enumeration)
            return mapper.getNodeFactory().numberNode(enumeration.getNumber());
        return switch (field.getType()) {
            case UINT64, FIXED64 -> mapper.getNodeFactory().textNode(Long.toUnsignedString((Long) value));
            case INT64, SINT64, SFIXED64 -> mapper.getNodeFactory().textNode(Long.toString((Long) value));
            case UINT32, FIXED32 -> mapper.getNodeFactory().numberNode(Integer.toUnsignedLong((Integer) value));
            default -> mapper.valueToTree(value);
        };
    }

    public static long recordCount(String signal, com.fasterxml.jackson.databind.JsonNode tree) {
        long count = 0;
        String resource = switch (signal) { case "traces" -> "resourceSpans";
            case "logs" -> "resourceLogs"; case "metrics" -> "resourceMetrics";
            default -> throw new IllegalArgumentException("unsupported OTLP signal"); };
        String scope = switch (signal) { case "traces" -> "scopeSpans";
            case "logs" -> "scopeLogs"; default -> "scopeMetrics"; };
        for (var r : tree.path(resource)) for (var s : r.path(scope)) {
            if ("traces".equals(signal)) count += s.path("spans").size();
            else if ("logs".equals(signal)) count += s.path("logRecords").size();
            else for (var metric : s.path("metrics")) for (String instrument :
                    List.of("gauge", "sum", "histogram", "exponentialHistogram", "summary"))
                count += metric.path(instrument).path("dataPoints").size();
        }
        return count;
    }

    private static ResponseStatusException failure(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }
}
