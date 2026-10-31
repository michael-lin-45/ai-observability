import com.bankdemo.jiuwen.result.BusinessResultAutoConfiguration;
import com.bankdemo.jiuwen.result.meter.*;
import com.openjiuwen.core.foundation.llm.schema.ToolCall;
import com.openjiuwen.core.session.AgentSessionApi;
import com.openjiuwen.core.singleagent.rail.AgentCallbackContext;
import com.openjiuwen.core.singleagent.schema.AgentCard;
import com.openjiuwen.example.bankintent.runtime.BankDemoRuntimeProperties;
import com.openjiuwen.harness.deep_agent.DeepAgent;
import com.openjiuwen.service.adapters.agentcore.agentfw.JiuwenCoreAgentHandler;
import com.openjiuwen.service.adapters.agentcore.ext.autoconfigure.BankBusinessResultCaptureAutoConfiguration;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.data.*;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.resources.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual production factories; each invocation runs in a fresh JVM, no fixture wrappers/tools. */
class JiuwenNativeMeterRoles {
    private static final AttributeKey<String> TOOL = AttributeKey.stringKey("tool_name");
    private static final Map<String,String> APPS = Map.of(
        "balance", "balance.runtime.BalanceAgentApplication",
        "purchase", "wealthpurchase.runtime.WealthPurchaseAgentApplication",
        "advisor", "wealthadvisor.runtime.WealthAdvisorAgentApplication",
        "intent", "intent.runtime.IntentAgentApplication");
    private final List<MetricData> metrics = new CopyOnWriteArrayList<>();
    private final Map<String,Long> expected = new TreeMap<>();
    private final boolean active;
    private final String role;
    private OwnedSdkNativeMeterSource source;
    private DeepAgent deep;
    private AgentSessionApi session;
    private int ordinal;
    private JiuwenNativeMeterRoles(String role, boolean business, boolean nativeEnabled) {
        this.role = role; this.active = business && nativeEnabled;
    }
    public static void main(String[] args) throws Exception {
        String role = args[0]; boolean business = Boolean.parseBoolean(args[1]);
        boolean nativeEnabled = Boolean.parseBoolean(args[2]);
        new JiuwenNativeMeterRoles(role, business, nativeEnabled).run(business, nativeEnabled);
    }
    private void run(boolean business, boolean nativeEnabled) throws Exception {
        MetricExporter exporter = new MetricExporter() {
            public AggregationTemporality getAggregationTemporality(InstrumentType type) { return AggregationTemporality.CUMULATIVE; }
            public CompletableResultCode export(Collection<MetricData> batch) { metrics.addAll(batch); return CompletableResultCode.ofSuccess(); }
            public CompletableResultCode flush() { return CompletableResultCode.ofSuccess(); }
            public CompletableResultCode shutdown() { return CompletableResultCode.ofSuccess(); }
        };
        try (var owned = new OwnedSdkNativeMeterSource(exporter, Resource.empty(), Duration.ofHours(1), Duration.ofSeconds(30), System::nanoTime);
             var context = new AnnotationConfigApplicationContext()) {
            source = owned;
            var properties = new BankDemoRuntimeProperties();
            properties.getLlm().setModelName("unused-role-model");
            properties.getLlm().setApiKey("unused-test-key");
            properties.getLlm().setApiBase("http://127.0.0.1:1");
            Class<?> type = Class.forName("com.openjiuwen.example.bankintent."+APPS.get(role));
            var factory = Arrays.stream(type.getDeclaredMethods()).filter(m -> m.getName().endsWith("AgentHandler")).findFirst().orElseThrow();
            Object[] input = new Object[factory.getParameterCount()];
            for (int i=0; i<input.length; i++) {
                if (factory.getParameterTypes()[i] == BankDemoRuntimeProperties.class) input[i] = properties;
                else {
                    Value annotation = factory.getParameters()[i].getAnnotation(Value.class);
                    check(annotation != null, "factory boolean must have deployment @Value");
                    input[i] = annotation.value().contains("native-execution-meter") ? nativeEnabled : business;
                }
            }
            factory.setAccessible(true);
            var handler = (JiuwenCoreAgentHandler) factory.invoke(type.getConstructor().newInstance(), input);
            deep = (DeepAgent) handler.getAgent();
            check(!deep.isInitialized(), "original lazy before assembly");
            Object profile = null;
            if (role.equals("intent")) profile = handler.getClass().getMethod("observationProfile").invoke(handler);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-role", Map.of(
                "bank.business-result.enabled", String.valueOf(business),
                "bank.native-execution-meter.enabled", String.valueOf(nativeEnabled))));
            context.registerBean("original", JiuwenCoreAgentHandler.class, () -> handler);
            context.registerBean(NativeMeterSource.class, () -> owned);
            context.register(BusinessResultAutoConfiguration.class, BankBusinessResultCaptureAutoConfiguration.class);
            context.refresh();
            check(context.getBean("original") == handler && handler.getAgent() == deep, "original identities");
            check(!deep.isInitialized(), "assembly cannot initialize agent");
            if (role.equals("intent")) check(handler.getClass().getMethod("observationProfile").invoke(handler) == profile,
                "meter assembly must preserve default profile identity");
            try {
                deep.ensureInitialized();
                session = new AgentSessionApi("m3-role-"+role, new HashMap<String,Object>(),
                    AgentCard.builder().id("m3-role-"+role).name("M3Role").build());
                switch (role) {
                    case "balance" -> balance();
                    case "advisor" -> advisor();
                    case "purchase" -> purchase();
                    case "intent" -> intent();
                    default -> throw new AssertionError(role);
                }
                verify("final");
                System.out.println("M3_ROLE_RESULT role="+role+" business="+business+" native="+nativeEnabled+" counts="+expected);
            } finally { deep.close(); }
        }
    }
    private Object call(String name, String json, String resume) {
        var ctx = AgentCallbackContext.builder().agent(deep.getAgent()).session(session).extra(new HashMap<>()).build();
        if (resume != null) ctx.getExtra().put("_resume_user_input", resume);
        var result = deep.getAgent().getAbilityManager().execute(ctx,
            ToolCall.builder().id("m3-original-"+role+"-"+(++ordinal)).name(name).arguments(json).build(), session, null);
        check(result.size() == 1, "exact single tool result");
        return result.get(0).result();
    }
    private Map<?,?> success(String tool, String json, String resume) throws Exception {
        Object result = call(tool, json, resume);
        check(result instanceof Map, "original result is Map: "+result);
        if (active) expected.merge(tool, 1L, Long::sum);
        verify(tool+"-terminal");
        return (Map<?,?>) result;
    }
    private void balance() throws Exception {
        var result = success("query_balance", "{\"account\":\"owned-account\"}", null);
        check(result.equals(Map.of("handledBy","balance-agent","status","COMPLETED","account","owned-account",
            "balance",12800.50D,"currency","CNY")), "exact original balance result");
    }
    private void advisor() throws Exception {
        var result = success("recommend_wealth", "{\"query\":\"owned requirement\"}", null);
        check(result.equals(Map.of("handledBy","wealth-advisor-agent","status","COMPLETED","recommendations",
            List.of(Map.of("product","稳盈90天","risk","R2","annualRate","2.8%"),
                    Map.of("product","进取180天","risk","R3","annualRate","3.6%")))), "exact original recommendations");
    }
    private void purchase() throws Exception {
        String args = "{\"product\":\"稳盈90天\",\"amount\":100}";
        Object waiting = call("purchase_wealth", args, null);
        check(waiting instanceof com.openjiuwen.core.singleagent.interrupt.ToolInterruptException, "original confirmation wait");
        verify("purchase-waiting");
        var cancelled = call("purchase_wealth", args, "取消");
        check(cancelled instanceof Map && ((Map<?,?>)cancelled).get("status").equals("CANCELLED"), "original cancellation");
        verify("purchase-cancelled");
        var changed = call("purchase_wealth", args, "查余额");
        check(changed instanceof Map && ((Map<?,?>)changed).get("status").equals("INTENT_CHANGED"), "original intent change prebody rejection");
        verify("purchase-intent-change");
        var result = success("purchase_wealth", args, "确认");
        check(result.equals(Map.of("handledBy","wealth-purchase-agent","status","COMPLETED","product","稳盈90天",
            "amount",new java.math.BigDecimal("100"),"currency","CNY","purchaseId","WP-DEMO-0001")), "exact original purchase result");
        var ask = call("ask_user", "{\"query\":\"owned prompt\"}", null);
        check(ask instanceof com.openjiuwen.core.singleagent.interrupt.ToolInterruptException, "original ask wait");
        verify("ask-waiting");
        check(success("ask_user", "{\"query\":\"owned prompt\"}", "owned-answer").equals(Map.of("response","owned-answer")), "exact original ask reply");
    }
    private void intent() throws Exception {
        var calc = success("bank_calculator", "{\"query\":\"2+2\"}", null);
        check(calc.equals(Map.of("handledBy","intent-agent","status","COMPLETED","expression","2+2","result","4")), "exact original arithmetic");
        LocalDate before = LocalDate.now();
        var date = success("current_date", "{}", null);
        LocalDate actual = LocalDate.parse(String.valueOf(date.get("date")));
        check((actual.equals(before) || actual.equals(LocalDate.now())) && date.equals(Map.of("handledBy","intent-agent",
            "status","COMPLETED","date",actual.toString(),"dayOfWeek",actual.getDayOfWeek().name())), "exact original date");
        check(success("weather_query", "{\"query\":\"北京天气\"}", null).equals(Map.of("handledBy","intent-agent","status","COMPLETED",
            "city","北京","weather","晴，26C")), "exact fixed original weather");
        var invalid = success("bank_calculator", "{\"query\":\"2/0\"}", null);
        check(invalid.equals(Map.of("handledBy","intent-agent","status","INVALID_INPUT","message","除数不能为零")),
            "normal callable INVALID_INPUT still counts, not business success");
    }
    private void verify(String phase) throws Exception {
        metrics.clear(); check(source.forceFlush().join(5, TimeUnit.SECONDS).isSuccess(), "SDK collection flush");
        Map<String,Long> actual = new TreeMap<>();
        for (MetricData metric : metrics) {
            check(metric.getName().equals(OtelNativeExecutionMeter.TOOL_COUNT_NAME), "no unapproved duration/other metric: "+metric.getName());
            check(metric.getType() == MetricDataType.LONG_SUM, "counter sum");
            for (LongPointData point : metric.getLongSumData().getPoints()) {
                check(new HashSet<>(point.getAttributes().asMap().keySet()).equals(Set.of(TOOL)), "only tool_name dimension");
                String tool = point.getAttributes().get(TOOL);
                check(deep.getAgent().getAbilityManager().listToolInfo().stream().anyMatch(info -> tool.equals(info.getName())), "registered tool label");
                actual.merge(tool, point.getValue(), Long::sum);
            }
        }
        check(actual.equals(expected), "actual production factory role="+role+" phase="+phase+" expected="+expected+" actual="+actual);
        System.out.println("M3_ROLE_PHASE role="+role+" phase="+phase+" active="+active+" counts="+actual);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
