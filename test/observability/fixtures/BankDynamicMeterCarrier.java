import com.bankdemo.jiuwen.result.BusinessResultAutoConfiguration;
import com.bankdemo.jiuwen.result.meter.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openjiuwen.agents.intent.api.IntentSuite;
import com.openjiuwen.agents.intent.deepagent.IntentDeepAgentBinder;
import com.openjiuwen.agents.intent.initializer.DefaultIntentInitializer;
import com.openjiuwen.agents.intent.model.*;
import com.openjiuwen.core.foundation.llm.schema.ToolCall;
import com.openjiuwen.core.session.AgentSessionApi;
import com.openjiuwen.core.singleagent.rail.AgentCallbackContext;
import com.openjiuwen.core.singleagent.schema.AgentCard;
import com.openjiuwen.example.bankintent.agent.*;
import com.openjiuwen.example.bankintent.runtime.BankDemoRuntimeProperties;
import com.openjiuwen.harness.deep_agent.DeepAgent;
import com.openjiuwen.service.adapters.agentcore.agentfw.JiuwenCoreAgentHandler;
import com.openjiuwen.service.adapters.agentcore.ext.agentfw.IntentDeepAgentInstaller;
import com.openjiuwen.service.adapters.agentcore.ext.autoconfigure.BankBusinessResultCaptureAutoConfiguration;
import com.openjiuwen.service.app.a2a.catalog.A2ARemoteAgentCardRegistry;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.data.*;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.resources.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Deterministic real routing/callable boundary; not a model, HTTP or native deployment test. */
public final class BankDynamicMeterCarrier {
 static final ObjectMapper JSON=new ObjectMapper();
 static final AttributeKey<String> TOOL=AttributeKey.stringKey("tool_name");
 final List<MetricData> metrics=new CopyOnWriteArrayList<>();
 final List<Map<String,Object>> phases=new ArrayList<>();
 DeepAgent deep;AgentSessionApi session;OwnedSdkNativeMeterSource source;boolean active;int calls;
 public static void main(String[] args) {
  try {new BankDynamicMeterCarrier().run(args);}
  catch(Throwable e){System.err.println("M7_FAILURE "+e.getClass().getSimpleName()+(e instanceof Check ? ":"+e.getMessage():""));System.exit(3);}
 }
 void run(String[] args)throws Exception {
  check(args.length==1,"CONFIG_COUNT");Properties cfg=new Properties();try(var in=Files.newInputStream(Path.of(args[0]))){cfg.load(in);}
  Path owned=Path.of(cfg.getProperty("ownedRoot")).toRealPath(),receipt=Path.of(cfg.getProperty("receipt")).toAbsolutePath().normalize();
  check(receipt.getParent().equals(owned) && !Files.exists(receipt),"NEW_RECEIPT");
  boolean business=Boolean.parseBoolean(cfg.getProperty("business")),nativeOn=Boolean.parseBoolean(cfg.getProperty("native"));active=business&&nativeOn;
  Path manifest=Path.of(cfg.getProperty("manifest"));check(sha(Files.readAllBytes(manifest)).equals(cfg.getProperty("manifestSha256")),"MANIFEST_SHA");
  var inputs=JSON.readTree(Files.readAllBytes(manifest));check(inputs.path("version").asText().equals("bank-dynamic-meter-input/v1"),"INPUT_VERSION");
  Map<String,String> artifacts=new LinkedHashMap<>();for(var entry:inputs.path("classpath")) {
   Path p=Path.of(entry.path("path").asText()).toRealPath();String hash=sha(Files.readAllBytes(p));check(hash.equals(entry.path("sha256").asText()),"ARTIFACT_SHA");check(artifacts.put(p.toString(),hash)==null,"DUP_ARTIFACT");
  }
  var tracer=GlobalOpenTelemetry.getTracerProvider();var meter=GlobalOpenTelemetry.getMeterProvider();
  MetricExporter exporter=new MetricExporter(){
   public AggregationTemporality getAggregationTemporality(InstrumentType type){return AggregationTemporality.CUMULATIVE;}
   public CompletableResultCode export(Collection<MetricData> batch){metrics.addAll(batch);return CompletableResultCode.ofSuccess();}
   public CompletableResultCode flush(){return CompletableResultCode.ofSuccess();}
   public CompletableResultCode shutdown(){return CompletableResultCode.ofSuccess();}
  };
  Class<?> app=Class.forName("com.openjiuwen.example.bankintent.intent.runtime.IntentAgentApplication");
  try(var sdk=new OwnedSdkNativeMeterSource(exporter,Resource.empty(),Duration.ofHours(1),Duration.ofSeconds(30),System::nanoTime);
      var context=new AnnotationConfigApplicationContext()) {
   source=sdk;var properties=new BankDemoRuntimeProperties();properties.getLlm().setModelName("unused-dynamic-model");properties.getLlm().setApiKey("unused-example-key");properties.getLlm().setApiBase("http://127.0.0.1:1");
   var factory=Arrays.stream(app.getDeclaredMethods()).filter(m->m.getName().equals("intentAgentHandler")).findFirst().orElseThrow();Object[] in=new Object[factory.getParameterCount()];
   for(int i=0;i<in.length;i++)if(factory.getParameterTypes()[i]==BankDemoRuntimeProperties.class)in[i]=properties;else {var v=factory.getParameters()[i].getAnnotation(Value.class);check(v!=null,"EXACT_FACTORY_INPUT");in[i]=v.value().contains("native-execution-meter")?nativeOn:business;}
   factory.setAccessible(true);var handler=(JiuwenCoreAgentHandler)factory.invoke(app.getConstructor().newInstance(),in);deep=(DeepAgent)handler.getAgent();check(!deep.isInitialized(),"ORIGINAL_LAZY");
   Object profile=handler.getClass().getMethod("observationProfile").invoke(handler);
   context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-m7",Map.of("bank.business-result.enabled",String.valueOf(business),"bank.native-execution-meter.enabled",String.valueOf(nativeOn))));
   context.registerBean("original",JiuwenCoreAgentHandler.class,()->handler);context.registerBean("originalAlias",JiuwenCoreAgentHandler.class,()->handler);context.registerBean(NativeMeterSource.class,()->sdk);
   context.register(BusinessResultAutoConfiguration.class,BankBusinessResultCaptureAutoConfiguration.class);context.refresh();
   check(context.getBean("original")==handler && handler.getAgent()==deep && !deep.isInitialized(),"SAME_LAZY_INSTANCES");check(handler.getClass().getMethod("observationProfile").invoke(handler)==profile,"PROFILE_UNCHANGED");
   var suite=IntentSuite.builder(IntentSuiteConfig.defaults()).initializer(new DefaultIntentInitializer()).matcher(c->c.catalogSnapshot().initializedIntents().matchableIntents().stream().filter(i->i.id().equals(c.routingSemantic().startsWith("remote")?"remote":"calc") && !c.routingSemantic().startsWith("fallback")).limit(1).toList()).build();
   suite.replaceCatalog(new IntentCatalogInput(List.of(),List.of(new CustomIntentRegistration("calc","calculator",BankIntentFunctions.invokeWithQuery(BankTools.CALCULATOR)),new CustomIntentRegistration("remote","remote unavailable",BankIntentFunctions.remoteFallback("missing-agent"))),new CustomIntentRegistration("fallback","fallback",BankIntentFunctions.fallback())));
   var installer=new IntentDeepAgentInstaller(new IntentDeepAgentBinder(),suite,new A2ARemoteAgentCardRegistry(),false);installer.install(deep);installer.install(deep);
   try {
    deep.ensureInitialized();session=new AgentSessionApi("owned-dynamic-"+cfg.getProperty("nonce"),new HashMap<>(),AgentCard.builder().id("intent-bank-router").name("IntentBankRouter").build());
    var first=call("calc 2+2");check(first instanceof Map && first.equals(Map.of("handledBy","intent-agent","status","COMPLETED","expression","2+2","result","4")),"EXACT_CALCULATOR_RETURN");verify("calculator",1);
    var invalid=call("calc 2/0");check(invalid instanceof Map && invalid.equals(Map.of("handledBy","intent-agent","status","INVALID_INPUT","message","除数不能为零")),"EXACT_INVALID_INPUT_RETURN");verify("invalid-return",2);
    var fallback=JSON.readTree(String.valueOf(call("fallback owned")));check(fallback.path("status").asText().equals("FALLBACK") && fallback.path("result").path("status").asText().equals("UNMATCHED"),"ORIGINAL_FALLBACK");verify("virtual-fallback",2);
    Object rejected=call("remote owned");check(Objects.equals(rejected,"Remote A2A agent is not registered: missing-agent"),"ORIGINAL_REMOTE_REJECT");verify("virtual-remote-reject",2);
    var finalResult=call("calc 3+4");check(finalResult instanceof Map && finalResult.equals(Map.of("handledBy","intent-agent","status","COMPLETED","expression","3+4","result","7")),"EXACT_FOLLOWING_RETURN");verify("calculator-after-reject",3);
    check(GlobalOpenTelemetry.getTracerProvider()==tracer && GlobalOpenTelemetry.getMeterProvider()==meter,"GLOBAL_PROVIDERS_UNCHANGED");
   } finally {deep.close();}
  }
  check(!source.recordingEnabled() && !source.exporting(),"SOURCE_CLOSED");
  Map<String,Object> origins=new LinkedHashMap<>();for(Class<?> c:List.of(app,BankTools.class,BankDemoAgentFactory.class,IntentDeepAgentInstaller.class,IntentDeepAgentBinder.class,com.openjiuwen.agents.intent.deepagent.IntentRoutingRail.class,NativeToolMeterObservation.class,OwnedSdkNativeMeterSource.class,NativeExecutionMeterRail.class)) {
   Path p=Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();check(artifacts.containsKey(p.toString()),"UNSEALED_ORIGIN");try(var stream=c.getResourceAsStream("/"+c.getName().replace('.','/')+".class")){origins.put(c.getName(),Map.of("artifact",p.toString(),"artifactSha256",artifacts.get(p.toString()),"classSha256",sha(stream.readAllBytes())));}
  }
  for(var e:artifacts.entrySet())check(sha(Files.readAllBytes(Path.of(e.getKey()))).equals(e.getValue()),"FINAL_ARTIFACT_SHA");
  Files.write(receipt,JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(Map.of("version","bank-dynamic-meter-result/v1","pid",ProcessHandle.current().pid(),"nonce",cfg.getProperty("nonce"),"business",business,"native",nativeOn,"phases",phases,"origins",origins,"sourceClosed",true,"originalCalls",calls)),StandardOpenOption.CREATE_NEW);
  System.out.println("M7_COMPLETE");
 }
 Object call(String semantic)throws Exception {
  var ctx=AgentCallbackContext.builder().agent(deep.getAgent()).session(session).extra(new HashMap<>()).build();String id="owned-dynamic-call-"+(++calls);
  var call=ToolCall.builder().id(id).name("intent_match").arguments(JSON.writeValueAsString(Map.of("semantic",semantic))).build();
  var results=deep.getAgent().getAbilityManager().execute(ctx,call,session,null);check(results.size()==1 && id.equals(call.getId()),"SINGLE_RESULT_CALL_ID");
  check(results.get(0).toolMessage()!=null && id.equals(results.get(0).toolMessage().getToolCallId()),"RETURNED_TOOL_MESSAGE_ID");return results.get(0).result();
 }
 void verify(String phase,long expected)throws Exception {
  metrics.clear();check(source.forceFlush().join(5,TimeUnit.SECONDS).isSuccess(),"SDK_FLUSH");Map<String,Long> counts=new TreeMap<>();int points=0;
  for(var metric:metrics){check(metric.getName().equals(OtelNativeExecutionMeter.TOOL_COUNT_NAME) && metric.getType()==MetricDataType.LONG_SUM && metric.getLongSumData().getAggregationTemporality()==AggregationTemporality.CUMULATIVE,"ONLY_CUMULATIVE_COUNT");for(var point:metric.getLongSumData().getPoints()) {check(new HashSet<>(point.getAttributes().asMap().keySet()).equals(Set.of(TOOL)),"ONLY_TOOL_NAME");counts.merge(point.getAttributes().get(TOOL),point.getValue(),Long::sum);points++;}}
  check(counts.equals(active?Map.of("bank_calculator",expected):Map.of()),"PHASE_COUNTS_"+phase+":"+counts);check(points==(active?1:0),"SINGLE_OWNER_POINT");
  phases.add(Map.of("phase",phase,"counts",counts,"pointCount",points));
 }
 static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
 static void check(boolean value,String code){if(!value)throw new Check(code);}
 static final class Check extends RuntimeException{Check(String code){super(code);}}
}
