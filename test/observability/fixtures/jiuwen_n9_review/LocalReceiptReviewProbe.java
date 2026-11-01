import java.nio.file.*;import java.time.*;import java.sql.*;import java.util.*;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.*;
import com.openjiuwen.service.app.input.RootInputInvocation;
import com.openjiuwen.service.spec.dto.*;import com.openjiuwen.service.spec.spi.*;
public class LocalReceiptReviewProbe {
 static ServeRequest req(){var r=new ServeRequest();r.setConversationId("owned-review");r.setMessages(List.of(Map.of("role","user","content","probe")));return r;}
 static long rows(Path p)throws Exception{try(var c=DriverManager.getConnection("jdbc:sqlite:"+p);var s=c.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM session_event_outbox")){r.next();return r.getLong(1);}}
 public static void main(String[] args)throws Exception{
  Path dir=Path.of(args[0]);Files.createDirectories(dir);
  for(String code:List.of("HTTP_401","HTTP_400")){
   Path db=dir.resolve(code+"-"+UUID.randomUUID()+".db");
   try(var box=new SessionEventOutbox(db,"review-owner",(id,p,b)->new SessionEventTransport.DeliveryReceipt(SessionEventTransport.Disposition.REJECTED,null,code),Clock.systemUTC(),Duration.ZERO,Duration.ZERO)){
    var r=req();r.setInputTurnContext(new InputTurnBoundaryFactory("review-owner",box,Clock.systemUTC()));
    var in=RootInputInvocation.begin(r);in.completed(new QueryResponse(Map.of("content","done"),r.getConversationId()));in.finish(false);
    var before=r.getInputSettlementReceipt();if(before==null||before.sequence()<1)throw new AssertionError("local receipt missing before delivery");
    box.retryPending(true,1);
    if(!before.equals(r.getInputSettlementReceipt())||rows(db)!=1)throw new AssertionError("delivery failure changed durable receipt");
    System.out.println(code+"_LOCAL_RECEIPT_INDEPENDENT=PASS");
   }
  }
  for(boolean afterAppend:List.of(false,true)){
   Path db=dir.resolve("fault-"+UUID.randomUUID()+".db");
   try(var box=new SessionEventOutbox(db,"review-owner",(id,p,b)->new SessionEventTransport.DeliveryReceipt(SessionEventTransport.Disposition.RETRYABLE,null,"OWNED_OFFLINE"),Clock.systemUTC(),Duration.ZERO,Duration.ZERO)){
    var factory=new InputTurnBoundaryFactory("review-owner",box,Clock.systemUTC());var r=req();var original=factory.open(r);
    var order=new ArrayList<String>();
    r.setInputTurnContext(new ServeInputBoundary(){
     public Object context(){return original.context();}public Map<String,Object> snapshot(){return original.snapshot();}
     public Map<String,Object> freeze(ServeRootResult x){order.add("freeze");return original.freeze(x);}
     public QueryStreamObserver observe(QueryStreamObserver s){return original.observe(s);}public void finish(ServeRootResult x){finishDurably(x);}
     public ServeInputSettlementReceipt finishDurably(ServeRootResult x){order.add("append");if(afterAppend)original.finishDurably(x);throw new NoClassDefFoundError("OWNED_INJECTED_LINKAGE_FAILURE");}
    });
    r.setInputSettlementPersistence(new ServeInputSettlementPersistence(){
     public void frozen(Map<String,Object> s){order.add("persist-intent");}
     public void committed(Map<String,Object> s,ServeInputSettlementReceipt x){order.add("commit-receipt");}
    });
    var in=RootInputInvocation.begin(r);in.completed(new QueryResponse(Map.of("content","done"),r.getConversationId()));
    try{in.finish(false);throw new AssertionError("injected error did not escape");}catch(NoClassDefFoundError expected){}
    if(!order.equals(List.of("freeze","persist-intent","append"))||r.getInputSettlementReceipt()!=null)throw new AssertionError("unexpected fault boundary");
    if(rows(db)!=(afterAppend?1:0))throw new AssertionError("wrong append fault point");
    var restored=factory.restore(req(),r.getInputBoundarySnapshot());var receipt=restored.retrySettlement();
    if(receipt.sequence()!=1||rows(db)!=1)throw new AssertionError("retry duplicated settlement");
    System.out.println((afterAppend?"POST_APPEND_ACK_LOSS":"PRE_APPEND_LINKAGE_FAULT")+"_FROZEN_RECOVERY_ONCE=PASS");
   }
  }
 }
}