package com.observability.process;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Contract checks: one source claim, at most one reader at a time, same-session replay is allowed. */
class RawReasoningReconnectContractTest {
    private static final byte[] CONTENT = "TEST_ONLY-cached-合成".getBytes(StandardCharsets.UTF_8);
    private static final Instant START = Instant.parse("2026-11-11T04:00:00Z");
    private static final RawReasoningWindow.Binding OWNER = binding("owner", "session");

    enum Stage { COMPLETE, PARTIAL, EMPTY }

    @ParameterizedTest @EnumSource(Stage.class)
    void reconnectReadsOnlyTheSameClaimAndKeepsOriginalDeadline(Stage stage) throws Exception {
        var f = new Fixture();
        int firstBytes;
        try (Peer first = new Peer(3); Peer other = new Peer(3)) {
            if (stage != Stage.EMPTY) assertThat(f.window.append(OWNER, CONTENT, true)).isTrue();
            if (stage == Stage.COMPLETE) assertThat(f.window.complete(OWNER)).isTrue();
            UUID reader = f.window.connect(OWNER, first.transport);
            assertThat(reader).isNotNull();
            assertThat(f.window.connect(OWNER, other.transport)).isNull();
            if (stage == Stage.COMPLETE) {
                sendExactly(f.window, reader, CONTENT.length);
                assertThat(first.client.getInputStream().readNBytes(CONTENT.length)).isEqualTo(CONTENT);
                firstBytes = CONTENT.length;
            } else {
                var delivery = f.window.send(OWNER, reader);
                firstBytes = stage == Stage.EMPTY ? 0 : 3;
                assertThat(delivery.newBytes()).isEqualTo(firstBytes);
                assertThat(delivery.complete()).isFalse();
                if (firstBytes > 0) assertThat(first.client.getInputStream().readNBytes(firstBytes))
                        .isEqualTo(Arrays.copyOf(CONTENT, firstBytes));
            }
            f.window.disconnect(OWNER, reader); // A reader detach, not cancellation of the source call.
            assertThat(first.transport.isClosed()).isTrue();
            assertThat(f.window.closeReason()).isNull();
            assertThat(f.claim()).isFalse();
            assertThat(f.sourceClaims.get()).isEqualTo(1);
            f.clock.now = START.plus(Duration.ofMinutes(15)).minusNanos(1);
            if (stage == Stage.EMPTY) assertThat(f.window.append(OWNER, CONTENT, true)).isTrue();
            if (stage != Stage.COMPLETE) assertThat(f.window.complete(OWNER)).isTrue();
            UUID renewed = f.window.connect(OWNER, other.transport);
            assertThat(renewed).isNotNull().isNotEqualTo(reader);
            assertThat(f.window.send(OWNER, reader)).isNull();
            sendExactly(f.window, renewed, CONTENT.length);
            assertThat(other.client.getInputStream().readNBytes(CONTENT.length)).isEqualTo(CONTENT);
            assertThat(f.claim()).isFalse();
            assertThat(f.sourceClaims.get()).isEqualTo(1);
            f.clock.now = START.plus(Duration.ofMinutes(15));
            assertThat(f.window.send(OWNER, renewed)).isNull();
            assertThat(f.window.closeReason()).isEqualTo(RawReasoningWindow.CloseReason.EXPIRED);
            assertThat(other.transport.isClosed()).isTrue();
            record("legal-reconnect-" + stage, first, other, f, firstBytes, CONTENT.length, CONTENT.length);
        }
    }

    enum Denial { WRONG_SESSION, WRONG_OPERATOR, REVOKED, EXPIRED }

    @ParameterizedTest @EnumSource(Stage.class)
    void physicalReaderDisconnectPreservesTheAuthorizedSourceWindow(Stage stage) throws Exception {
        var f = new Fixture();
        var scheduler = Executors.newSingleThreadScheduledExecutor();
        try (Peer first = new Peer(3); Peer second = new Peer(3);
             var monitor = new RawReasoningWindowMonitor(f.window, OWNER, scheduler, Duration.ofMillis(10))) {
            if (stage != Stage.EMPTY) assertThat(f.window.append(OWNER, CONTENT, true)).isTrue();
            if (stage == Stage.COMPLETE) assertThat(f.window.complete(OWNER)).isTrue();
            UUID one = f.window.connect(OWNER, first.transport);
            int firstBytes = 0;
            if (stage == Stage.COMPLETE) {
                sendExactly(f.window, one, CONTENT.length);
                firstBytes = CONTENT.length;
                assertThat(first.client.getInputStream().readNBytes(CONTENT.length)).isEqualTo(CONTENT);
            } else if (stage == Stage.PARTIAL) {
                firstBytes = f.window.send(OWNER, one).newBytes();
                assertThat(first.client.getInputStream().readNBytes(firstBytes)).isEqualTo(Arrays.copyOf(CONTENT, firstBytes));
            }
            first.client.close(); // Actual peer FIN; no explicit call to window.disconnect().
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (!first.transport.isClosed() && System.nanoTime() < end) Thread.sleep(5);
            assertThat(first.transport.isClosed()).isTrue();
            assertThat(f.window.closeReason()).as("reader detach must not cancel source: %s", stage).isNull();
            assertThat(f.claim()).isFalse();
            if (stage == Stage.EMPTY) assertThat(f.window.append(OWNER, CONTENT, true)).isTrue();
            if (stage != Stage.COMPLETE) assertThat(f.window.complete(OWNER)).isTrue();
            UUID two = f.window.connect(OWNER, second.transport);
            assertThat(two).isNotNull();
            sendExactly(f.window, two, CONTENT.length);
            assertThat(second.client.getInputStream().readNBytes(CONTENT.length)).isEqualTo(CONTENT);
            assertThat(f.sourceClaims.get()).isEqualTo(1);
            f.window.cancel(OWNER);
            record("physical-reader-reconnect-" + stage, first, second, f, firstBytes, CONTENT.length, CONTENT.length);
        } finally {
            scheduler.shutdownNow();
            assertThat(scheduler.awaitTermination(2, TimeUnit.SECONDS)).isTrue();
        }
    }

