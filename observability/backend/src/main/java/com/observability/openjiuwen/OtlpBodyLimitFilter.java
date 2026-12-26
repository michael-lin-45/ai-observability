package com.observability.openjiuwen;

import com.observability.ingest.OtlpProtocolError;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.process.ProcessDemoAdmission;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** Authenticated, bounded non-blocking acquisition. No worker owns a recycled ServletInputStream. */
@Component
@Order(SecurityProperties.DEFAULT_FILTER_ORDER + 1)
public final class OtlpBodyLimitFilter extends OncePerRequestFilter implements AutoCloseable {
    private static final String BODY = OtlpBodyLimitFilter.class.getName()+".receivedBody";
    private static final Set<String> PATHS = Set.of("/v1/traces", "/v1/logs", "/v1/metrics",
            "/api/v1/traces", "/api/v1/logs", "/api/v1/metrics");
    private static final int MAX_ACTIVE_READS = 8;
    private static final int DEFAULT_READ_QUEUE_CAPACITY = 8;
    private static final int MAX_READ_QUEUE_CAPACITY = 12;
    private final MetricRejectionLedger ledger;
    private final long budgetNanos, idleNanos;
    private final int readQueueCapacity;
    private final boolean boundDemo;
    private final Semaphore demoTraces = new Semaphore(ProcessDemoAdmission.MAX_CONCURRENT_REQUESTS);
    private final Object admission = new Object();
    private final ArrayDeque<Pending> queue = new ArrayDeque<>();
    private final Set<Pending> live = ConcurrentHashMap.newKeySet();
    private int active;
    private volatile boolean closed;
    private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor(work -> {
        Thread thread = new Thread(work,"otlp-body-deadlines"); thread.setDaemon(true); return thread;
    });

