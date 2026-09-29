package com.observability.studio;

import com.observability.ingest.SystemResolver;
import com.observability.metrics.MetricRejectionLedger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Explicit, disabled-by-default wiring for the second (non-OTLP) Studio ingest channel.
 * The Studio source connection is separate from the platform's writable DataSource and is never
 * published as a generic Spring DataSource bean. Database SELECT-only grants remain a deployment
 * prerequisite; the approval flag records that external grant review, not a substitute for it.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "observability.studio.reader", name = "enabled", havingValue = "true")
public class StudioReaderConfiguration {
    private static final Pattern APPROVED_FINGERPRINT =
            Pattern.compile("studio-trace-v1:[0-9a-f]{64}");
    private static final Pattern URL_CREDENTIALS =
            Pattern.compile("(?:[?;&])(?:user|username|password|pwd)=", Pattern.CASE_INSENSITIVE);

    @Bean
    public LowCodeTraceIngestService createIngestService(
            @Value("${observability.studio.reader.source-instance:}") String sourceInstance,
            @Value("${observability.studio.reader.producer:}") String producer,
            @Value("${observability.studio.reader.jdbc-url:}") String jdbcUrl,
            @Value("${observability.studio.reader.username:}") String username,
            @Value("${observability.studio.reader.password:}") String password,
            @Value("${observability.studio.reader.approved-fingerprint:}") String approvedFingerprint,
            @Value("${observability.studio.reader.read-only-approved:false}") boolean readOnlyApproved,
            StudioProjectionStore store,
            SystemResolver systemResolver,
            MetricRejectionLedger rejectionLedger) {
        String source = requireText(sourceInstance, "STUDIO_SOURCE_INSTANCE_REQUIRED");
        String sourceProducer = requireText(producer, "STUDIO_SOURCE_PRODUCER_REQUIRED");
        if (!readOnlyApproved) {
            throw new IllegalArgumentException("STUDIO_SOURCE_READ_ONLY_APPROVAL_REQUIRED");
        }
        String fingerprint = requireText(approvedFingerprint, "STUDIO_SOURCE_FINGERPRINT_NOT_APPROVED");
        if (!APPROVED_FINGERPRINT.matcher(fingerprint).matches()) {
            throw new IllegalArgumentException("STUDIO_SOURCE_FINGERPRINT_NOT_APPROVED");
        }
        String url = requireText(jdbcUrl, "STUDIO_SOURCE_JDBC_URL_REQUIRED");
        if (!url.toLowerCase(Locale.ROOT).startsWith("jdbc:")) {
            throw new IllegalArgumentException("STUDIO_SOURCE_JDBC_URL_INVALID");
        }
        if (URL_CREDENTIALS.matcher(url).find()) {
            throw new IllegalArgumentException("STUDIO_SOURCE_CREDENTIALS_IN_URL_FORBIDDEN");
        }
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("STUDIO_SOURCE_CREDENTIALS_REQUIRED");
        }

        DriverManagerDataSource sourceDataSource = new DriverManagerDataSource();
        sourceDataSource.setUrl(url);
        sourceDataSource.setUsername(username);
        sourceDataSource.setPassword(password);
        JdbcStudioTraceSource traceSource = new JdbcStudioTraceSource(source, sourceProducer, sourceDataSource);
        if (!fingerprint.equals(traceSource.schemaFingerprint(source))) {
            throw new IllegalStateException("STUDIO_SOURCE_SCHEMA_DRIFT");
        }
        return new LowCodeTraceIngestService(source, fingerprint, traceSource,
                Objects.requireNonNull(store, "store"),
                Objects.requireNonNull(systemResolver, "systemResolver"),
                Objects.requireNonNull(rejectionLedger, "rejectionLedger"));
    }

    private static String requireText(String value, String failureCode) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(failureCode);
        }
        return value.trim();
    }
}
