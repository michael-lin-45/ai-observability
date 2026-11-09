package com.observability.openjiuwen;

import com.observability.metrics.MetricRejectionLedger;
import jakarta.servlet.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.*;
import java.io.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;
import static org.assertj.core.api.Assertions.*;

class OtlpBodyLimitFilterTest {
    final MetricRejectionLedger ledger=MetricRejectionLedger.memoryOnly();
    final OtlpBodyLimitFilter filter=new OtlpBodyLimitFilter(ledger,Duration.ofSeconds(30));
    @AfterEach void close() { filter.close(); }

    static class Input extends ServletInputStream {
        final ByteArrayInputStream bytes; ReadListener listener; boolean ready=true; int reads;
        Input(byte[] bytes) { this.bytes=new ByteArrayInputStream(bytes); }
        @Override public boolean isReady() { return ready; }
        @Override public boolean isFinished() { return bytes.available()==0; }
        @Override public void setReadListener(ReadListener listener) { this.listener=listener; }
        @Override public int read() {
            if(!ready) throw new AssertionError("blocking read before isReady"); reads++; return bytes.read();
        }
        @Override public int read(byte[] target,int offset,int length) {
            if(!ready) throw new AssertionError("blocking read before isReady"); reads++; return bytes.read(target,offset,length);
        }
        void pump() throws IOException {
            if(listener!=null && ready) { listener.onDataAvailable(); if(isFinished()) listener.onAllDataRead(); }
        }
    }
    static class Request extends MockHttpServletRequest {
        final Input input;
        Request(String path,String type,byte[] body) {
            super("POST",path); input=new Input(body); setContentType(type); setContent(body); setAsyncSupported(true);
        }
        @Override public ServletInputStream getInputStream() { return input; }
    }
    Request request(String type,byte[] body) { return new Request("/v1/traces",type,body); }
    void roundTrip(Request request,MockHttpServletResponse response,FilterChain chain) throws Exception {
        filter.doFilter(request,response,chain); request.input.pump();
        if(request.isAsyncStarted() && ((MockAsyncContext)request.getAsyncContext()).getDispatchedPath()!=null) {
            request.setDispatcherType(DispatcherType.ASYNC); request.setAsyncStarted(false);
            filter.doFilter(request,response,chain);
        }
    }
    @ParameterizedTest @ValueSource(strings={"application/json","application/x-protobuf"})
    void aboveEightMiBRejectsBeforeDownstream(String type) throws Exception {
        var request=request(type,new byte[8*1024*1024+1]); var response=new MockHttpServletResponse();
        roundTrip(request,response,(req,res)->fail("oversize reached downstream"));
        assertThat(response.getStatus()).isEqualTo(413); assertThat(request.input.reads).isZero();
        assertThat(ledger.pendingCount("UNKNOWN","otlp.traces","OTLP_BODY_LIMIT")).isEqualTo(1);
    }
    @Test void exactLimitCanBeReadAndReplayedWithoutChangingBytes() throws Exception {
        byte[] bytes=new byte[8*1024*1024]; bytes[0]=17; bytes[bytes.length-1]=23;
        var called=new AtomicBoolean();
        roundTrip(request("application/x-protobuf",bytes),new MockHttpServletResponse(),(req,res)-> {
            assertThat(req.getInputStream().readAllBytes()).isEqualTo(bytes); called.set(true);
        });
        assertThat(called).isTrue(); assertThat(filter.activeReads()).isZero();
    }
    @Test void unknownLengthCannotBypassLimit() throws Exception {
        var request=new Request("/api/v1/logs","application/x-protobuf",new byte[8*1024*1024+1]) {
            @Override public long getContentLengthLong() { return -1; }
        };
        var response=new MockHttpServletResponse();
        roundTrip(request,response,(req,res)->fail("oversize reached downstream"));
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(ledger.pendingCount("UNKNOWN","otlp.logs","OTLP_BODY_LIMIT")).isEqualTo(1);
    }
    @Test void gzipIsDecodedOnceAndContentEncodingIsNotReappliedDownstream() throws Exception {
        byte[] bytes="{\"resourceSpans\":[]}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var request=request("application/json",gzip(bytes)); request.addHeader("Content-Encoding","gzip");
        var called=new AtomicBoolean();
        roundTrip(request,new MockHttpServletResponse(),(req,res)-> {
            var http=(jakarta.servlet.http.HttpServletRequest)req;
            assertThat(http.getHeader("Content-Encoding")).isNull();
            assertThat(http.getContentLengthLong()).isEqualTo(bytes.length);
            assertThat(http.getInputStream().readAllBytes()).isEqualTo(bytes); called.set(true);
        });
        assertThat(called).isTrue();
    }
    @Test void compressedBombStillObeysExpandedBodyLimit() throws Exception {
        var request=request("application/x-protobuf",gzip(new byte[8*1024*1024+1]));
        request.addHeader("Content-Encoding","gzip"); var response=new MockHttpServletResponse();
        roundTrip(request,response,(req,res)->fail("bomb reached downstream"));
        assertThat(response.getStatus()).isEqualTo(413);
    }
    @Test void boundDemoRejectsExpandedTraceBodyOverOneMiB() throws Exception {
        try (var demo = new OtlpBodyLimitFilter(ledger, Duration.ofSeconds(30), Duration.ofSeconds(10), "bound-run")) {
            var request = request("application/x-protobuf", gzip(new byte[1024 * 1024 + 1]));
            request.addHeader("Content-Encoding", "gzip");
            var response = new MockHttpServletResponse();
            demo.doFilter(request, response, (req, res) -> fail("oversize reached downstream"));
            request.input.pump();
            assertThat(response.getStatus()).isEqualTo(413);
        }
    }
    @Test void boundDemoRetainsTwoRequestPermitsUntilAsyncResponseCompletion() throws Exception {
        try (var demo = new OtlpBodyLimitFilter(ledger, Duration.ofSeconds(30), Duration.ofSeconds(10), "bound-run")) {
            var first = request("application/json", new byte[]{1});
            var second = request("application/json", new byte[]{1});
            FilterChain chain = (req, res) -> fail("test does not redispatch to the controller");
            for (var request : List.of(first, second)) {
                demo.doFilter(request, new MockHttpServletResponse(), chain);
                request.input.pump();
            }
            var overflow = new MockHttpServletResponse();
            demo.doFilter(request("application/json", new byte[]{1}), overflow, chain);
            assertThat(overflow.getStatus()).isEqualTo(503);
            first.getAsyncContext().complete();
            var accepted = request("application/json", new byte[]{1});
            demo.doFilter(accepted, new MockHttpServletResponse(), chain);
            assertThat(accepted.isAsyncStarted()).isTrue();
            accepted.getAsyncContext().complete();
            second.getAsyncContext().complete();
        }
    }
    @Test void notReadyInputNeverBlocksAnyCallerOrWorkerAndTotalTimeoutReleasesItsSlot() throws Exception {
        var request=request("application/x-protobuf",new byte[]{1}); request.input.ready=false;
        var response=new MockHttpServletResponse();
        try(var shortBudget=new OtlpBodyLimitFilter(ledger,Duration.ofMillis(150))) {
            long started=System.nanoTime();
            shortBudget.doFilter(request,response,(req,res)->fail("unread body reached downstream"));
            assertThat(Duration.ofNanos(System.nanoTime()-started)).isLessThan(Duration.ofSeconds(1));
            assertThat(request.isAsyncStarted()).isTrue(); assertThat(request.input.reads).isZero();
            long deadline=System.nanoTime()+Duration.ofSeconds(2).toNanos();
            while(shortBudget.activeReads()>0 && System.nanoTime()<deadline) Thread.sleep(10);
            assertThat(shortBudget.activeReads()).isZero(); assertThat(response.getStatus()).isEqualTo(408);
        }
        assertThat(ledger.pendingCount("UNKNOWN","otlp.traces","OTLP_BODY_TIMEOUT")).isEqualTo(1);
    }
    @Test void containerWrappedSocketTimeoutIsStillARecordedTimeout() throws Exception {
        var request=request("application/x-protobuf",new byte[]{1}); request.input.ready=false;
        var response=new MockHttpServletResponse();
        filter.doFilter(request,response,(req,res)->fail("aborted body reached downstream"));
        request.input.listener.onError(new org.apache.catalina.connector.ClientAbortException(new java.net.SocketTimeoutException()));
        assertThat(response.getStatus()).isEqualTo(408); assertThat(filter.activeReads()).isZero();
        assertThat(ledger.pendingCount("UNKNOWN","otlp.traces","OTLP_BODY_TIMEOUT")).isEqualTo(1);
    }
    @Test void admissionBoundsEightActiveEightQueuedAndRejectsTheSeventeenthWithoutReading() throws Exception {
        var requests=new ArrayList<Request>();
        for(int i=0;i<16;i++) {
            var request=request("application/x-protobuf",new byte[]{1}); request.input.ready=false; requests.add(request);
            filter.doFilter(request,new MockHttpServletResponse(),(req,res)->fail("unread reached downstream"));
        }
        assertThat(filter.activeReads()).isEqualTo(8); assertThat(filter.queuedReads()).isEqualTo(8);
        var extra=request("application/x-protobuf",new byte[]{1}); extra.input.ready=false;
        var response=new MockHttpServletResponse(); filter.doFilter(extra,response,(req,res)->fail("overflow reached downstream"));
        assertThat(response.getStatus()).isEqualTo(503); assertThat(extra.input.reads).isZero();
        requests.get(0).input.listener.onError(new IOException());
        assertThat(filter.activeReads()).isEqualTo(8); assertThat(filter.queuedReads()).isEqualTo(7);
        assertThat(requests.get(8).input.listener).isNotNull();
    }
    @Test void nonAsyncContainerFailsClosedInsteadOfResurrectingTheUnsafeWorkerReader() throws Exception {
        var request=request("application/x-protobuf",new byte[]{1}); request.setAsyncSupported(false);
        var response=new MockHttpServletResponse(); filter.doFilter(request,response,(req,res)->fail("unsafe reader fallback"));
        assertThat(response.getStatus()).isEqualTo(503); assertThat(request.input.reads).isZero();
    }
    @Test void failedAsyncDispatchIsACompletedRetryableErrorNotAHangingRequest() throws Exception {
        var request=new Request("/v1/traces","application/x-protobuf",new byte[]{1}) {
            @Override public AsyncContext startAsync(ServletRequest req,ServletResponse res) {
                var context=new MockAsyncContext(req,res) {
                    @Override public void dispatch() { throw new IllegalStateException("controlled container dispatch failure"); }
                };
                setAsyncContext(context); setAsyncStarted(true); return context;
            }
        };
        var response=new MockHttpServletResponse();
        filter.doFilter(request,response,(req,res)->fail("failed dispatch reached downstream"));
        request.input.pump();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(filter.activeReads()).isZero(); assertThat(request.isAsyncStarted()).isFalse();
        assertThat(ledger.pendingCount("UNKNOWN","otlp.traces","OTLP_DISPATCH_FAILED")).isEqualTo(1);
    }
    @Test void nonOtlpPathsAreNotConsumedByThisFilter() throws Exception {
        var request=new MockHttpServletRequest("POST","/api/v1/sessions/events");
        request.setContent(new byte[8*1024*1024+1]); var called=new AtomicBoolean();
        filter.doFilter(request,new MockHttpServletResponse(),(req,res)->called.set(true)); assertThat(called).isTrue();
    }
    static byte[] gzip(byte[] bytes) throws IOException {
        var output=new ByteArrayOutputStream(); try(var stream=new GZIPOutputStream(output)) { stream.write(bytes); }
        return output.toByteArray();
    }
}
