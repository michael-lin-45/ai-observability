import com.bankdemo.jiuwen.result.BusinessResultAutoConfiguration;
import com.bankdemo.jiuwen.result.meter.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openjiuwen.example.bankintent.agent.*;
import com.openjiuwen.service.adapters.agentcore.ext.agentfw.JiuwenCoreAgentExtHandler;
import com.openjiuwen.service.adapters.agentcore.ext.autoconfigure.BankBusinessResultCaptureAutoConfiguration;
import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.resources.Resource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real original default Model/client and SDK. The local protocol server isolates external inference only. */
public final class BankModelMeterPipelineCarrier {
    public static void main(String[] args) {
        try {run(args);} catch(Throwable failure) {
            System.err.println("OWNED_MODEL_PIPELINE_FAILED:"+failure.getClass().getSimpleName()
                    +(failure instanceof Check ? ":"+failure.getMessage() : ""));System.exit(1);
        }
    }
    static void run(String[] args)throws Exception {
        require(args.length==1,"ONE_CONFIG");var config=new Properties();try(var input=Files.newInputStream(Path.of(args[0]))){config.load(input);}
        Path root=Path.of(config.getProperty("ownedRoot")).toRealPath(),receipt=Path.of(config.getProperty("receipt")).toAbsolutePath().normalize();
        require(receipt.getParent().equals(root)&&!Files.exists(receipt),"OWNED_NEW_RECEIPT");
        require(Set.of("true","false").contains(config.getProperty("enabled")),"EXACT_ENABLE_FLAG");boolean enabled=Boolean.parseBoolean(config.getProperty("enabled"));
        String entry=config.getProperty("entry","sync-then-model-stream");
        require(Set.of("sync-then-model-stream","full-agent-stream").contains(entry),"UNKNOWN_MODEL_PIPELINE_ENTRY");
        boolean fullAgentStream=entry.equals("full-agent-stream");
        String nonce=config.getProperty("nonce");require(UUID.fromString(nonce).toString().equals(nonce),"CANONICAL_NONCE");
        var json=new ObjectMapper();byte[] manifestBytes=Files.readAllBytes(Path.of(config.getProperty("manifest")));
        require(sha(manifestBytes).equals(config.getProperty("manifestSha256")),"MANIFEST_SHA");var manifest=json.readTree(manifestBytes);
        require(manifest.path("version").asText().equals("bank-model-meter-pipeline-input/v1"),"MANIFEST_VERSION");
        var artifacts=new LinkedHashMap<String,String>();for(var item:manifest.path("classpath")){
            Path file=Path.of(item.path("path").asText()).toRealPath();String digest=sha(Files.readAllBytes(file));
            require(digest.equals(item.path("sha256").asText())&&artifacts.put(file.toString(),digest)==null,"SEALED_CLASSPATH");
        }
        var globalTracer=GlobalOpenTelemetry.getTracerProvider();var globalMeter=GlobalOpenTelemetry.getMeterProvider();
        var providerResponses=new CopyOnWriteArrayList<Map<String,Object>>();var streamFlags=new CopyOnWriteArrayList<Boolean>();var calls=new AtomicInteger();var providerNanos=new AtomicLong();var executor=Executors.newCachedThreadPool();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.setExecutor(executor);
        server.createContext("/v1/chat/completions",exchange->{
            try {
                var request=json.readTree(exchange.getRequestBody().readAllBytes());int ordinal=calls.incrementAndGet();
                String expectedInput="owned-input-"+nonce+"-"+ordinal,responseMarker="owned-answer-"+nonce+"-"+ordinal;
                String lastUser=null;
                for(var message:request.path("messages"))if("user".equals(message.path("role").asText())){
                    var content=message.path("content");
                    if(content.isTextual())lastUser=content.textValue();
                    else if(content.isArray()){StringBuilder combined=new StringBuilder();for(var item:content)if(item.path("text").isTextual())combined.append(item.path("text").textValue());lastUser=combined.toString();}
                }
                require(lastUser!=null&&lastUser.contains(expectedInput),"ACTUAL_PROVIDER_INPUT_MARKER");
                providerResponses.add(Map.of("requestOrdinal",ordinal,"inputMarker",expectedInput,"marker",responseMarker,"requestLastUserSha256",sha(lastUser.getBytes(StandardCharsets.UTF_8))));
                long begin=System.nanoTime();new CountDownLatch(1).await(80,TimeUnit.MILLISECONDS);providerNanos.addAndGet(System.nanoTime()-begin);
                boolean stream=request.path("stream").asBoolean(false);streamFlags.add(stream);
                String value=stream ? """
                    data: {"id":"owned-stream","object":"chat.completion.chunk","created":1,"model":"owned-model","choices":[{"index":0,"delta":{"content":"owned stream answer"},"finish_reason":null}]}

                    data: {"id":"owned-stream","object":"chat.completion.chunk","created":1,"model":"owned-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

                    data: [DONE]

                    """ : """
                    {"id":"owned-response","object":"chat.completion","created":1,"model":"owned-model","choices":[{"index":0,"message":{"role":"assistant","content":"owned model answer"},"finish_reason":"stop"}],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
                    """;
                value=value.replace("owned model answer",responseMarker).replace("owned stream answer",responseMarker);
                byte[] bytes=value.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type",stream?"text/event-stream":"application/json");
                exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);
            } catch(Exception failed){exchange.sendResponseHeaders(500,-1);}finally{exchange.close();}
        });
        server.start();int providerPort=server.getAddress().getPort();var result=new LinkedHashMap<String,Object>();
        var resource=Resource.create(Attributes.builder().put("service.name","owned-model-agent").put("system_key","mobile-bank-jiuwen-java").put("producer.id",config.getProperty("producer")).build());
        var source=OwnedSdkNativeMeterSource.otlp(config.getProperty("endpoint"),resource,Duration.ofHours(1),Duration.ofSeconds(30),Duration.ofSeconds(5),Map.of());
        try(source;var context=new AnnotationConfigApplicationContext()){
            var deep=BankDemoAgentFactory.create(new BankAgentDefinition("owned-model-agent","OwnedModel","owned protocol model","Reply directly",root.resolve("agent").toString(),false),List.of(),List.of(),
                    new BankAgentRuntimeOptions(2,30,Map.of("model","owned-model"),Map.of("provider","OpenAI","api_key","unused-example-key","api_base","http://127.0.0.1:"+providerPort+"/v1","max_retries",0)));
            try {
                var handler=new JiuwenCoreAgentExtHandler(deep);var profile=handler.observationProfile();
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-model",Map.of("bank.business-result.enabled","true","bank.native-execution-meter.enabled","true","bank.native-model-observation.enabled",String.valueOf(enabled))));
                context.registerBean("original",JiuwenCoreAgentExtHandler.class,()->handler);context.registerBean("alias",JiuwenCoreAgentExtHandler.class,()->handler);
                context.registerBean(NativeMeterSource.class,()->source);context.register(BusinessResultAutoConfiguration.class,BankBusinessResultCaptureAutoConfiguration.class);context.refresh();
                require(handler.getAgent()==deep&&!deep.isInitialized()&&handler.observationProfile()==profile,"ORIGINAL_LAZY_IDENTITIES");
                var agentStreamOutputs=new ArrayList<Map<String,Object>>();
                if(fullAgentStream){
                    for(int round=0;round<2;round++){
                        var events=deep.stream(Map.of("query","owned-input-"+nonce+"-"+(round+1),"conversation_id",config.getProperty("nonce")));
                        int answers=0;
                        try {
                            while(events.hasNext()){
                                Object event=events.next();require(event instanceof com.openjiuwen.core.session.stream.OutputSchema,"ORIGINAL_AGENT_EVENT_TYPE");
                                var output=(com.openjiuwen.core.session.stream.OutputSchema)event;
                                require(!"error".equals(output.getType()),"ORIGINAL_AGENT_STREAM_NO_ERROR");
                                require(Set.of("controller_output","task_output","llm_output","llm_usage","llm_reasoning","answer").contains(output.getType()),"ORIGINAL_AGENT_EVENT_KIND:"+output.getType());
                                if(output instanceof com.openjiuwen.core.controller.schema.ControllerOutputChunk controller){
                                    var payload=controller.getControllerPayload();require(payload!=null&&Set.of("input","processing","task_completion","all_tasks_processed").contains(payload.getType()),"ORIGINAL_CONTROLLER_PHASE");
                                    agentStreamOutputs.add(Map.of("type",output.getType(),"index",output.getIndex(),"round",round,"controllerPhase",payload.getType(),"lastChunk",controller.isLastChunk(),"originalPayloadValidated",true));
                                    continue;
                                }
                                require(output.getPayload() instanceof Map<?,?>,"ORIGINAL_AGENT_PAYLOAD");
                                var payload=(Map<?,?>)output.getPayload();
                                if("answer".equals(output.getType())){
                                    require("answer".equals(payload.get("result_type"))&&("owned-answer-"+nonce+"-"+(round+1)).equals(payload.get("output")),"ORIGINAL_AGENT_ANSWER");answers++;
                                }
                                if("llm_output".equals(output.getType()))require(("owned-answer-"+nonce+"-"+(round+1)).equals(payload.get("content")),"ORIGINAL_AGENT_STREAM_CONTENT");
                                var evidence=new LinkedHashMap<String,Object>();evidence.put("type",output.getType());evidence.put("index",output.getIndex());evidence.put("round",round);evidence.put("originalPayloadValidated",true);
                                if("answer".equals(output.getType()))evidence.put("actualAnswer",payload.get("output"));
                                if("llm_output".equals(output.getType()))evidence.put("actualContent",payload.get("content"));
                                agentStreamOutputs.add(evidence);
                            }
                        }finally{if(events instanceof AutoCloseable closeable)closeable.close();}
                        require(answers==1&&calls.get()==round+1,"EXACT_AGENT_STREAM_REQUESTS");
                        require(source.forceFlush().join(10,TimeUnit.SECONDS).isDone(),"AGENT_STREAM_COLLECTION_DONE");
                    }
                    require(streamFlags.equals(List.of(true,true)),"ORIGINAL_AGENT_STREAM_MODE");
                }else{
                var response=deep.invoke(Map.of("query","owned-input-"+nonce+"-1","conversation_id",config.getProperty("nonce")));
                require(String.valueOf(response).contains("owned-answer-"+nonce+"-1")&&calls.get()==1,"ORIGINAL_SYNC_RESPONSE");
                require((deep.getAgent().peekLlm() instanceof NativeModelMeterObservation)==enabled,"EXPECTED_MODEL_BINDING");
                require(source.forceFlush().join(10,TimeUnit.SECONDS).isDone(),"SYNC_COLLECTION_DONE");
                var iterator=deep.getAgent().peekLlm().stream(List.of(Map.of("role","user","content","owned-input-"+nonce+"-2")),null,null,null,null,null,null,null,null,Map.of());
                StringBuilder text=new StringBuilder();try{while(iterator.hasNext())text.append(String.valueOf(iterator.next().getContent()));}finally{if(iterator instanceof AutoCloseable closeable)closeable.close();}
                require(text.toString().contains("owned-answer-"+nonce+"-2")&&calls.get()==2,"ORIGINAL_STREAM_RESPONSE");
                require(source.forceFlush().join(10,TimeUnit.SECONDS).isDone(),"STREAM_COLLECTION_DONE");
                }
                result.put("agentStreamOutputs",agentStreamOutputs);
                require((deep.getAgent().peekLlm() instanceof NativeModelMeterObservation)==enabled,"EXPECTED_FINAL_MODEL_BINDING");
                require(GlobalOpenTelemetry.getTracerProvider()==globalTracer&&GlobalOpenTelemetry.getMeterProvider()==globalMeter,"GLOBAL_PROVIDERS_UNCHANGED");
                result.put("exportingBeforeClose",source.exporting());result.put("globalProvidersUnchanged",true);
            }finally{deep.close();}
        }finally{server.stop(0);executor.shutdownNow();require(executor.awaitTermination(10,TimeUnit.SECONDS),"PROVIDER_EXECUTOR_CLOSED");}
        try(var probe=new java.net.Socket()){boolean open=false;try{probe.connect(new InetSocketAddress("127.0.0.1",providerPort),300);open=true;}catch(java.io.IOException expected){}require(!open,"PROVIDER_PORT_CLOSED");}
        require(!source.recordingEnabled()&&!source.exporting(),"SOURCE_CLOSED");
        result.put("providerResponses",providerResponses);result.put("entry",entry);result.put("providerStreamFlags",streamFlags);result.put("pid",ProcessHandle.current().pid());result.put("nonce",config.getProperty("nonce"));result.put("enabled",enabled);result.put("providerRequests",calls.get());result.put("providerHoldNanos",providerNanos.get());
        result.put("recordingAfterClose",source.recordingEnabled());result.put("exportingAfterClose",source.exporting());result.put("providerPort",providerPort);
        var origins=new LinkedHashMap<String,Object>();
        for(Class<?> type:List.of(NativeModelMeterObservation.class,NativeModelObservationBinding.class,OwnedSdkNativeMeterSource.class,BusinessResultAutoConfiguration.class,
                BankDemoAgentFactory.class,com.openjiuwen.core.foundation.llm.Model.class,com.openjiuwen.harness.deep_agent.DeepAgent.class,
                io.opentelemetry.sdk.metrics.SdkMeterProvider.class,io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter.class)){
            Path file=Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();require(artifacts.containsKey(file.toString()),"SEALED_ORIGIN");
            try(var input=type.getResourceAsStream("/"+type.getName().replace('.','/')+".class")){origins.put(type.getName(),Map.of("artifact",file.toString(),"artifactSha256",artifacts.get(file.toString()),"classSha256",sha(input.readAllBytes())));}
        }
        result.put("origins",origins);for(var e:artifacts.entrySet())require(sha(Files.readAllBytes(Path.of(e.getKey()))).equals(e.getValue()),"FINAL_CLASSPATH_SHA");
        Files.write(receipt,json.writerWithDefaultPrettyPrinter().writeValueAsBytes(result),StandardOpenOption.CREATE_NEW);System.out.println("OWNED_MODEL_PIPELINE_COMPLETE");
    }
    static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    static void require(boolean condition,String message){if(!condition)throw new Check(message);}
    static final class Check extends IllegalStateException{Check(String message){super(message);}}
}
