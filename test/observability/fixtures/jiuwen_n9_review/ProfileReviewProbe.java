import java.util.*;
import com.openjiuwen.service.adapters.agentcore.agentfw.JiuwenCoreAgentHandler;
import com.openjiuwen.service.adapters.agentcore.ext.agentfw.JiuwenCoreAgentExtHandler;
import com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.*;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
public class ProfileReviewProbe {
 public static class ProbeAgent { public Object invoke(Object i,Object s){return Map.of("output","probe");} }
 public static void main(String[] args){
  try(var c=new AnnotationConfigApplicationContext()){
   c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("review",Map.of(
    "openjiuwen.service.otel.enabled","true","bank.business-terminal.enabled","true")));
   c.register(OtelAgentHandlerDecorationAutoConfiguration.class);
   c.registerBean("plain",JiuwenCoreAgentHandler.class,()->new JiuwenCoreAgentHandler(new ProbeAgent()));
   c.registerBean("ext",JiuwenCoreAgentExtHandler.class,()->new JiuwenCoreAgentExtHandler(new ProbeAgent()));
   c.refresh();
   var plain=(OtelJiuwenCoreAgentHandler)c.getBean("plain");
   var ext=(JiuwenCoreAgentExtHandler)c.getBean("ext");
   System.out.println("PLAIN_PROFILE="+plain.observationProfile().businessTerminalEnabled());
   System.out.println("EXT_PROFILE="+ext.observationProfile().businessTerminalEnabled());
   if(!plain.observationProfile().businessTerminalEnabled() || ext.observationProfile().businessTerminalEnabled()!=Boolean.parseBoolean(args[0]))
    throw new AssertionError("unexpected Ext profile; see explicit expectation argument");
  }
 }
}