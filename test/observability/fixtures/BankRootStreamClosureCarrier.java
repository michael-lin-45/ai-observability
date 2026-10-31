import com.fasterxml.jackson.databind.ObjectMapper;
import com.openjiuwen.example.bankintent.agent.*;
import com.openjiuwen.harness.deep_agent.DeepAgent;
import com.openjiuwen.service.adapters.agentcore.ext.agentfw.JiuwenCoreAgentExtHandler;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.session.*;
import com.openjiuwen.service.app.autoconfigure.*;
import com.openjiuwen.service.app.controller.a2a.client.RemoteAgentCaller;
import com.openjiuwen.service.app.controller.query.QueryMvcController;
import com.openjiuwen.service.app.input.RootInputInvocation;
import com.openjiuwen.service.app.lifecycle.ActiveStreamRegistry;
import com.openjiuwen.service.app.orchestrator.A2AEnabledServeOrchestrator;
import com.openjiuwen.service.spec.dto.*;
import com.openjiuwen.service.spec.spi.*;
import com.sun.net.httpserver.HttpServer;
import org.a2aproject.sdk.server.tasks.InMemoryTaskStore;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Original Root HTTP stack. Only protocol responses and public boundary faults are controlled. */
public final class BankRootStreamClosureCarrier {
    static final ObjectMapper JSON = new ObjectMapper();
    static State state;
    static final class Check extends IllegalStateException { Check(String code) { super(code); } }
    static void require(boolean condition,String code) { if(!condition)throw new Check(code); }
    public static void main(String[] args) {
        try {run(args);} catch(Throwable error) {
            System.err.println("OWNED_ROOT_CLOSURE_FAILED:"+error.getClass().getSimpleName()
                    +(error instanceof Check?":"+error.getMessage():""));
            error.printStackTrace();System.exit(1);
        }
    }
    static String input(int ordinal) { return "owned-input-"+state.nonce+"-"+ordinal; }
    static String answer(int ordinal) { return "owned-answer-"+state.nonce+"-"+ordinal; }
    static int ordinal(ServeRequest request) {
        String text=request.lastUserQuery();
        for(int i=1;i<=4;i++)if(input(i).equals(text))return i;
        throw new Check("UNEXPECTED_ROOT_INPUT");
    }
    static void trace(String phase,ServeRequest request,Map<String,?> fields) {
        var row=new LinkedHashMap<String,Object>();row.put("phase",phase);row.put("ordinal",ordinal(request));
        row.put("nano",System.nanoTime());row.put("thread",Thread.currentThread().getName());row.putAll(fields);state.timeline.add(row);
    }
    static final class State {
        final Path root;final String mode,nonce;final DeepAgent agent;
        final JiuwenCoreAgentExtHandler handler;final SessionEventOutbox outbox;
        final ConcurrentLinkedQueue<Map<String,Object>> timeline=new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<Map<String,Object>> providers=new ConcurrentLinkedQueue<>();
        final CountDownLatch barrierReady=new CountDownLatch(1),release=new CountDownLatch(1),returned=new CountDownLatch(4);
        final CountDownLatch[] returnedEach={new CountDownLatch(1),new CountDownLatch(1),new CountDownLatch(1),new CountDownLatch(1)};
        final AtomicInteger requests=new AtomicInteger(),deliveries=new AtomicInteger(),delegations=new AtomicInteger();
        A2AEnabledServeOrchestrator original;
        State(Path root,String mode,String nonce,int port) {
            this.root=root;this.mode=mode;this.nonce=nonce;
            agent=BankDemoAgentFactory.create(new BankAgentDefinition("owned-root-agent","OwnedRoot","Owned protocol model",
                    "Reply directly",root.resolve("agent").toString(),false),List.of(),List.of(),
                    new BankAgentRuntimeOptions(2,30,Map.of("model","owned-model"),Map.of("provider","OpenAI",
                            "api_key","unused-owned-key","api_base","http://127.0.0.1:"+port+"/v1","max_retries",0)));
            handler=new JiuwenCoreAgentExtHandler(agent);
            outbox=new SessionEventOutbox(root.resolve("root-outbox.db"),"owned-root-closure",(id,producer,body)->{
                deliveries.incrementAndGet();throw new Check("WORKER_MUST_NOT_RUN");
            },Clock.systemUTC(),Duration.ZERO,Duration.ZERO);
        }
    }
    @Configuration(proxyBeanMethods=false)
    @EnableAutoConfiguration(exclude={AgentServiceAutoConfiguration.class,A2AAutoConfiguration.class})
    @Import(QueryMvcController.class)
    static class App {
        @Bean ObjectMapper objectMapper() { return JSON; }
        @Bean AgentHandler agentHandler() { return state.handler; }
        @Bean(destroyMethod="close") SessionEventOutbox outbox() { return state.outbox; }
        @Bean ServeInputBoundaryFactory boundary() {
            var original=new InputTurnBoundaryFactory("owned-root-closure",state.outbox,Clock.systemUTC(),false,false);
            return new ServeInputBoundaryFactory() {
                public ServeInputBoundary open(ServeRequest request) {return observe(request,original.open(request));}
                public ServeInputBoundary restore(ServeRequest request,Map<String,Object> snapshot) {return observe(request,original.restore(request,snapshot));}
            };
        }
        @Bean ServeOrchestrator orchestrator(ServeInputBoundaryFactory boundary) {
            RemoteAgentCaller remote=(call,sink)->{state.delegations.incrementAndGet();throw new Check("NO_REMOTE_DELEGATION");};
            state.original=new A2AEnabledServeOrchestrator(state.handler,new InMemoryTaskStore(),remote,
                    new ActiveStreamRegistry(),"owned-root-agent",1,4,30);
            state.original.setInputBoundaryFactory(boundary);
            return new ServeOrchestrator() {
                public QueryResponse query(ServeRequest request) {
                    trace("ROOT_ENTER",request,Map.of("stream",false));
                    try{return state.original.query(request);}finally{rootReturned(request);}
                }
                public void streamQuery(ServeRequest request,QueryStreamObserver observer) {
                    trace("ROOT_ENTER",request,Map.of("stream",true));
                    try{state.original.streamQuery(request,observer);}finally{rootReturned(request);}
                }
                public void cancelActive(String sid){state.original.cancelActive(sid);}
                public void resetConversation(String sid){state.original.resetConversation(sid);}
            };
        }
    }
    static void rootReturned(ServeRequest request) {
        var receipt=request.getInputSettlementReceipt();var row=new LinkedHashMap<String,Object>();
        row.put("failed",request.isInputSettlementFailed());row.put("hasReceipt",receipt!=null);
        if(receipt!=null){row.put("eventId",receipt.eventId());row.put("sequence",receipt.sequence());}
        trace("ROOT_RETURN",request,row);state.returned.countDown();state.returnedEach[ordinal(request)-1].countDown();
    }
    static ServeInputBoundary observe(ServeRequest request,ServeInputBoundary original) {
        trace("BOUNDARY_OPEN",request,Map.of("turn",original.snapshot().get("turn_id")));
        return new ServeInputBoundary() {
            public Object context(){return original.context();}
            public Map<String,Object> snapshot(){return original.snapshot();}
            public QueryStreamObserver observe(QueryStreamObserver downstream) {
                return original.observe(new QueryStreamObserver() {
                    public void onNext(QueryChunk chunk){trace("CHUNK",request,Map.of("type",chunk.getType()));downstream.onNext(chunk);}
                    public void onError(Throwable error){trace("OBSERVER_ERROR",request,Map.of("errorType",error.getClass().getName()));downstream.onError(error);}
                    public void onComplete(){trace("OBSERVER_COMPLETE",request,Map.of());downstream.onComplete();}
                    public boolean isCancelled(){return downstream.isCancelled();}
                    public boolean isExecutionCancelled(){return downstream.isExecutionCancelled();}
                    public ServeRootState executionOutcome(){return downstream.executionOutcome();}
                });
            }
            public Map<String,Object> freeze(ServeRootResult result) {
                var snapshot=original.freeze(result);trace("FROZEN",request,Map.of("state",result.state().name()));return snapshot;
            }
            public void finish(ServeRootResult result){finishDurably(result);}
            public ServeInputSettlementReceipt finishDurably(ServeRootResult result) {
                trace("APPEND_ENTER",request,Map.of("state",result.state().name()));
                if(ordinal(request)==4&&state.mode.equals("append-barrier")){
                    state.barrierReady.countDown();
                    try{require(state.release.await(30,TimeUnit.SECONDS),"APPEND_BARRIER_TIMEOUT");}
                    catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new Check("APPEND_BARRIER_INTERRUPTED");}
                }
                if(ordinal(request)==4&&state.mode.equals("append-failure")){
                    trace("APPEND_INJECTED_FAILURE",request,Map.of());throw new Check("OWNED_DURABLE_FAILURE");
                }
                var receipt=original.finishDurably(result);trace("APPEND_DURABLE",request,Map.of("eventId",receipt.eventId(),"sequence",receipt.sequence()));return receipt;
            }
            public ServeInputSettlementReceipt retrySettlement(){return original.retrySettlement();}
        };
    }
    static List<Map<String,Object>> rows()throws Exception {
        var rows=new ArrayList<Map<String,Object>>();
        try(var db=DriverManager.getConnection("jdbc:sqlite:"+state.root.resolve("root-outbox.db"));
            var statement=db.createStatement();var result=statement.executeQuery("SELECT * FROM session_event_outbox ORDER BY sequence_no")) {
            while(result.next()){
                var stable=new LinkedHashMap<String,Object>();var meta=result.getMetaData();for(int column=1;column<=meta.getColumnCount();column++)stable.put(meta.getColumnLabel(column),result.getObject(column));
                String raw=result.getString("event_json");var row=new LinkedHashMap<String,Object>();row.put("eventId",result.getString("event_id"));row.put("sid",result.getString("session_id"));row.put("sequence",result.getLong("sequence_no"));
                row.put("status",result.getString("status"));row.put("attempt",result.getInt("attempt"));row.put("event",JSON.readTree(raw));row.put("eventJsonSha256",sha(raw.getBytes(StandardCharsets.UTF_8)));row.put("stableColumns",stable);rows.add(row);
            }
        }
        return rows;
    }
    static void run(String[] args)throws Exception {
        require(args.length==1,"ONE_CONFIG");var config=new Properties();try(var in=Files.newInputStream(Path.of(args[0]))){config.load(in);}
        Path root=Path.of(config.getProperty("ownedRoot")).toRealPath();String mode=config.getProperty("mode"),nonce=config.getProperty("nonce");
        require(Set.of("healthy","append-barrier","append-failure").contains(mode),"MODE");require(UUID.fromString(nonce).toString().equals(nonce),"NONCE");
        Path receipt=Path.of(config.getProperty("receipt")).toAbsolutePath().normalize();require(receipt.getParent().equals(root)&&!Files.exists(receipt),"NEW_OWNED_RECEIPT");
        var executor=Executors.newCachedThreadPool();var provider=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);provider.setExecutor(executor);
        provider.createContext("/v1/chat/completions",exchange->{
            try{
                var request=JSON.readTree(exchange.getRequestBody().readAllBytes());int ordinal=state.requests.incrementAndGet();
                String lastUser="";for(var message:request.path("messages"))if(message.path("role").asText().equals("user"))lastUser=message.path("content").isTextual()?message.path("content").textValue():message.path("content").toString();
                require(ordinal<=4&&lastUser.contains(input(ordinal)),"ACTUAL_PROVIDER_INPUT");boolean stream=request.path("stream").asBoolean(false);
                state.providers.add(Map.of("ordinal",ordinal,"stream",stream,"input",input(ordinal),"answer",answer(ordinal),"lastUserSha256",sha(lastUser.getBytes(StandardCharsets.UTF_8))));
                var message=JSON.createObjectNode().put("role","assistant").put("content",answer(ordinal));
                var value=JSON.createObjectNode().put("id","owned-"+ordinal).put("object","chat.completion").put("created",1).put("model","owned-model");
                value.putArray("choices").addObject().put("index",0).set("message",message);((com.fasterxml.jackson.databind.node.ObjectNode)value.path("choices").get(0)).put("finish_reason","stop");
                String body;
                if(stream){
                    var part=JSON.createObjectNode().put("id","owned-"+ordinal).put("object","chat.completion.chunk").put("created",1).put("model","owned-model");
                    part.putArray("choices").addObject().put("index",0).set("delta",JSON.createObjectNode().put("content",answer(ordinal)));
                    body="data: "+JSON.writeValueAsString(part)+"\n\n";
                    ((com.fasterxml.jackson.databind.node.ObjectNode)part.path("choices").get(0)).put("finish_reason","stop").set("delta",JSON.createObjectNode());
                    body+="data: "+JSON.writeValueAsString(part)+"\n\ndata: [DONE]\n\n";
                }else body=JSON.writeValueAsString(value);
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type",stream?"text/event-stream":"application/json");exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);
            }catch(Throwable error){exchange.sendResponseHeaders(500,-1);}finally{exchange.close();}
        });
        provider.start();int modelPort=provider.getAddress().getPort(),port=-1;
        var responses=new ArrayList<Map<String,Object>>();var evidence=new LinkedHashMap<String,Object>();
        try{
            state=new State(root,mode,nonce,modelPort);
            try(var app=new SpringApplicationBuilder(App.class).run("--server.address=127.0.0.1","--server.port=0","--spring.main.banner-mode=off","--logging.level.root=WARN")){
                try {
                port=((WebServerApplicationContext)app).getWebServer().getPort();require(app.getBean(AgentHandler.class)==state.handler,"ORIGINAL_HANDLER_IDENTITY");
                var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
                require(rows().isEmpty(),"EMPTY_OWNED_OUTBOX");
                for(int ordinal=1;ordinal<=4;ordinal++){
                    if(ordinal==4&&!mode.equals("healthy")){
                        for(int previous=0;previous<3;previous++)require(state.returnedEach[previous].await(10,TimeUnit.SECONDS),"PREFIX_ROOT_RETURNED");
                        var prefix=rows();require(prefix.size()==3,"PREFIX_THREE_COMMITTED");evidence.put("prefixBeforeFourth",prefix);evidence.put("prefixSnapshotNano",System.nanoTime());
                    }
                    boolean stream=ordinal>2;
                    var payload=Map.of("message",input(ordinal),"conversation_id",nonce,"stream",stream);
                    var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/v1/query")).timeout(Duration.ofSeconds(45))
                            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload))).build();
                    var response=client.send(request,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    responses.add(Map.of("ordinal",ordinal,"http",response.statusCode(),"stream",stream,"body",response.body(),"eofNano",System.nanoTime(),"contentType",response.headers().firstValue("Content-Type").orElse("")));
                    require(response.statusCode()==200&&response.body().contains(answer(ordinal)),"ACTUAL_ROOT_REPLY");
                    for(int other=1;other<=4;other++)if(other!=ordinal)require(!response.body().contains(answer(other)),"CROSS_TURN_REPLY");
                }
                if(mode.equals("append-barrier")){
                    require(state.barrierReady.await(10,TimeUnit.SECONDS),"BARRIER_REACHED");var before=rows();require(before.size()==3,"BARRIER_NOT_DURABLE_YET");evidence.put("rowsWhileBarrierHeld",before);state.release.countDown();
                }
                require(state.returned.await(30,TimeUnit.SECONDS),"ROOT_RETURNED_ALL_INPUTS");
                evidence.put("rows",rows());evidence.put("timeline",new ArrayList<>(state.timeline));evidence.put("providerRequests",new ArrayList<>(state.providers));evidence.put("responses",responses);
                require(state.requests.get()==4&&state.delegations.get()==0&&state.deliveries.get()==0,"NO_REEXECUTION_OR_DELIVERY");
                require(rows().size()==(mode.equals("append-failure")?3:4),"EXACT_ROOT_SETTLEMENTS");
                var origins=new LinkedHashMap<String,Object>();
                for(var type:List.of(QueryMvcController.class,A2AEnabledServeOrchestrator.class,RootInputInvocation.class,JiuwenCoreAgentExtHandler.class,
                        com.openjiuwen.service.adapters.agentcore.agentfw.JiuwenCoreAgentHandler.class,InputTurnBoundaryFactory.class,SessionEventOutbox.class,
                        BankDemoAgentFactory.class,DeepAgent.class,com.openjiuwen.core.foundation.llm.Model.class)){
                    Path artifact=Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
                    try(var in=type.getResourceAsStream("/"+type.getName().replace('.','/')+".class")){origins.put(type.getName(),Map.of("artifact",artifact.toString(),"artifactSha256",Files.isRegularFile(artifact)?sha(Files.readAllBytes(artifact)):"DIRECTORY","classSha256",sha(in.readAllBytes())));}
                }
                evidence.put("origins",origins);
                }finally{state.release.countDown();}
            }
        }finally{
            if(state!=null){state.release.countDown();if(state.original!=null)state.original.stopDispatching();state.agent.close();state.outbox.close();}
            provider.stop(0);executor.shutdownNow();require(executor.awaitTermination(10,TimeUnit.SECONDS),"PROVIDER_EXECUTOR_CLOSED");
        }
        for(int value:List.of(port,modelPort))try(var socket=new java.net.Socket()){
            boolean open=false;try{socket.connect(new InetSocketAddress("127.0.0.1",value),300);open=true;}catch(java.io.IOException closed){}require(!open,"OWNED_PORT_CLOSED");
        }
        evidence.put("pid",ProcessHandle.current().pid());evidence.put("mode",mode);evidence.put("nonce",nonce);evidence.put("rootPort",port);evidence.put("modelPort",modelPort);
        Files.write(receipt,JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(evidence),StandardOpenOption.CREATE_NEW);System.out.println("OWNED_ROOT_CLOSURE_COMPLETE");
    }
    static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
}
