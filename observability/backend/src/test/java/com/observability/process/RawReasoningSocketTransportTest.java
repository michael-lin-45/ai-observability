package com.observability.process;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RawReasoningSocketTransportTest {
    private static final RawReasoningWindow.Binding OWNER = new RawReasoningWindow.Binding(
            "TEST_ONLY", "synthetic-session", "synthetic-system", "synthetic-profile", "synthetic-trace", "synthetic-call");
    private static final byte[] TEXT = "TEST_ONLY-合成🙂\n<plain>".getBytes(StandardCharsets.UTF_8);

    @Test void actualPartialWritesPreserveFullUtf8AndDoNotPrematurelyComplete() throws Exception {
        try (Peer peer = new Peer(); Lease lease = new Lease();
             RawReasoningSocketTransport transport = new RawReasoningSocketTransport(peer.server, 5)) {
            var window = lease.window;
            assertThat(window.append(OWNER, TEXT, true)).isTrue();
            assertThat(window.complete(OWNER)).isTrue();
            UUID reader = window.connect(OWNER, transport);
            int total = 0;
            while (total < TEXT.length) {
                var delivery = window.send(OWNER, reader);
                assertThat(delivery.newBytes()).isBetween(1, 5);
                total += delivery.newBytes();
                assertThat(delivery.complete()).isEqualTo(total == TEXT.length);
            }
            assertThat(peer.client.getInputStream().readNBytes(TEXT.length)).isEqualTo(TEXT);
            assertThat(transport.acceptedBytes()).isEqualTo(TEXT.length);
            lease.monitor.close();
            assertThat(transport.isClosed()).isTrue();
            record("full-partial-utf8", peer, transport, TEXT.length, 0);
        }
    }

    enum Fault { RAW_GRANT, SYSTEM_GRANT, DEADLINE }

    @ParameterizedTest @EnumSource(Fault.class)
    void actualKernelBackpressureCanBeRevokedBeforeAnyRawAcceptance(Fault fault) throws Exception {
        try (Peer peer = new Peer(); Lease lease = new Lease()) {
            int padding = saturate(peer.server);
            try (RawReasoningSocketTransport transport = new RawReasoningSocketTransport(peer.server)) {
                var window = lease.window;
                assertThat(window.append(OWNER, TEXT, true)).isTrue();
                byte[] owned = retained(window);
                var entered = new CountDownLatch(1);
                RawReasoningWindow.Transport watched = new RawReasoningWindow.Transport() {
                    public boolean awaitReady() throws IOException { entered.countDown(); return transport.awaitReady(); }
                    public int writeReady(byte[] bytes, int offset, int count) throws IOException {
                        return transport.writeReady(bytes, offset, count);
                    }
                    public void abort() { transport.abort(); }
                };
                UUID reader = window.connect(OWNER, watched);
                var pending = lease.writer.submit(() -> window.send(OWNER, reader));
                assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
                Thread.sleep(30);
                assertThat(pending.isDone()).isFalse();
                trip(lease, fault);
                assertThat(pending.get(2, TimeUnit.SECONDS)).isNull();
                assertThat(window.closeReason()).isEqualTo(reason(fault));
                assertThat(transport.acceptedBytes()).isZero();
                assertThat(transport.isClosed()).isTrue();
                assertThat(owned).containsOnly((byte) 0);
                record("blocked-" + fault, peer, transport, 0, padding);
            }
        }
    }

    @ParameterizedTest @EnumSource(Fault.class)
    void revokeAfterPrefixAcceptanceDoesNotSendTheRemainingSuffix(Fault fault) throws Exception {
        try (Peer peer = new Peer(); Lease lease = new Lease();
             RawReasoningSocketTransport transport = new RawReasoningSocketTransport(peer.server, 5)) {
            var window = lease.window;
            assertThat(window.append(OWNER, TEXT, true)).isTrue();
            assertThat(window.complete(OWNER)).isTrue();
            byte[] owned = retained(window);
            UUID reader = window.connect(OWNER, transport);
            var first = window.send(OWNER, reader);
            assertThat(first.newBytes()).isEqualTo(5);
            assertThat(first.complete()).isFalse();
            // Read only two bytes: three accepted bytes may still be in the kernel or peer queue.
            assertThat(peer.client.getInputStream().readNBytes(2)).isEqualTo(Arrays.copyOf(TEXT, 2));
            trip(lease, fault);
            waitFor(() -> transport.isClosed());
            assertThat(window.send(OWNER, reader)).isNull();
            assertThat(transport.acceptedBytes()).isEqualTo(5);
            byte[] remainder = drain(peer.client);
            assertThat(remainder.length).isLessThanOrEqualTo(3);
            assertThat(owned).containsOnly((byte) 0);
            assertThat(window.closeReason()).isEqualTo(reason(fault));
            record("prefix-" + fault, peer, transport, 2 + remainder.length, 0);
        }
    }

    @Test void naturalShortDeadlineClosesIdleReaderAndWipesBufferWithoutAnySend() throws Exception {
        try (Peer peer = new Peer(); Lease lease = new Lease(Clock.systemUTC(), Duration.ofMillis(700));
             RawReasoningSocketTransport transport = new RawReasoningSocketTransport(peer.server)) {
            assertThat(lease.window.append(OWNER, TEXT, true)).isTrue();
            byte[] owned = retained(lease.window);
            assertThat(lease.window.connect(OWNER, transport)).isNotNull();
            waitFor(transport::isClosed);
            assertThat(lease.window.closeReason()).isEqualTo(RawReasoningWindow.CloseReason.EXPIRED);
            assertThat(transport.acceptedBytes()).isZero();
            assertThat(owned).containsOnly((byte) 0);
            record("natural-idle-expiry", peer, transport, 0, 0);
        }
    }

    @Test void realClientResetFailsClosedWhenTheIoCauseCannotBeClassified() throws Exception {
        try (Peer peer = new Peer(); Lease lease = new Lease();
             RawReasoningSocketTransport transport = new RawReasoningSocketTransport(peer.server)) {
            assertThat(lease.window.append(OWNER, TEXT, true)).isTrue();
            byte[] owned = retained(lease.window);
            UUID reader = lease.window.connect(OWNER, transport);
            peer.client.setSoLinger(true, 0); // Blocking test client; not used on the nonblocking writer.
            peer.client.close();
            var pending = lease.writer.submit(() -> {
                for (int i = 0; i < 100; i++) lease.window.send(OWNER, reader);
                return null;
            });
            try {
                assertThat(pending.get(2, TimeUnit.SECONDS)).isNull();
            } catch (ExecutionException failure) {
                assertThat(failure.getCause()).isInstanceOf(IOException.class);
            }
            assertThat(lease.window.closeReason()).isEqualTo(RawReasoningWindow.CloseReason.SEND_FAILED);
            assertThat(transport.isClosed()).isTrue();
            assertThat(owned).containsOnly((byte) 0);
            record("client-reset", peer, transport, 0, 0);
        }
    }

    @Test void idleClientDisconnectDetachesReaderWithoutAnotherSend() throws Exception {
        try (Peer peer = new Peer(); Lease lease = new Lease();
             RawReasoningSocketTransport transport = new RawReasoningSocketTransport(peer.server)) {
            assertThat(lease.window.append(OWNER, TEXT, true)).isTrue();
            byte[] owned = retained(lease.window);
            assertThat(lease.window.connect(OWNER, transport)).isNotNull();
            peer.client.close();
            waitFor(transport::isClosed);
            assertThat(lease.window.closeReason()).isNull();
            assertThat(owned).startsWith(TEXT);
            lease.monitor.close();
            assertThat(lease.window.closeReason()).isEqualTo(RawReasoningWindow.CloseReason.CANCELLED);
            assertThat(transport.acceptedBytes()).isZero();
            assertThat(owned).containsOnly((byte) 0);
            record("idle-client-disconnect", peer, transport, 0, 0);
        }
    }

    @Test void actualOwnedChannelFailureClearsMemoryAndDoesNotExposeRawInError() throws Exception {
        try (Peer peer = new Peer(); Lease lease = new Lease();
             RawReasoningSocketTransport transport = new RawReasoningSocketTransport(peer.server)) {
            assertThat(lease.window.append(OWNER, TEXT, true)).isTrue();
            byte[] owned = retained(lease.window);
            UUID reader = lease.window.connect(OWNER, transport);
            peer.server.close();
            assertThatThrownBy(() -> lease.window.send(OWNER, reader)).isInstanceOf(IOException.class)
                    .hasMessage("RAW window delivery failed").hasNoCause();
            assertThat(lease.window.closeReason()).isEqualTo(RawReasoningWindow.CloseReason.SEND_FAILED);
            assertThat(owned).containsOnly((byte) 0);
            assertThat(transport.isClosed()).isTrue();
            record("owned-channel-failure", peer, transport, 0, 0);
        }
    }

    private static void trip(Lease lease, Fault fault) throws Exception {
        if (fault == Fault.DEADLINE) {
            ((MutableClock) lease.clock).now = ((MutableClock) lease.clock).now.plus(Duration.ofMinutes(15));
            // No explicit revalidate call: the independent scheduled monitor must close it.
            waitFor(() -> lease.window.closeReason() != null);
        } else {
            lease.grants.set(new RawReasoningWindow.Grants(fault != Fault.RAW_GRANT, fault != Fault.SYSTEM_GRANT));
            lease.monitor.onAccessChanged();
        }
    }

    private static RawReasoningWindow.CloseReason reason(Fault fault) {
        return fault == Fault.DEADLINE ? RawReasoningWindow.CloseReason.EXPIRED : RawReasoningWindow.CloseReason.REVOKED;
    }

    private static int saturate(SocketChannel channel) throws Exception {
        channel.configureBlocking(false);
        channel.setOption(StandardSocketOptions.SO_SNDBUF, 1024);
        byte[] padding = new byte[8192];
        Arrays.fill(padding, (byte) '.');
        int total = 0;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        try (Selector selector = Selector.open()) {
            channel.register(selector, SelectionKey.OP_WRITE);
            while (total < 8 * 1024 * 1024 && System.nanoTime() < deadline) {
                int written = channel.write(ByteBuffer.wrap(padding));
                total += written;
                if (written == 0 && selector.select(60) == 0) return total;
                selector.selectedKeys().clear();
            }
        }
        throw new AssertionError("Synthetic socket backpressure not established");
    }

    private static byte[] drain(Socket socket) throws IOException {
        var result = new ByteArrayOutputStream();
        try {
            int value;
            while ((value = socket.getInputStream().read()) != -1) result.write(value);
        } catch (SocketException reset) { /* An abort may discard previously accepted kernel bytes. */ }
        return result.toByteArray();
    }

    private static byte[] retained(RawReasoningWindow window) throws Exception {
        var field = RawReasoningWindow.class.getDeclaredField("buffer");
        field.setAccessible(true);
        return (byte[]) field.get(window);
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!condition.getAsBoolean() && System.nanoTime() < end) Thread.sleep(5);
        assertThat(condition.getAsBoolean()).isTrue();
    }

    private static synchronized void record(String name, Peer peer, RawReasoningSocketTransport transport,
                                             int received, int padding) throws IOException {
        String path = System.getProperty("raw.network.evidence");
        if (path == null) return;
        String json = "{\"case\":\"" + name + "\",\"port\":" + peer.port
                + ",\"pid\":" + ProcessHandle.current().pid() + ",\"accepted_raw_bytes\":" + transport.acceptedBytes()
                + ",\"observed_client_bytes\":" + received + ",\"public_backpressure_padding_bytes\":" + padding
                + ",\"transport_closed\":" + transport.isClosed() + ",\"listener_closed\":" + !peer.listener.isOpen() + "}\n";
        Files.writeString(Path.of(path), json, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static final class Peer implements AutoCloseable {
        final ServerSocketChannel listener;
        final Socket client;
        final SocketChannel server;
        final int port;
        Peer() throws IOException {
            listener = ServerSocketChannel.open();
            listener.bind(new InetSocketAddress("127.0.0.1", 0));
            port = ((InetSocketAddress) listener.getLocalAddress()).getPort();
            client = new Socket();
            client.setReceiveBufferSize(1024);
            client.setSoTimeout(2000);
            client.connect(new InetSocketAddress("127.0.0.1", port), 1000);
            server = listener.accept();
            listener.close();
        }
        public void close() throws IOException {
            try { server.close(); } finally { try { client.close(); } finally { listener.close(); } }
        }
    }

    private static final class Lease implements AutoCloseable {
        final Clock clock;
        final AtomicReference<RawReasoningWindow.Grants> grants = new AtomicReference<>(new RawReasoningWindow.Grants(true, true));
        final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        final ExecutorService writer = Executors.newSingleThreadExecutor();
        final RawReasoningWindow window;
        final RawReasoningWindowMonitor monitor;
        Lease() { this(new MutableClock(), Duration.ofHours(1)); }
        Lease(Clock clock, Duration approval) {
            this.clock = clock;
            window = new RawReasoningWindow(true, OWNER, clock.instant().plus(approval), clock, ignored -> grants.get());
            assertThat(window.claim(OWNER, true)).isTrue();
            monitor = new RawReasoningWindowMonitor(window, OWNER, scheduler, Duration.ofMillis(20));
        }
        public void close() throws InterruptedException {
            monitor.close();
            scheduler.shutdownNow();
            writer.shutdownNow();
            assertThat(scheduler.awaitTermination(2, TimeUnit.SECONDS)).isTrue();
            assertThat(writer.awaitTermination(2, TimeUnit.SECONDS)).isTrue();
        }
    }

    private static final class MutableClock extends Clock {
        volatile Instant now = Instant.now();
        public Instant instant() { return now; }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }
}