    @ParameterizedTest @EnumSource(Denial.class)
    void illegalReconnectIsRejectedWithoutStartingAnotherSourceCall(Denial denial) throws Exception {
        var f = new Fixture();
        assertThat(f.window.append(OWNER, CONTENT, true)).isTrue();
        byte[] owned = buffer(f.window);
        try (Peer first = new Peer(3); Peer second = new Peer(3)) {
            UUID one = f.window.connect(OWNER, first.transport);
            f.window.disconnect(OWNER, one);
            var caller = OWNER;
            if (denial == Denial.WRONG_SESSION) caller = binding("owner", "other-session");
            if (denial == Denial.WRONG_OPERATOR) caller = binding("other-owner", "session");
            if (denial == Denial.REVOKED) f.grants.set(new RawReasoningWindow.Grants(false, true));
            if (denial == Denial.EXPIRED) f.clock.now = START.plus(Duration.ofMinutes(15));
            assertThat(f.window.connect(caller, second.transport)).isNull();
            assertThat(second.transport.acceptedBytes()).isZero();
            assertThat(f.claim()).isFalse();
            assertThat(f.sourceClaims.get()).isEqualTo(1);
            if (denial == Denial.REVOKED || denial == Denial.EXPIRED) {
                assertThat(owned).containsOnly((byte) 0);
                f.grants.set(new RawReasoningWindow.Grants(true, true));
                f.clock.now = START;
                assertThat(f.window.connect(OWNER, second.transport)).isNull();
                assertThat(f.claim()).isFalse();
            } else {
                // A wrong caller must not terminate the legitimate owner's window.
                UUID legitimate = f.window.connect(OWNER, second.transport);
                assertThat(legitimate).isNotNull();
                f.window.disconnect(OWNER, legitimate);
            }
            f.window.cancel(OWNER);
            record("reconnect-denied-" + denial, first, second, f, 0, 0, CONTENT.length);
        }
    }

    @Test void sourceCancellationClearsMemoryAndPermanentlyPreventsReconnect() throws Exception {
        var f = new Fixture();
        assertThat(f.window.append(OWNER, CONTENT, true)).isTrue();
        byte[] owned = buffer(f.window);
        try (Peer first = new Peer(3); Peer second = new Peer(3)) {
            UUID one = f.window.connect(OWNER, first.transport);
            assertThat(f.window.send(OWNER, one).newBytes()).isEqualTo(3);
            assertThat(first.client.getInputStream().readNBytes(3)).isEqualTo(Arrays.copyOf(CONTENT, 3));
            f.window.cancel(OWNER);
            assertThat(f.window.closeReason()).isEqualTo(RawReasoningWindow.CloseReason.CANCELLED);
            assertThat(owned).containsOnly((byte) 0);
            assertThat(f.window.connect(OWNER, second.transport)).isNull();
            assertThat(f.window.append(OWNER, CONTENT, true)).isFalse();
            assertThat(f.claim()).isFalse();
            record("source-cancel-terminal", first, second, f, 3, 0, CONTENT.length);
        }
    }

