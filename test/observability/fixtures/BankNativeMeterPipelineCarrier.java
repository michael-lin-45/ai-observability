import com.bankdemo.jiuwen.result.BusinessResultAutoConfiguration;
import com.bankdemo.jiuwen.result.meter.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openjiuwen.core.foundation.llm.schema.ToolCall;
import com.openjiuwen.core.session.AgentSessionApi;
import com.openjiuwen.core.singleagent.rail.AgentCallbackContext;
import com.openjiuwen.core.singleagent.schema.AgentCard;
import com.openjiuwen.example.bankintent.runtime.BankDemoRuntimeProperties;
import com.openjiuwen.harness.deep_agent.DeepAgent;
import com.openjiuwen.service.adapters.agentcore.agentfw.JiuwenCoreAgentHandler;
import com.openjiuwen.service.adapters.agentcore.ext.autoconfigure.BankBusinessResultCaptureAutoConfiguration;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.resources.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Only original balance factory/Core execution; no direct toolExecuted or hand-built metrics. */
public final class BankNativeMeterPipelineCarrier {
    public static void main(String[] args) {
        try { run(args); }
        catch (Throwable error) {
            System.err.println("OWNED_NATIVE_METER_FAILED:" + error.getClass().getSimpleName()
                    + (error instanceof OwnedCheck ? ":"+error.getMessage() : ""));
            System.exit(1);
        }
    }

