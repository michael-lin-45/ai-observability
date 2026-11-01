package bankjoint.testsupport;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.openjiuwen.service.app.controller.a2a.BusinessResultKeyRegistry;
import com.openjiuwen.service.app.controller.a2a.BusinessResultLinkVerifier;
import org.a2aproject.sdk.spec.TaskState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Read-only signature probe using the same owned all-zero test pair as BankJointRecoveryProcess. */
public final class BankCallbackVerificationProcess {
 public static void main(String[] args) throws Exception {
  var json=new ObjectMapper();Map<String,Object> input=json.readValue(Files.readString(Path.of(args[0])),Map.class);
  Map<String,Object> task=(Map<String,Object>)input.get("task"),binding=(Map<String,Object>)input.get("binding");
  Map<String,Object> status=(Map<String,Object>)task.get("status"),message=(Map<String,Object>)status.get("message");
  Map<String,Object> envelope=(Map<String,Object>)((Map<String,Object>)message.get("metadata")).get("openjiuwen.business_result");
  var verifier=new BusinessResultLinkVerifier(new BusinessResultKeyRegistry(List.of(
   new BusinessResultKeyRegistry.ServicePair("mobile-bank-jiuwen-java","intent-bank-router","transfer-agent","owned-joint-key",Map.of("owned-joint-key",new byte[32])))));
  var state=TaskState.valueOf((String)status.get("state"));String id=(String)task.get("id");
  boolean verified=verifier.verifyResponse(verifier.restoreStoredBinding(binding),id,state,envelope).isVerified();
  var bad=new LinkedHashMap<String,Object>(envelope);String mac=(String)bad.get("mac");bad.put("mac",(mac.startsWith("0")?"1":"0")+mac.substring(1));
  boolean macRejected=!verifier.verifyResponse(verifier.restoreStoredBinding(binding),id,state,bad).isVerified();
  boolean taskRejected=!verifier.verifyResponse(verifier.restoreStoredBinding(binding),id+"-foreign",state,envelope).isVerified();
  var foreign=new LinkedHashMap<String,Object>(binding);foreign.put("delegationId","foreign-delegation");
  boolean bindingRejected=!verifier.verifyResponse(verifier.restoreStoredBinding(foreign),id,state,envelope).isVerified();
  System.out.println(json.writeValueAsString(Map.of("verified",verified,"tamperedMacRejected",macRejected,"foreignTaskRejected",taskRejected,"foreignBindingRejected",bindingRejected)));
  if(!verified||!macRejected||!taskRejected||!bindingRejected)System.exit(3);
 }
}
