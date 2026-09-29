package com.observability.studio;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StudioReaderCoordinatorTest {
    @Test
    void schemaDriftStopsPollingAndMakesReaderUnhealthyWithoutAdvancingCursor() {
        RecordingStore store = new RecordingStore();
        StudioTraceSource source = new StudioTraceSource() {
            @Override public String schemaFingerprint(String sourceInstance) { return "studio-trace-v1:changed"; }
            @Override public List<StudioTraceSummary> readSummariesAfter(String sourceInstance, long afterId, int limit) {
                throw new AssertionError("Schema drift must stop before reading rows");
            }
            @Override public List<StudioTraceDetail> readDetails(String sourceInstance, String traceId) {
                throw new AssertionError("Schema drift must stop before reading detail");
            }
        };
        LowCodeTraceIngestService ingest = new LowCodeTraceIngestService(
                "studio-source-a", "studio-trace-v1:approved", source, store);
        StudioReaderCoordinator reader = new StudioReaderCoordinator(ingest, 20);

        StudioReaderStatus status = reader.pollOnce();

        assertThat(status.state()).isEqualTo("SOURCE_SCHEMA_DRIFT");
        assertThat(status.reason()).isEqualTo("SOURCE_SCHEMA_DRIFT");
        assertThat(status.highWatermark()).isZero();
        assertThat(reader.health().getStatus()).isEqualTo(Status.DOWN);
    }

    @Test
    void sourceFailurePublishesSafeDiagnosticWithoutLeakingConnectionMessage() {
        RecordingStore store = new RecordingStore();
        StudioTraceSource source = new StudioTraceSource() {
            @Override public String schemaFingerprint(String sourceInstance) {
                throw new IllegalStateException("jdbc:mysql://secret-host/private?password=hidden");
            }
            @Override public List<StudioTraceSummary> readSummariesAfter(String sourceInstance, long afterId, int limit) {
                return List.of();
            }
            @Override public List<StudioTraceDetail> readDetails(String sourceInstance, String traceId) {
                return List.of();
            }
        };
        LowCodeTraceIngestService ingest = new LowCodeTraceIngestService(
                "studio-source-a", "studio-trace-v1:approved", source, store);
        StudioReaderCoordinator reader = new StudioReaderCoordinator(ingest, 20);

        StudioReaderStatus status = reader.pollOnce();

        assertThat(status.state()).isEqualTo("SOURCE_READ_FAILED");
        assertThat(status.reason()).isEqualTo("SOURCE_READ_FAILED");
        assertThat(status.toString()).doesNotContain("secret-host", "private", "hidden");
        assertThat(reader.health().getStatus()).isEqualTo(Status.DOWN);
    }

    @Test
    void healthyEmptyPollReportsReadyAndRetainsHighWatermark() {
        RecordingStore store = new RecordingStore();
        store.cursor = 7L;
        StudioTraceSource source = new StudioTraceSource() {
            @Override public String schemaFingerprint(String sourceInstance) { return "studio-trace-v1:approved"; }
            @Override public List<StudioTraceSummary> readSummariesAfter(String sourceInstance, long afterId, int limit) {
                assertThat(afterId).isEqualTo(7L);
                assertThat(limit).isEqualTo(20);
                return List.of();
            }
            @Override public List<StudioTraceDetail> readDetails(String sourceInstance, String traceId) {
                throw new AssertionError("No detail on an empty poll");
            }
        };
        StudioReaderCoordinator reader = new StudioReaderCoordinator(new LowCodeTraceIngestService(
                "studio-source-a", "studio-trace-v1:approved", source, store), 20);

        StudioReaderStatus status = reader.pollOnce();

        assertThat(status.state()).isEqualTo("READY");
        assertThat(status.highWatermark()).isEqualTo(7L);
        assertThat(reader.health().getStatus()).isEqualTo(Status.UP);
    }

    private static final class RecordingStore implements StudioProjectionStore {
        private long cursor;
        @Override public long cursor(String sourceInstance) { return cursor; }
        @Override public void projectAndAdvance(String sourceInstance, long sourceRowId,
                                                StudioTraceProjection projection) {
            cursor = sourceRowId;
        }
        @Override public void skipAndAdvance(String sourceInstance, long sourceRowId) {
            cursor = sourceRowId;
        }
        @Override public void quarantine(String sourceInstance, long sourceRowId, String traceId, String reason) { }
    }
}
