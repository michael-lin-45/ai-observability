package com.observability.process;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.CancelledKeyException;
import java.nio.channels.ClosedSelectorException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** An owned connected socket, not an HTTP endpoint. No output queue and no source-array retention. */
final class RawReasoningSocketTransport implements RawReasoningWindow.Transport, AutoCloseable {
    private static final int MAX_WRITE_BYTES = 4096;
    private final SocketChannel channel;
    private final Selector selector;
    private final int writeBytes;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicLong accepted = new AtomicLong();
    private volatile boolean readerDetached;

    RawReasoningSocketTransport(SocketChannel channel) throws IOException {
        this(channel, MAX_WRITE_BYTES);
    }

    RawReasoningSocketTransport(SocketChannel channel, int writeBytes) throws IOException {
        this.channel = Objects.requireNonNull(channel);
        if (!channel.isConnected() || writeBytes < 1 || writeBytes > MAX_WRITE_BYTES) {
            throw new IllegalArgumentException("Invalid RAW transport");
        }
        this.writeBytes = writeBytes;
        Selector opened = Selector.open();
        try {
            channel.configureBlocking(false);
            channel.register(opened, SelectionKey.OP_WRITE | SelectionKey.OP_READ);
            this.selector = opened;
        } catch (IOException | RuntimeException failure) {
            try { opened.close(); } finally { channel.close(); }
            throw new IOException("RAW transport setup failed");
        }
    }

    @Override public boolean awaitReady() throws IOException {
        try {
            while (!closed.get()) {
                if (!channel.isOpen()) throw new IOException("RAW socket unavailable");
                if (Thread.currentThread().isInterrupted()) throw new IOException("RAW reader interrupted");
                selector.select(1000);
                if (closed.get()) return false;
                if (!channel.isOpen()) throw new IOException("RAW socket unavailable");
                var selected = selector.selectedKeys().iterator();
                boolean writable = false;
                while (selected.hasNext()) {
                    SelectionKey key = selected.next();
                    selected.remove();
                    if (!key.isValid()) continue;
                    if (key.isReadable()) {
                        RawReasoningWindow.ConnectionState state = connectionState();
                        if (state == RawReasoningWindow.ConnectionState.READER_DETACHED) {
                            throw new RawReasoningWindow.ReaderDetachedException();
                        }
                        if (state != RawReasoningWindow.ConnectionState.OPEN) throw new IOException("RAW peer unavailable");
                    }
                    writable |= key.isWritable();
                }
                if (writable) return true;
            }
            return false;
        } catch (ClosedSelectorException | CancelledKeyException failure) {
            if (closed.get()) return false;
            throw new IOException("RAW readiness failed");
        }
    }

    @Override public int writeReady(byte[] bytes, int offset, int count) throws IOException {
        if (closed.get()) throw new IOException("RAW transport closed");
        Objects.checkFromIndexSize(offset, count, bytes.length);
        try {
            int written = channel.write(ByteBuffer.wrap(bytes, offset, Math.min(count, writeBytes)));
            accepted.addAndGet(written);
            return written;
        } catch (IOException failure) {
            // Only an explicit read EOF proves a detachable reader. Unknown I/O fails closed.
            throw new IOException("RAW socket unavailable");
        }
    }

    @Override public RawReasoningWindow.ConnectionState connectionState() {
        if (readerDetached) return RawReasoningWindow.ConnectionState.READER_DETACHED;
        if (closed.get() || !channel.isOpen()) return RawReasoningWindow.ConnectionState.FAILED;
        try {
            int read = channel.read(ByteBuffer.allocate(1));
            if (read == 0) return RawReasoningWindow.ConnectionState.OPEN;
            if (read < 0) {
                readerDetached = true;
                return RawReasoningWindow.ConnectionState.READER_DETACHED;
            }
            // This read-only writer is attached after the authenticated request is consumed.
            return RawReasoningWindow.ConnectionState.FAILED;
        } catch (IOException failure) {
            return RawReasoningWindow.ConnectionState.FAILED;
        }
    }

    @Override public void abort() {
        if (!closed.compareAndSet(false, true)) return;
        selector.wakeup();
        try { channel.close(); } catch (IOException ignored) { }
        try { selector.close(); } catch (IOException ignored) { }
    }

    boolean isClosed() { return closed.get(); }
    long acceptedBytes() { return accepted.get(); }
    @Override public void close() { abort(); }
}