    @Test void readerReconnectDoesNotResetAccumulatedCaptureBytes() throws Exception {
        var f = new Fixture();
        byte[] almostFull = new byte[RawReasoningWindow.MAX_UTF8_BYTES - 1];
        Arrays.fill(almostFull, (byte) 'A');
        assertThat(f.window.append(OWNER, almostFull, true)).isTrue();
        byte[] owned = buffer(f.window);
        try (Peer first = new Peer(1); Peer second = new Peer(1)) {
            UUID one = f.window.connect(OWNER, first.transport);
            assertThat(f.window.send(OWNER, one).newBytes()).isEqualTo(1);
            f.window.disconnect(OWNER, one);
            UUID two = f.window.connect(OWNER, second.transport);
            assertThat(two).isNotNull();
            assertThat(f.window.send(OWNER, two).newBytes()).isEqualTo(1);
            assertThat(f.window.append(OWNER, new byte[]{'B'}, true)).isTrue();
            assertThat(f.window.append(OWNER, new byte[]{'C'}, true)).isFalse();
            assertThat(f.window.closeReason()).isEqualTo(RawReasoningWindow.CloseReason.LIMIT);
            assertThat(owned).containsOnly((byte) 0);
            assertThat(f.claim()).isFalse();
            assertThat(f.window.connect(OWNER, first.transport)).isNull();
            record("capture-budget-not-reset", first, second, f, 1, 1, RawReasoningWindow.MAX_UTF8_BYTES);
        }
    }

    @Test void measureReplayWireBytesSeparatelyFromCapturedSourceBudget() throws Exception {
        var f = new Fixture();
        byte[] source = new byte[8192];
        Arrays.fill(source, (byte) 'A');
        assertThat(f.window.append(OWNER, source, true)).isTrue();
        assertThat(f.window.complete(OWNER)).isTrue();
        long totalWire = 0;
        for (int read = 0; read < 9; read++) {
            try (Peer peer = new Peer(4096)) {
                UUID id = f.window.connect(OWNER, peer.transport);
                assertThat(id).isNotNull();
                sendExactly(f.window, id, source.length);
                assertThat(peer.client.getInputStream().readNBytes(source.length)).isEqualTo(source);
                totalWire += peer.transport.acceptedBytes();
                f.window.disconnect(OWNER, id);
                assertThat(f.claim()).isFalse();
                record("wire-replay-observation-" + read, peer, peer, f, source.length, 0, source.length);
            }
        }
        assertThat(totalWire).isEqualTo(73728);
        assertThat(f.sourceClaims.get()).isEqualTo(1);
        // Observation only: whether a separate total egress quota is required needs a contract decision.
        f.window.cancel(OWNER);
    }

    private static void sendExactly(RawReasoningWindow window, UUID reader, int size) throws IOException {
        int accepted = 0;
        while (accepted < size) {
            var next = window.send(OWNER, reader);
            assertThat(next).isNotNull();
            assertThat(next.newBytes()).isPositive();
            accepted += next.newBytes();
        }
        assertThat(accepted).isEqualTo(size);
    }

    private static RawReasoningWindow.Binding binding(String operator, String session) {
        return new RawReasoningWindow.Binding(operator, session, "system", "profile", "trace", "invocation");
    }

    private static byte[] buffer(RawReasoningWindow window) throws Exception {
        var field = RawReasoningWindow.class.getDeclaredField("buffer");
        field.setAccessible(true);
        return (byte[]) field.get(window);
    }

    private static synchronized void record(String name, Peer first, Peer second, Fixture fixture,
                                             int firstBytes, int secondBytes, int captured) throws IOException {
        String path = System.getProperty("raw.reconnect.evidence");
        if (path == null) return;
        String row = "{\"case\":\"" + name + "\",\"pid\":" + ProcessHandle.current().pid()
                + ",\"port1\":" + first.port + ",\"port2\":" + second.port
                + ",\"successful_source_claims\":" + fixture.sourceClaims.get()
                + ",\"first_read_bytes\":" + firstBytes + ",\"second_read_bytes\":" + secondBytes
                + ",\"captured_source_bytes\":" + captured + ",\"listeners_closed\":true}\n";
        Files.writeString(Path.of(path), row, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static final class Peer implements AutoCloseable {
        final Socket client;
        final RawReasoningSocketTransport transport;
        final int port;
        Peer(int quantum) throws IOException {
            try (ServerSocketChannel listener = ServerSocketChannel.open()) {
                listener.bind(new InetSocketAddress("127.0.0.1", 0));
                port = ((InetSocketAddress) listener.getLocalAddress()).getPort();
                client = new Socket();
                client.setSoTimeout(2000);
                client.connect(new InetSocketAddress("127.0.0.1", port), 1000);
                SocketChannel server = listener.accept();
                transport = new RawReasoningSocketTransport(server, quantum);
            }
        }
        public void close() throws IOException { transport.close(); client.close(); }
    }

    private static final class Fixture {
        final MutableClock clock = new MutableClock();
        final AtomicReference<RawReasoningWindow.Grants> grants = new AtomicReference<>(new RawReasoningWindow.Grants(true, true));
        final AtomicInteger sourceClaims = new AtomicInteger();
        final RawReasoningWindow window = new RawReasoningWindow(true, OWNER,
                START.plus(Duration.ofHours(1)), clock, ignored -> grants.get());
        Fixture() { assertThat(claim()).isTrue(); }
        boolean claim() {
            boolean success = window.claim(OWNER, true);
            if (success) sourceClaims.incrementAndGet();
            return success;
        }
    }

    private static final class MutableClock extends Clock {
        volatile Instant now = START;
        public Instant instant() { return now; }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }
}
