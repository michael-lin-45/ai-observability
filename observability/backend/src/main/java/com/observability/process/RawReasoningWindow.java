package com.observability.process;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** One approved window. The caller must supply verified synthetic input and live session grants. */
final class RawReasoningWindow {
    static final int MAX_UTF8_BYTES = 64 * 1024;
    private static final Duration LIFETIME = Duration.ofMinutes(15);

    record Binding(String operator, String session, String system, String profile, String trace, String invocation) {
        Binding {
            if (List.of(operator, session, system, profile, trace, invocation).stream().anyMatch(String::isBlank)) {
                throw new IllegalArgumentException("Incomplete RAW window binding");
            }
        }
    }

    record Grants(boolean rawRead, boolean systemRead) { }

    @FunctionalInterface
    interface GrantLookup {
        Grants current(Binding binding);
    }

    interface Transport {
        /** May wait. Receives no payload. */
        boolean awaitReady() throws IOException;

        /** A bounded nonblocking acceptance boundary. Returns actual accepted bytes, including zero. Must not retain the source array. */
        int writeReady(byte[] bytes, int offset, int count) throws IOException;

        /** A bounded peer probe, distinguishing reader detach from an unknown local failure. */
        default ConnectionState connectionState() { return ConnectionState.OPEN; }

        /** Discard pending output and wake readiness waiters, without flushing or blocking. */
        void abort();
    }

    enum State { READY, CAPTURING, COMPLETE, CLOSED }
    enum ConnectionState { OPEN, READER_DETACHED, FAILED }
    enum CloseReason { DISABLED, EXPIRED, REVOKED, NON_SYNTHETIC, LIMIT, CANCELLED, SEND_FAILED }

    /** End of a read connection, not cancellation or failure of the single captured source call. */
    static final class ReaderDetachedException extends IOException {
        ReaderDetachedException() { super("RAW reader detached"); }
    }

    record Delivery(int newBytes, boolean complete) { }

    private final Binding binding;
    private final Instant approvedUntil;
    private final Clock clock;
    private final GrantLookup grants;
    private State state = State.READY;
    private CloseReason reason;
    private Instant expiresAt;
    private byte[] buffer;
    private int length;
    private UUID connection;
    private Transport output;
    private boolean sending;
    private int sent;

    RawReasoningWindow(boolean enabled, Binding binding, Instant approvedUntil, Clock clock, GrantLookup grants) {
        this.binding = Objects.requireNonNull(binding);
        this.approvedUntil = Objects.requireNonNull(approvedUntil);
        this.clock = Objects.requireNonNull(clock);
        this.grants = Objects.requireNonNull(grants);
        this.expiresAt = approvedUntil;
        if (!enabled) {
            close(CloseReason.DISABLED);
        }
    }

    synchronized boolean claim(Binding caller, boolean synthetic) {
        if (!binding.equals(caller) || state != State.READY || !revalidate()) {
            return false;
        }
        if (!synthetic) {
            close(CloseReason.NON_SYNTHETIC);
            return false;
        }
        Instant started = clock.instant();
        if (!started.isBefore(approvedUntil)) {
            close(CloseReason.EXPIRED);
            return false;
        }
        Instant deadline = started.plus(LIFETIME);
        expiresAt = deadline.isBefore(approvedUntil) ? deadline : approvedUntil;
        buffer = new byte[MAX_UTF8_BYTES];
        state = State.CAPTURING;
        return true;
    }

    synchronized boolean append(Binding caller, byte[] utf8, boolean synthetic) {
        if (!binding.equals(caller) || !isReadable() || !revalidate()) {
            return false;
        }
        if (!synthetic) {
            close(CloseReason.NON_SYNTHETIC);
            return false;
        }
        if (state != State.CAPTURING) {
            return false;
        }
        if (utf8.length > buffer.length - length) {
            close(CloseReason.LIMIT);
            return false;
        }
        System.arraycopy(utf8, 0, buffer, length, utf8.length);
        length += utf8.length;
        return true;
    }

