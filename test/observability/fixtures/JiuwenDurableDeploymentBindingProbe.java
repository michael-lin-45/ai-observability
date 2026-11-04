import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.security.MessageDigest;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.openjiuwen.service.adapters.agentcore.ext.autoconfigure.DurablePushDeploymentAutoConfiguration;
import com.openjiuwen.service.app.config.A2AProperties;
import com.openjiuwen.service.app.controller.a2a.push.ControlledPushPeers;
import com.openjiuwen.service.app.controller.a2a.push.DurablePushBindings;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.support.SpringApplicationJsonEnvironmentPostProcessor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** Offline binding probe only: no Runtime auto-configuration, network server, DB, keys or body. */
public final class JiuwenDurableDeploymentBindingProbe {
    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("DEPLOYMENT_BINDING_ASSERTION");
    }

    private static void verifyCallbackPolicy(A2AProperties properties) {
        try {
            require(properties.getCallbackAllowedHosts().equals(List.of("127.0.0.1")));
            var policy=Class.forName("com.openjiuwen.service.app.controller.a2a.A2aPushNotificationCallbackUrlPolicy")
                    .getDeclaredMethod("callbackUri",String.class,List.class);
            policy.setAccessible(true);
            String callback="http://127.0.0.1:18200/a2a/push-notifications/callback";
            require(((java.util.Optional<?>)policy.invoke(null,callback,List.of())).isEmpty());
            require(((java.util.Optional<?>)policy.invoke(null,callback,properties.getCallbackAllowedHosts())).isPresent());
            require(((java.util.Optional<?>)policy.invoke(null,"http://127.0.0.2:18200/callback",properties.getCallbackAllowedHosts())).isEmpty());
            require(((java.util.Optional<?>)policy.invoke(null,"file:/controlled-negative",properties.getCallbackAllowedHosts())).isEmpty());
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("CALLBACK_POLICY_PROBE_FAILED",error);
        }
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("LOG_HOME", Path.of(args[1]).toAbsolutePath().getParent().resolve("logs").toString());
        String json = Files.readString(Path.of(args[0]));
        JsonObject declared = new Gson().fromJson(json, JsonObject.class).getAsJsonObject("openjiuwen")
                .getAsJsonObject("service").getAsJsonObject("a2a");
        String agent = declared.getAsJsonObject("terminal-delivery").get("agent-id").getAsString();
        boolean root = agent.equals("intent-bank-router");
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("trusted-deployment-json",
                Map.of("spring.application.json", json)));
        new SpringApplicationJsonEnvironmentPostProcessor().postProcessEnvironment(environment, new SpringApplication());
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DurablePushDeploymentAutoConfiguration.class))
                .withInitializer(context -> context.setEnvironment(environment)).run(context -> {
            if (context.getStartupFailure() != null) throw new AssertionError("DEPLOYMENT_BINDING_FAILED", context.getStartupFailure());
            require(context.getBeansOfType(DurablePushBindings.class).size() == 1);
            var properties = context.getBean(A2AProperties.class);
            verifyCallbackPolicy(properties);
            var terminal = properties.getTerminalDelivery();
            require(terminal.isEnabled() && terminal.getRecovery().isEnabled());
            require(terminal.getTimeoutMillis() == 5000 && terminal.getAgentId().equals(agent));
            require(terminal.getProfile().name().equals(root ? "ROOT" : "SDK_ONLY"));
            require(properties.getDurablePush().isEnabled());
            require(properties.getDurablePush().getRole().name().equals(root ? "RECEIVER" : "SENDER"));
            require(properties.getDurablePush().isRequireCallback() == !root);
            var bindings = context.getBean("deploymentDurablePushBindings", DurablePushBindings.class);
            require(bindings.targets().size() == 1);
            var target = bindings.targets().get(agent);
            require(target != null && target.protocols().size() == (root ? 5 : 1));
            require(target.peers().local().system().equals(terminal.getSystemKey()));
            require(target.peers().local().owner().equals(terminal.getOwner()));
            for (var pair : target.peers().registrations()) {
                require(target.protocols().get(pair) == 1);
                require(target.keys().activeKeyId(pair.receiver().requestKeyRef()).equals("k1"));
                require(target.keys().activeKeyId(pair.receiver().receiptKeyRef()).equals("k1"));
                require(pair.receiver().callbackUri().toString().equals("http://127.0.0.1:18200/a2a/push-notifications/callback"));
                require(!pair.receiver().requestKeyRef().equals(pair.receiver().receiptKeyRef()));
            }
        });
        var result = new JsonObject();
        result.addProperty("agent", agent);
        result.addProperty("bindingOnly", true);
        result.addProperty("servicesStarted", false);
        result.addProperty("databaseOpened", false);
        var classes = new JsonArray();
        for (var type : List.of(DurablePushDeploymentAutoConfiguration.class, A2AProperties.class,
                               DurablePushBindings.class, ControlledPushPeers.class,
                               Class.forName("com.openjiuwen.service.app.controller.a2a.A2aPushNotificationCallbackUrlPolicy"))) {
            var row = new JsonObject();
            row.addProperty("class", type.getName());
            row.addProperty("origin", type.getProtectionDomain().getCodeSource().getLocation().toExternalForm());
            try (var in = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
                row.addProperty("classSha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes())));
            }
            classes.add(row);
        }
        result.add("classes", classes);
        Files.writeString(Path.of(args[1]), result.toString(), java.nio.file.StandardOpenOption.CREATE_NEW);
    }
}
