package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.rpc.Status;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.util.Map;

/** Serialization only: never changes authentication, scope, or ingestion decisions. */
public final class OtlpProtocolError {
    public static final String BINARY = "application/x-protobuf";
    private static final ObjectMapper JSON = new ObjectMapper();
    private OtlpProtocolError() { }

    public static boolean isBinary(HttpServletRequest request) {
        String type = request.getContentType();
        if (type == null) return false;
        try { return MediaType.parseMediaType(BINARY).isCompatibleWith(MediaType.parseMediaType(type)); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    public static ResponseEntity<byte[]> binary(int status, String safeReason) {
        return ResponseEntity.status(status).contentType(MediaType.parseMediaType(BINARY))
                .body(protocolStatus(status, safeReason));
    }

    public static void write(HttpServletRequest request, HttpServletResponse response,
                             int status, String safeReason) throws IOException {
        if (response.isCommitted()) return;
        response.setStatus(status);
        response.setHeader("Cache-Control", "no-store");
        byte[] bytes;
        if (isBinary(request)) {
            response.setContentType(BINARY);
            bytes = protocolStatus(status, safeReason);
        } else {
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            bytes = JSON.writeValueAsBytes(Map.of("code", status * 1000, "message", safeReason));
        }
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
    }

    private static byte[] protocolStatus(int httpStatus, String safeReason) {
        int rpcCode = switch (httpStatus) {
            case 400, 415 -> 3; // INVALID_ARGUMENT
            case 401 -> 16; // UNAUTHENTICATED
            case 403 -> 7; // PERMISSION_DENIED
            case 408, 504 -> 4; // DEADLINE_EXCEEDED
            case 413, 429 -> 8; // RESOURCE_EXHAUSTED
            case 503 -> 14; // UNAVAILABLE
            default -> 13; // INTERNAL, never an erroneous OK/0 status
        };
        return Status.newBuilder().setCode(rpcCode).setMessage(safeReason).build().toByteArray();
    }
}
