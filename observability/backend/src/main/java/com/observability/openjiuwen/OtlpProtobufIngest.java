package com.observability.openjiuwen;

import com.observability.metrics.MetricRejectionLedger;
import com.observability.ingest.OtlpProtocolError;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceResponse;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsPartialSuccess;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsPartialSuccess;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import io.opentelemetry.proto.collector.trace.v1.ExportTracePartialSuccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/** Shared transport adapter for both route prefixes; governance remains in NormalizedOtlpIngest. */
@Component
public final class OtlpProtobufIngest {
    private static final Logger LOGGER = LoggerFactory.getLogger(OtlpProtobufIngest.class);
    public static final String CONTENT_TYPE = "application/x-protobuf";
    private final OtlpProtobufDecoder decoder;
    private final NormalizedOtlpIngest ingest;
    private final MetricRejectionLedger ledger;

    public OtlpProtobufIngest(OtlpProtobufDecoder decoder, NormalizedOtlpIngest ingest, MetricRejectionLedger ledger) {
        this.decoder = decoder; this.ingest = ingest; this.ledger = ledger;
    }

    public ResponseEntity<byte[]> ingest(String signal, byte[] body) {return ingest(signal,body,null);}
    public ResponseEntity<byte[]> ingest(String signal, byte[] body,com.observability.ingest.NativeDiagnosticIngress.RequestContext context) {
        try {
            var payload = decoder.decode(signal, body);
            long count = OtlpProtobufDecoder.recordCount(signal, payload);
            Map<String, Object> outcome = ingest.ingest(signal, payload,context);
            // Trace re-delivery may insert 0 because of idempotency: it is not rejection.
            long rejected = "metrics".equals(signal)
                    ? count - number(outcome, "accepted")
                    : "traces".equals(signal)
                        ? number(outcome, "failed") + number(outcome, "quarantined")
                        : Math.max(count - number(outcome, "parsed"), number(outcome, "quarantined"));
            rejected = Math.min(count, Math.max(0, rejected));
            if ("logs".equals(signal) && rejected > 0) {
                Map<String, Long> counts = LogRejectionDiagnostics.summarize(count, rejected, outcome);
            LOGGER.info("OTLP_LOG_REJECTION request_sha256={} category_count protected_identity_preflight={} normalization_quarantine={} parser_unmaterialized={} other={}",
                        LogRejectionDiagnostics.sha256(body),
                        counts.get(LogRejectionDiagnostics.PROTECTED_IDENTITY_PREFLIGHT),
                        counts.get(LogRejectionDiagnostics.NORMALIZATION_QUARANTINE),
                        counts.get(LogRejectionDiagnostics.PARSER_UNMATERIALIZED),
                        counts.get(LogRejectionDiagnostics.OTHER));
            }
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(CONTENT_TYPE))
                    .body(response(signal, rejected));
        } catch (ResponseStatusException invalid) {
            ledger.record(null, "otlp." + signal, invalid.getReason() == null
                    ? "OTLP_REJECTED" : invalid.getReason(), null);
            return OtlpProtocolError.binary(invalid.getStatusCode().value(),
                    invalid.getReason() == null ? "OTLP_REJECTED" : invalid.getReason());
        } catch (RuntimeException failed) {
            ledger.record(null, "otlp." + signal, "OTLP_INGEST_FAILED", null);
            return OtlpProtocolError.binary(500, "OTLP_INGEST_FAILED");
        }
    }

    private static long number(Map<String, Object> outcome, String key) {
        return outcome.get(key) instanceof Number number ? Math.max(0, number.longValue()) : 0;
    }

    private static byte[] response(String signal, long rejected) {
        String reason = "Rejected by ingestion governance";
        return switch (signal) {
            case "traces" -> {
                var response = ExportTraceServiceResponse.newBuilder();
                if (rejected > 0) response.setPartialSuccess(ExportTracePartialSuccess.newBuilder()
                        .setRejectedSpans(rejected).setErrorMessage(reason));
                yield response.build().toByteArray();
            }
            case "logs" -> {
                var response = ExportLogsServiceResponse.newBuilder();
                if (rejected > 0) response.setPartialSuccess(ExportLogsPartialSuccess.newBuilder()
                        .setRejectedLogRecords(rejected).setErrorMessage(reason));
                yield response.build().toByteArray();
            }
            case "metrics" -> {
                var response = ExportMetricsServiceResponse.newBuilder();
                if (rejected > 0) response.setPartialSuccess(ExportMetricsPartialSuccess.newBuilder()
                        .setRejectedDataPoints(rejected).setErrorMessage(reason));
                yield response.build().toByteArray();
            }
            default -> throw new IllegalArgumentException("unsupported signal");
        };
    }
}
