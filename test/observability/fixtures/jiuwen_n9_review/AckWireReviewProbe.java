import java.lang.reflect.Method;

import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.HttpSessionEventTransport;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.SessionEventTransport;

/** Isolated parser controls; this does not send events or prove a deployed backend response. */
public final class AckWireReviewProbe {
    public static void main(String[] args) throws Exception {
        Method parser = HttpSessionEventTransport.class.getDeclaredMethod(
                "parseReceipt", String.class, String.class);
        parser.setAccessible(true);
        String id = "owned-review-event";
        String accepted = "{\"code\":\"SESSION_EVENT_ACCEPTED\",\"data\":{"
                + "\"event_id\":\"owned-review-event\",\"ingest_status\":\"ACCEPTED\"}}";
        String duplicate = "{\"code\":\"SESSION_EVENT_DUPLICATE\",\"data\":{"
                + "\"event_id\":\"owned-review-event\",\"ingest_status\":\"DUPLICATE\"}}";
        assertDisposition(parser, id, accepted, SessionEventTransport.Disposition.ACCEPTED);
        assertDisposition(parser, id, duplicate, SessionEventTransport.Disposition.DUPLICATE);
        assertDisposition(parser, "different-event", accepted, SessionEventTransport.Disposition.RETRYABLE);
        System.out.println("DECLARED_ACK_WIRE_ACCEPT_DUPLICATE_AND_ID_MISMATCH=PASS");
    }

    private static void assertDisposition(Method parser, String id, String body,
            SessionEventTransport.Disposition expected) throws Exception {
        var result = (SessionEventTransport.DeliveryReceipt) parser.invoke(null, id, body);
        if (result.disposition() != expected) {
            throw new AssertionError("Unexpected receipt disposition: " + result.disposition());
        }
    }
}