    public OtlpBodyLimitFilter(MetricRejectionLedger ledger, Duration budget) {
        this(ledger,budget,Duration.ofSeconds(10), "");
    }
    public OtlpBodyLimitFilter(MetricRejectionLedger ledger, Duration budget, Duration idle, String demoDirectory) {
        this(ledger, budget, idle, demoDirectory, DEFAULT_READ_QUEUE_CAPACITY);
    }
    @Autowired
    public OtlpBodyLimitFilter(MetricRejectionLedger ledger,
            @Value("${observability.otlp.read-budget:PT30S}") Duration budget,
            @Value("${server.tomcat.connection-timeout:10s}") Duration idle,
            @Value("${observability.trace-process.p0-directory:}") String demoDirectory,
            @Value("${observability.otlp.read-queue-capacity:" + DEFAULT_READ_QUEUE_CAPACITY + "}") int readQueueCapacity) {
        if (budget.isNegative() || budget.isZero() || budget.compareTo(Duration.ofSeconds(30))>0
                || idle.isNegative() || idle.isZero()) throw new IllegalArgumentException("Invalid OTLP read budget");
        if (readQueueCapacity < 0 || readQueueCapacity > MAX_READ_QUEUE_CAPACITY)
            throw new IllegalArgumentException("OTLP read queue capacity must be between 0 and " + MAX_READ_QUEUE_CAPACITY);
        this.readQueueCapacity = readQueueCapacity;
        this.ledger=ledger; budgetNanos=budget.toNanos();
        boundDemo = !demoDirectory.isBlank();
        long containerIdle=Math.min(idle.toNanos(),TimeUnit.SECONDS.toNanos(10));
        // Respond before the container closes an idle socket. Never extend its original budget.
        idleNanos=containerIdle-Math.min(TimeUnit.SECONDS.toNanos(1),containerIdle/4);
        deadlines.scheduleAtFixedRate(this::expire,100,100,TimeUnit.MILLISECONDS);
    }
    @Override protected boolean shouldNotFilterAsyncDispatch() { return false; }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        String path=request.getRequestURI().substring(request.getContextPath().length());
        return !"POST".equals(request.getMethod()) || !PATHS.contains(path);
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        if(request.getAttribute(BODY) instanceof ReceivedBody received) {
            chain.doFilter(new ReplayRequest(request,received.bytes()),response); return;
        }
        String signal=request.getRequestURI().substring(request.getRequestURI().lastIndexOf('/')+1);
        boolean demoTrace = boundDemo && "traces".equals(signal);
        int maxBytes = demoTrace ? ProcessDemoAdmission.MAX_BODY_BYTES : OtlpProtobufDecoder.MAX_BODY_BYTES;
        if(request.getContentLengthLong()>maxBytes) {
            reject(request,response,signal,413,"OTLP_BODY_LIMIT"); return;
        }
        String encoding=request.getHeader("Content-Encoding"); boolean gzip="gzip".equalsIgnoreCase(encoding);
        if(encoding!=null && !encoding.isBlank() && !gzip && !"identity".equalsIgnoreCase(encoding)) {
            reject(request,response,signal,415,"OTLP_CONTENT_ENCODING_UNSUPPORTED"); return;
        }
        if(!request.isAsyncSupported()) {
            reject(request,response,signal,503,"OTLP_ASYNC_REQUIRED"); return;
        }
        if (demoTrace && !demoTraces.tryAcquire()) {
            reject(request,response,signal,503,"OTLP_READ_BUSY"); return;
        }
        Pending pending;
        try {
            pending = new Pending(request,response,signal,gzip,maxBytes,demoTrace);
        } catch (RuntimeException failure) {
            if (demoTrace) demoTraces.release();
            throw failure;
        }
        boolean start=false, busy=false;
        synchronized(admission) {
            if(closed) busy=true;
            else if(active<MAX_ACTIVE_READS) { active++; pending.active=true; start=true; }
            else if(queue.size()<readQueueCapacity) queue.addLast(pending);
            else busy=true;
            live.add(pending);
        }
        if(busy) pending.fail(503,"OTLP_READ_BUSY");
        else if(start) pending.start();
    }
    private void expire() {
        long now=System.nanoTime();
        for(var pending:live) if(now-pending.created>=budgetNanos
                || (pending.active && now-pending.lastRead>=idleNanos)) pending.fail(408,"OTLP_BODY_TIMEOUT");
    }
    private void release(Pending pending) {
        if(!pending.released.compareAndSet(false,true)) return;
        live.remove(pending); Pending next=null;
        synchronized(admission) {
            if(pending.active) active--; else queue.remove(pending);
            if(!closed && active<MAX_ACTIVE_READS) while(!queue.isEmpty()) {
                var candidate=queue.removeFirst();
                if(candidate.done.get()) continue;
                active++; candidate.active=true; candidate.lastRead=System.nanoTime(); next=candidate; break;
            }
        }
        if(next!=null) next.start();
    }
    int activeReads() { synchronized(admission) { return active; } }
    int queuedReads() { synchronized(admission) { return queue.size(); } }
    private void reject(HttpServletRequest request,HttpServletResponse response,String signal,int status,String reason)
            throws IOException {
        ledger.record(null,"otlp."+signal,reason,null);
        response.setHeader("Connection","close"); OtlpProtocolError.write(request,response,status,reason);
    }
    private static boolean timedOut(Throwable failure) {
        for(int i=0;failure!=null && i<16;i++,failure=failure.getCause())
            if(failure instanceof InterruptedIOException) return true;
        return false;
    }
    private final class Pending implements ReadListener,AsyncListener {
        final HttpServletRequest request; final HttpServletResponse response; final String signal; final boolean gzip;
        final AsyncContext async; final long created=System.nanoTime(); volatile long lastRead=created;
        final AtomicBoolean done=new AtomicBoolean(),released=new AtomicBoolean(),demoReleased=new AtomicBoolean();
        final int maxBytes;
        final boolean demoTrace;
        final ByteArrayOutputStream wire=new ByteArrayOutputStream();
        volatile boolean active; ServletInputStream input;
        Pending(HttpServletRequest request,HttpServletResponse response,String signal,boolean gzip,
                int maxBytes, boolean demoTrace) {
            this.request=request; this.response=response; this.signal=signal; this.gzip=gzip;
            this.maxBytes=maxBytes; this.demoTrace=demoTrace;
            async=request.startAsync(request,response);
            async.setTimeout(TimeUnit.NANOSECONDS.toMillis(budgetNanos)); async.addListener(this);
        }
        void start() {
            if(done.get()) { release(this); return; }
            try { input=request.getInputStream(); input.setReadListener(this); }
            catch(IOException | RuntimeException failure) { onError(failure); }
        }
        @Override public void onDataAvailable() throws IOException {
            byte[] buffer=new byte[8192];
            while(!done.get() && input.isReady() && !input.isFinished()) {
                int count=input.read(buffer);
                if(count<0) break;
                if(count==0) return;
                lastRead=System.nanoTime();
                if(wire.size()+count>maxBytes) { fail(413,"OTLP_BODY_LIMIT"); return; }
                wire.write(buffer,0,count);
            }
        }
        @Override public void onAllDataRead() {
            if(done.get()) return;
            try {
                byte[] bytes=wire.toByteArray();
                if(gzip) {
                    var expanded=new ByteArrayOutputStream();
                    try(var stream=new GZIPInputStream(new ByteArrayInputStream(bytes))) {
                        byte[] buffer=new byte[8192]; int count;
                        while((count=stream.read(buffer))!=-1) {
                            if(expanded.size()+count>maxBytes) { fail(413,"OTLP_BODY_LIMIT"); return; }
                            expanded.write(buffer,0,count);
                        }
                    }
                    bytes=expanded.toByteArray();
                }
                if(done.compareAndSet(false,true)) {
                    request.setAttribute(BODY,new ReceivedBody(bytes));
                    release(this);
                    try { async.dispatch(); }
                    catch(RuntimeException dispatchFailure) { rejectAndComplete(503,"OTLP_DISPATCH_FAILED"); }
                }
            } catch(IOException | RuntimeException failure) { onError(failure); }
        }
        @Override public void onError(Throwable failure) {
            fail(timedOut(failure)?408:400,timedOut(failure)?"OTLP_BODY_TIMEOUT":"INVALID_OTLP_BODY");
        }
        void fail(int status,String reason) {
            if(!done.compareAndSet(false,true)) return;
            rejectAndComplete(status,reason);
        }
        private void rejectAndComplete(int status,String reason) {
            try { reject(request,response,signal,status,reason); }
            catch(IOException | RuntimeException ignored) { /* disconnected/closed client; reason already recorded */ }
            finally {
                release(this);
                releaseDemo();
                try { async.complete(); }
                catch(IllegalStateException alreadyCompleted) { /* container already owns completion */ }
            }
        }
        @Override public void onTimeout(AsyncEvent event) { fail(408,"OTLP_BODY_TIMEOUT"); }
        @Override public void onError(AsyncEvent event) { onError(event.getThrowable()); }
        @Override public void onComplete(AsyncEvent event) {
            if(done.compareAndSet(false,true)) release(this);
            releaseDemo();
        }
        private void releaseDemo() {
            if (demoTrace && demoReleased.compareAndSet(false,true)) demoTraces.release();
        }
        @Override public void onStartAsync(AsyncEvent event) { }
    }
    private record ReceivedBody(byte[] bytes) { }
    private static final class ReplayRequest extends HttpServletRequestWrapper {
        private final byte[] bytes;
        ReplayRequest(HttpServletRequest request,byte[] bytes) { super(request); this.bytes=bytes; }
        @Override public int getContentLength() { return bytes.length; }
        @Override public long getContentLengthLong() { return bytes.length; }
        @Override public String getHeader(String name) {
            if("Content-Encoding".equalsIgnoreCase(name)) return null;
            if("Content-Length".equalsIgnoreCase(name)) return Integer.toString(bytes.length);
            return super.getHeader(name);
        }
        @Override public Enumeration<String> getHeaders(String name) {
            if("Content-Encoding".equalsIgnoreCase(name)) return Collections.emptyEnumeration();
            if("Content-Length".equalsIgnoreCase(name)) return Collections.enumeration(List.of(Integer.toString(bytes.length)));
            return super.getHeaders(name);
        }
        @Override public Enumeration<String> getHeaderNames() {
            return Collections.enumeration(Collections.list(super.getHeaderNames()).stream()
                    .filter(name->!"Content-Encoding".equalsIgnoreCase(name)).toList());
        }
        @Override public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(bytes),StandardCharsets.UTF_8));
        }
        @Override public ServletInputStream getInputStream() {
            var input=new ByteArrayInputStream(bytes);
            return new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public int read(byte[] buffer,int offset,int length) { return input.read(buffer,offset,length); }
                @Override public boolean isFinished() { return input.available()==0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) {
                    Objects.requireNonNull(listener);
                    try { if(isFinished()) listener.onAllDataRead(); else listener.onDataAvailable(); }
                    catch(IOException failure) { listener.onError(failure); }
                }
            };
        }
    }
    @PreDestroy @Override public void close() {
        closed=true; deadlines.shutdownNow();
        for(var pending:List.copyOf(live)) pending.fail(503,"OTLP_READ_SHUTDOWN");
    }
}
