import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.concurrent.TimeUnit;

// Test-only real SDK exporter. Input/token stay in inherited environment, never argv/output.
class JiuwenBankPiiSdk {
    public static void main(String[] args) throws Exception {
        String endpoint = System.getenv("OBS_API_PROXY_TARGET");
        if (endpoint == null || !endpoint.matches("http://127\\.0\\.0\\.1:19[0-9]{3}")) {
            throw new IllegalStateException("Explicit owned backend endpoint required");
        }
        var exporter = OtlpHttpSpanExporter.builder().setEndpoint(endpoint + "/api/v1/traces")
            .setCompression("gzip").addHeader("Authorization", "Bearer " + System.getenv("OBS_E2E_INGEST_TOKEN")).build();
        try (var provider = SdkTracerProvider.builder().setResource(Resource.create(Attributes.of(
                AttributeKey.stringKey("service.name"), "balance-agent")))
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()) {
            var span = provider.get("bank-sec12-name-control").spanBuilder("chain.bank-pii-sdk-canary").startSpan();
            span.setAttribute("session.id", System.getenv("OBS_E2E_PII_SESSION"));
            span.setAttribute("ai.io.prompt", System.getenv("OBS_E2E_PII_CANARY"));
            span.setAttribute("obs.probe.marker", "bank-sec12-synthetic");
            String trace = span.getSpanContext().getTraceId();
            span.end();
            var flushed = provider.forceFlush().join(15, TimeUnit.SECONDS);
            if (!flushed.isSuccess()) throw new IllegalStateException("SDK flush failed");
            System.out.println(trace);
        }
    }
}
