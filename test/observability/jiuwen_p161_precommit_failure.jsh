import java.nio.file.*;
import java.time.*;
import java.sql.*;
import java.util.*;
import com.openjiuwen.service.spec.dto.*;
import com.openjiuwen.service.spec.spi.*;
import com.openjiuwen.service.app.orchestrator.*;
import com.openjiuwen.service.app.lifecycle.*;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.*;

{
    Path database=Path.of(System.getenv("P161_PRECOMMIT_DB"));
    var outbox=new SessionEventOutbox(database,"owner",(id,producer,body)->{throw new AssertionError("No delivery before commit");},Clock.systemUTC(),Duration.ZERO,Duration.ZERO);
    outbox.close();
    var request=new ServeRequest();request.setConversationId("owned-precommit-input");
    request.setMessages(List.of(Map.of("role","user","content","dummy component input")));
    request.setInputTurnContext(new InputTurnBoundaryFactory("owner",outbox,Clock.systemUTC()));
    var executions=new java.util.concurrent.atomic.AtomicInteger();
    var handler=new AgentHandler(){
        public QueryResponse query(ServeRequest accepted){executions.incrementAndGet();return new QueryResponse(Map.of("content","business completed"),accepted.getConversationId());}
        public void streamQuery(ServeRequest accepted,QueryStreamObserver sink){throw new UnsupportedOperationException();}
    };
    var response=new DefaultServeOrchestrator(handler,new ActiveStreamRegistry()).query(request);
    if(executions.get()!=1 || !"business completed".equals(((Map<?,?>)response.getResult()).get("content")))throw new AssertionError("Telemetry failure changed business result");
    try(var connection=DriverManager.getConnection("jdbc:sqlite:"+database);var statement=connection.createStatement();var rows=statement.executeQuery("SELECT COUNT(*) FROM session_event_outbox")){
        if(!rows.next() || rows.getLong(1)!=0)throw new AssertionError("False reliable persistence/SENT after rejected first commit");
    }
    System.out.println("P161_PRECOMMIT_FAILURE_PASS executions=1 persisted=0 sent=0");
}
/exit
