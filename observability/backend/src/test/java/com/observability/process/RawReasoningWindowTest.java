package com.observability.process;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class RawReasoningWindowTest {
    private static final Instant START = Instant.parse("2026-11-11T00:00:00Z");
    private static final byte[] MARKER = "TEST_ONLY 合成🧪\n<literal>".getBytes(StandardCharsets.UTF_8);
    private static final RawReasoningWindow.Binding OWNER =
            new RawReasoningWindow.Binding("operator", "session", "system", "profile", "trace", "invocation");
    private static final RawReasoningWindow.Binding WRONG_SESSION =
            new RawReasoningWindow.Binding("operator", "other-session", "system", "profile", "trace", "invocation");

    @Test
    void disabledAndUnrelatedBindingsDoNotClaim() {
        var f = new Fixture(false, Duration.ofHours(1));
        assertFalse(f.window.claim(OWNER, true));
        assertEquals(RawReasoningWindow.CloseReason.DISABLED, f.window.closeReason());
        var enabled = new Fixture(true, Duration.ofHours(1));
        assertFalse(enabled.window.claim(WRONG_SESSION, true));
        assertTrue(enabled.window.claim(OWNER, true));
        assertNull(enabled.window.connect(WRONG_SESSION, new Capture()));
    }

    @Test
    void onlyOneConcurrentClaimAndOneConcurrentConnectionWin() throws Exception {
        var f = new Fixture(true, Duration.ofHours(1));
        assertEquals(1, concurrentWins(() -> f.window.claim(OWNER, true)));
        assertEquals(1, concurrentWins(() -> f.window.connect(OWNER, new Capture()) != null));
    }

    @Test
    void reconnectReadsExistingBytesAndKeepsOriginalAbsoluteDeadline() throws Exception {
        var f = new Fixture(true, Duration.ofHours(1));
        assertTrue(f.window.claim(OWNER, true));
        assertTrue(f.window.append(OWNER, MARKER, true));
        assertTrue(f.window.complete(OWNER));
        var first = new Capture();
        var connection = f.window.connect(OWNER, first);
        assertNull(f.window.send(WRONG_SESSION, connection));
        assertEquals(new RawReasoningWindow.Delivery(MARKER.length, true), f.window.send(OWNER, connection));
        assertArrayEquals(MARKER, first.toByteArray());
        assertEquals(0, f.window.send(OWNER, connection).newBytes());
        f.window.disconnect(WRONG_SESSION, connection);
        assertFalse(first.closed);
        f.window.disconnect(OWNER, connection);
        assertTrue(first.closed);
        f.clock.now = START.plus(Duration.ofMinutes(15)).minusNanos(1);
        var second = new Capture();
        var reconnected = f.window.connect(OWNER, second);
        assertNotEquals(connection, reconnected);
        assertNull(f.window.send(OWNER, connection));
        assertEquals(MARKER.length, f.window.send(OWNER, reconnected).newBytes());
        assertArrayEquals(MARKER, second.toByteArray());
        f.clock.now = START.plus(Duration.ofMinutes(15));
        assertNull(f.window.send(OWNER, reconnected));
        assertTrue(second.closed);
        assertFalse(f.window.claim(OWNER, true));
        assertEquals(RawReasoningWindow.CloseReason.EXPIRED, f.window.closeReason());
    }

    @Test
    void eachPermissionIsRecheckedAfterConnectAndBeforeAnyWrite() throws Exception {
        for (var revoked : List.of(new RawReasoningWindow.Grants(false, true),
                new RawReasoningWindow.Grants(true, false))) {
            var f = new Fixture(true, Duration.ofHours(1));
            assertTrue(f.window.claim(OWNER, true));
            assertTrue(f.window.append(OWNER, MARKER, true));
            byte[] owned = retainedArray(f.window);
            var output = new Capture();
            var reader = f.window.connect(OWNER, output);
            f.grants.set(revoked);
            assertNull(f.window.send(OWNER, reader));
            assertEquals(0, output.size());
            assertTrue(output.closed);
            assertEquals(RawReasoningWindow.CloseReason.REVOKED, f.window.closeReason());
            assertArrayEquals(new byte[owned.length], owned);
        }
    }

    @Test
    void overflowUsesWholeWindowBytesAndErasesAcceptedPrefix() throws Exception {
        var f = new Fixture(true, Duration.ofHours(1));
        assertTrue(f.window.claim(OWNER, true));
        byte[] full = "🧪".repeat(16_384).getBytes(StandardCharsets.UTF_8);
        assertEquals(65_536, full.length);
        assertTrue(f.window.append(OWNER, full, true));
        byte[] owned = retainedArray(f.window);
        var output = new Capture();
        f.window.connect(OWNER, output);
        assertFalse(f.window.append(OWNER, new byte[]{1}, true));
        assertEquals(0, output.size());
        assertTrue(output.closed);
        assertEquals(RawReasoningWindow.CloseReason.LIMIT, f.window.closeReason());
        assertArrayEquals(new byte[owned.length], owned);
    }

    @Test
    void nonSyntheticAndCancellationInvalidateWithoutAnyDelivery() throws Exception {
        var blocked = new Fixture(true, Duration.ofHours(1));
        assertFalse(blocked.window.claim(OWNER, false));
        assertEquals(RawReasoningWindow.CloseReason.NON_SYNTHETIC, blocked.window.closeReason());

        for (boolean nonSynthetic : List.of(false, true)) {
            var f = new Fixture(true, Duration.ofHours(1));
            assertTrue(f.window.claim(OWNER, true));
            assertTrue(f.window.append(OWNER, MARKER, true));
            byte[] owned = retainedArray(f.window);
            var output = new Capture();
            var reader = f.window.connect(OWNER, output);
            if (nonSynthetic) {
                assertFalse(f.window.append(OWNER, MARKER, false));
            } else {
                f.window.cancel(OWNER);
            }
            assertNull(f.window.send(OWNER, reader));
            assertTrue(output.closed);
            assertEquals(0, output.size());
            assertArrayEquals(new byte[owned.length], owned);
        }
    }

    @Test
    void approvalCanExpireDuringGrantLookupBeforeWrite() throws Exception {
        var clock = new TestClock();
        Instant expires = START.plusSeconds(1);
        var lookup = new AtomicReference<RawReasoningWindow.GrantLookup>(
                binding -> new RawReasoningWindow.Grants(true, true));
        var window = new RawReasoningWindow(true, OWNER, expires, clock, binding -> lookup.get().current(binding));
        assertTrue(window.claim(OWNER, true));
        assertTrue(window.append(OWNER, MARKER, true));
        var output = new Capture();
        var reader = window.connect(OWNER, output);
        lookup.set(binding -> {
            clock.now = expires;
            return new RawReasoningWindow.Grants(true, true);
        });
        assertNull(window.send(OWNER, reader));
        assertTrue(output.closed);
        assertEquals(0, output.size());
        assertEquals(RawReasoningWindow.CloseReason.EXPIRED, window.closeReason());
    }

    @Test
    void transportFailureDiscardsBufferAndDoesNotForwardExceptionText() throws Exception {
        var f = new Fixture(true, Duration.ofHours(1));
        assertTrue(f.window.claim(OWNER, true));
        assertTrue(f.window.append(OWNER, MARKER, true));
        byte[] owned = retainedArray(f.window);
        var reader = f.window.connect(OWNER, new Capture() {
            @Override public int writeReady(byte[] bytes, int offset, int count) throws IOException {
                throw new IOException("synthetic transport detail");
            }
        });
        var failure = assertThrows(IOException.class, () -> f.window.send(OWNER, reader));
        assertEquals("RAW window delivery failed", failure.getMessage());
        assertNull(failure.getCause());
        assertEquals(RawReasoningWindow.CloseReason.SEND_FAILED, f.window.closeReason());
        assertArrayEquals(new byte[owned.length], owned);
    }

    private static int concurrentWins(Callable<Boolean> operation) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            Callable<Boolean> race = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return operation.call();
            };
            var first = pool.submit(race);
            var second = pool.submit(race);
            return (first.get(5, TimeUnit.SECONDS) ? 1 : 0) + (second.get(5, TimeUnit.SECONDS) ? 1 : 0);
        } finally {
            pool.shutdownNow();
        }
    }

    private static byte[] retainedArray(RawReasoningWindow window) throws Exception {
        var field = RawReasoningWindow.class.getDeclaredField("buffer");
        field.setAccessible(true);
        return (byte[]) field.get(window);
    }

    private static final class Fixture {
        final TestClock clock = new TestClock();
        final AtomicReference<RawReasoningWindow.Grants> grants =
                new AtomicReference<>(new RawReasoningWindow.Grants(true, true));
        final RawReasoningWindow window;

        Fixture(boolean enabled, Duration approval) {
            window = new RawReasoningWindow(enabled, OWNER, START.plus(approval), clock, binding -> grants.get());
        }
    }

    private static class Capture extends ByteArrayOutputStream implements RawReasoningWindow.Transport {
        boolean closed;
        @Override public boolean awaitReady() { return true; }
        @Override public int writeReady(byte[] bytes, int offset, int count) throws IOException {
            write(bytes, offset, count);
            return count;
        }
        @Override public void abort() { closed = true; }
    }

    private static final class TestClock extends Clock {
        volatile Instant now = START;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