    synchronized boolean complete(Binding caller) {
        if (!binding.equals(caller) || state != State.CAPTURING || !revalidate()) {
            return false;
        }
        state = State.COMPLETE;
        return true;
    }

    synchronized UUID connect(Binding caller, Transport output) {
        if (!binding.equals(caller) || !isReadable() || !revalidate() || connection != null) {
            return null;
        }
        this.output = Objects.requireNonNull(output);
        connection = UUID.randomUUID();
        sent = 0;
        return connection;
    }

    Delivery send(Binding caller, UUID reader) throws IOException {
        Transport transport;
        synchronized (this) {
            if (!sameReader(caller, reader) || sending || !revalidate()) {
                return null;
            }
            sending = true;
            transport = output;
        }
        try {
            if (!transport.awaitReady()) {
                return null;
            }
            synchronized (this) {
                if (!sameReader(caller, reader) || !revalidate()) {
                    return null;
                }
                int count = length - sent;
                int accepted = count > 0 ? transport.writeReady(buffer, sent, count) : 0;
                if (accepted < 0 || accepted > count) {
                    throw new IOException("Invalid RAW transport acceptance");
                }
                sent += accepted;
                return new Delivery(accepted, state == State.COMPLETE && sent == length);
            }
        } catch (ReaderDetachedException detached) {
            synchronized (this) {
                if (sameReader(caller, reader)) closeConnection();
            }
            return null;
        } catch (IOException | RuntimeException failure) {
            synchronized (this) {
                if (sameReader(caller, reader)) {
                    close(CloseReason.SEND_FAILED);
                }
            }
            throw new IOException("RAW window delivery failed");
        } finally {
            synchronized (this) {
                if (sameReader(caller, reader)) {
                    sending = false;
                }
            }
        }
    }

    private boolean sameReader(Binding caller, UUID reader) {
        return binding.equals(caller) && reader != null && reader.equals(connection);
    }

    synchronized void disconnect(Binding caller, UUID reader) {
        if (binding.equals(caller) && reader != null && reader.equals(connection)) {
            closeConnection();
        }
    }

    synchronized void cancel(Binding caller) {
        if (binding.equals(caller) && state != State.CLOSED) {
            close(CloseReason.CANCELLED);
        }
    }

    synchronized boolean revalidate() {
        if (state == State.CLOSED) {
            return false;
        }
        if (!clock.instant().isBefore(expiresAt)) {
            close(CloseReason.EXPIRED);
            return false;
        }
        Grants current;
        try {
            current = grants.current(binding);
        } catch (RuntimeException unavailable) {
            current = null;
        }
        if (current == null || !current.rawRead() || !current.systemRead()) {
            close(CloseReason.REVOKED);
            return false;
        }
        if (!clock.instant().isBefore(expiresAt)) {
            close(CloseReason.EXPIRED);
            return false;
        }
        return true;
    }

    synchronized CloseReason closeReason() {
        return reason;
    }

    synchronized boolean checkConnection() {
        if (state == State.CLOSED) return false;
        if (output != null) {
            ConnectionState state;
            try { state = output.connectionState(); } catch (RuntimeException failure) { state = ConnectionState.FAILED; }
            if (state == ConnectionState.READER_DETACHED) {
                closeConnection();
            } else if (state != ConnectionState.OPEN) {
                close(CloseReason.SEND_FAILED);
                return false;
            }
        }
        return true;
    }

    private boolean isReadable() {
        return state == State.CAPTURING || state == State.COMPLETE;
    }

    private void close(CloseReason why) {
        if (buffer != null) {
            Arrays.fill(buffer, (byte) 0);
            buffer = null;
        }
        length = 0;
        reason = why;
        state = State.CLOSED;
        closeConnection();
    }

    private void closeConnection() {
        Transport active = output;
        output = null;
        connection = null;
        sending = false;
        sent = 0;
        if (active != null) {
            try {
                active.abort();
            } catch (RuntimeException ignored) {
                // Local authority and buffer are already gone. Never include transport text.
            }
        }
    }
}
