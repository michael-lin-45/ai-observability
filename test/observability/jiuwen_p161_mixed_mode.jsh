import java.nio.file.*;
import java.time.*;
import java.sql.*;
import java.net.*;
import java.util.*;
import com.openjiuwen.service.spec.dto.*;
import com.openjiuwen.service.spec.spi.*;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.*;

{
    Path database=Path.of(System.getenv("P161_MODE_SWITCH_DB"));
    String sid="owned-source-mode-rollback-"+UUID.randomUUID();
    String producer="mobile-bank-jiuwen-java-e2e";
    URI endpoint=URI.create(System.getenv("OBS_API_PROXY_TARGET")+"/api/v1/sessions/events");
    String token=System.getenv("OBS_E2E_INGEST_TOKEN");
    var strict=new HttpSessionEventTransport(endpoint,token,Duration.ofSeconds(10),true);
    try(var outbox=new SessionEventOutbox(database,producer,strict,Clock.systemUTC(),Duration.ZERO,Duration.ZERO)){
        var request=new ServeRequest();request.setConversationId(sid);request.setMessages(List.of(Map.of("role","user","content","dummy mode-switch control")));
        var boundary=new InputTurnBoundaryFactory(producer,outbox,Clock.systemUTC()).open(request);
        boundary.finish(new ServeRootResult(ServeRootState.WAITING_INPUT,new QueryResponse(Map.of("_interrupt",Map.of("message","请选择控制项")),sid),null));
        if(outbox.retryPending(true,10)!=1)throw new AssertionError("New waiting was not acknowledged");
    }
    var legacy=new HttpSessionEventTransport(endpoint,token,Duration.ofSeconds(10));
    try(var outbox=new SessionEventOutbox(database,producer,legacy,Clock.systemUTC(),Duration.ZERO,Duration.ZERO)){
        var bridge=new JavaSessionEventBridge(outbox,false);
        if(bridge.isInputTurnMode())throw new AssertionError("Source downgrade flag still enabled");
        bridge.recordTerminal(sid,null,SessionEventOutcome.COMPLETED,"old-mode-next-input",12,Map.of("input_summary","dummy legacy input","output_summary","dummy legacy complete"));
        if(outbox.retryPending(true,10)!=1)throw new AssertionError("Legacy next input was not acknowledged");
    }
    try(var connection=DriverManager.getConnection("jdbc:sqlite:"+database);var statement=connection.createStatement();var rows=statement.executeQuery("SELECT sequence_no,status,event_json FROM session_event_outbox ORDER BY sequence_no")){
        var json=new com.fasterxml.jackson.databind.ObjectMapper();int index=0;
        while(rows.next()){
            index++;var event=json.readTree(rows.getString(3));
            if(index>2 || rows.getLong(1)!=index || !"SENT".equals(rows.getString(2)) || !(index==1?"1.1":"1.0").equals(event.path("schema_version").asText()))throw new AssertionError("Mixed-mode durable identity/sequence changed");
        }
        if(index!=2)throw new AssertionError("Wrong mixed-mode event count");
    }
    System.out.println("P161_MIXED_MODE_PASS sessionId="+sid+" events=2");
}
/exit