    static void run(String[] args) throws Exception {
        check(args.length == 1,"ONE_CONFIG");
        var config = new Properties();
        try(var stream=Files.newInputStream(Path.of(args[0]))) {config.load(stream);}
        Path root=Path.of(config.getProperty("ownedRoot")).toRealPath();
        Path receipt=Path.of(config.getProperty("receipt")).toAbsolutePath().normalize();
        check(receipt.getParent().equals(root) && !Files.exists(receipt),"NEW_OWNED_RECEIPT");
        boolean enabled=Boolean.parseBoolean(config.getProperty("enabled"));
        var json=new ObjectMapper();
        byte[] manifestBytes=Files.readAllBytes(Path.of(config.getProperty("manifest")));
        check(sha(manifestBytes).equals(config.getProperty("manifestSha256")),"MANIFEST_SHA");
        var manifest=json.readTree(manifestBytes);
        var artifacts=new LinkedHashMap<String,String>();
        for(var item:manifest.path("classpath")) {
            Path file=Path.of(item.path("path").asText()).toRealPath();
            String digest=sha(Files.readAllBytes(file));check(digest.equals(item.path("sha256").asText()),"ARTIFACT_SHA");
            check(artifacts.put(file.toString(),digest)==null,"DUP_ARTIFACT");
        }
        Class<?> application=Class.forName("com.openjiuwen.example.bankintent.balance.runtime.BalanceAgentApplication");
        var globalTracer=GlobalOpenTelemetry.getTracerProvider();
        var globalMeter=GlobalOpenTelemetry.getMeterProvider();
        var result=new LinkedHashMap<String,Object>();
        result.put("pid",ProcessHandle.current().pid());result.put("enabled",enabled);
        result.put("producer",config.getProperty("producer"));result.put("nonce",config.getProperty("nonce"));
        var resource=Resource.create(Attributes.builder().put("service.name","balance-agent")
                .put("system_key","mobile-bank-jiuwen-java").put("producer.id",config.getProperty("producer")).build());
        var source=OwnedSdkNativeMeterSource.otlp(config.getProperty("endpoint"),resource,Duration.ofHours(1),
                Duration.ofSeconds(30),Duration.ofSeconds(5),Map.of());
        try(source;var context=new AnnotationConfigApplicationContext()) {
            check(source.recordingEnabled() && !source.exporting(),"INITIAL_SOURCE_STATE");
            var properties=new BankDemoRuntimeProperties();
            properties.getLlm().setModelName("unused-meter-model");properties.getLlm().setApiKey("unused-example-key");
            properties.getLlm().setApiBase("http://127.0.0.1:1");
            var factory=Arrays.stream(application.getDeclaredMethods()).filter(m->m.getName().equals("balanceAgentHandler")).findFirst().orElseThrow();
            Object[] inputs=new Object[factory.getParameterCount()];
            for(int i=0;i<inputs.length;i++) {
                if(factory.getParameterTypes()[i]==BankDemoRuntimeProperties.class) inputs[i]=properties;
                else {
                    Value annotation=factory.getParameters()[i].getAnnotation(Value.class);
                    check(annotation!=null,"EXACT_DEPLOYMENT_PARAMETER");
                    inputs[i]=annotation.value().contains("native-execution-meter") ? enabled : true;
                }
            }
            factory.setAccessible(true);
            var handler=(JiuwenCoreAgentHandler)factory.invoke(application.getConstructor().newInstance(),inputs);
            var deep=(DeepAgent)handler.getAgent();check(!deep.isInitialized(),"FACTORY_REMAINS_LAZY");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-meter",Map.of(
                    "bank.business-result.enabled","true","bank.native-execution-meter.enabled",String.valueOf(enabled))));
            context.registerBean("original",JiuwenCoreAgentHandler.class,()->handler);
            context.registerBean(NativeMeterSource.class,()->source);
            context.register(BusinessResultAutoConfiguration.class,BankBusinessResultCaptureAutoConfiguration.class);
            context.refresh();
            check(context.getBean("original")==handler && handler.getAgent()==deep && !deep.isInitialized(),"ORIGINAL_LAZY_IDENTITIES");
            try {
                deep.ensureInitialized();
                var session=new AgentSessionApi(config.getProperty("nonce"),new HashMap<String,Object>(),
                        AgentCard.builder().id("balance-agent").name("BalanceAgent").build());
                for(int i=0;i<2;i++) {
                    var ctx=AgentCallbackContext.builder().agent(deep.getAgent()).session(session).extra(new HashMap<>()).build();
                    var response=deep.getAgent().getAbilityManager().execute(ctx,
                            ToolCall.builder().id("original-balance-"+i).name("query_balance")
                                    .arguments("{\"account\":\"owned-account\"}").build(),session,null);
                    check(response.size()==1 && Map.of("handledBy","balance-agent","status","COMPLETED","account","owned-account",
                            "balance",12800.50D,"currency","CNY").equals(response.get(0).result()),"EXACT_ORIGINAL_BALANCE_RETURN");
                }
                result.put("originalToolReturns",2);
                var collected=source.forceFlush().join(10,TimeUnit.SECONDS);
                check(collected.isDone(),"SDK_COLLECTION_DONE");
                // Export acceptance and persisted facts are independently checked by the parent.
                if(Boolean.parseBoolean(config.getProperty("expectExport"))) {
                    long deadline=System.nanoTime()+Duration.ofSeconds(10).toNanos();
                    while(!source.exporting() && System.nanoTime()<deadline)Thread.sleep(20);
                }
                result.put("exportingBeforeClose",source.exporting());
                result.put("collectionSuccess",collected.isSuccess());
                check(GlobalOpenTelemetry.getTracerProvider()==globalTracer && GlobalOpenTelemetry.getMeterProvider()==globalMeter,"GLOBAL_PROVIDERS_UNCHANGED");
                result.put("globalProvidersUnchanged",true);
            } finally {deep.close();}
        }
        check(!source.recordingEnabled() && !source.exporting(),"CLOSED_SOURCE_DISABLED");
        result.put("recordingAfterClose",source.recordingEnabled());result.put("exportingAfterClose",source.exporting());
        var origins=new LinkedHashMap<String,Object>();
        for(Class<?> type:List.of(application,com.openjiuwen.example.bankintent.agent.BankTools.class,
                com.openjiuwen.example.bankintent.agent.BankDemoAgentFactory.class,NativeToolMeterObservation.class,
                OwnedSdkNativeMeterSource.class,NativeExecutionMeterRail.class,
                com.openjiuwen.core.foundation.tool.Tool.class,io.opentelemetry.sdk.metrics.SdkMeterProvider.class,
                io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter.class)) {
            Path file=Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
            check(artifacts.containsKey(file.toString()),"UNSEALED_LOADED_ORIGIN");
            try(var stream=type.getResourceAsStream("/"+type.getName().replace('.','/')+".class")) {
                origins.put(type.getName(),Map.of("artifact",file.toString(),"artifactSha256",artifacts.get(file.toString()),"classSha256",sha(stream.readAllBytes())));
            }
        }
        for(var item:artifacts.entrySet())check(sha(Files.readAllBytes(Path.of(item.getKey()))).equals(item.getValue()),"FINAL_ARTIFACT_SHA");
        result.put("origins",origins);
        Files.write(receipt,json.writerWithDefaultPrettyPrinter().writeValueAsBytes(result),StandardOpenOption.CREATE_NEW);
        System.out.println("OWNED_NATIVE_METER_COMPLETE");
    }
    static String sha(byte[] value) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));}
    static final class OwnedCheck extends IllegalStateException {OwnedCheck(String code){super(code);}}
    static void check(boolean value,String code) {if(!value)throw new OwnedCheck(code);}
}
