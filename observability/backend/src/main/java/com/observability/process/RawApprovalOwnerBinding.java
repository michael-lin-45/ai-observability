package com.observability.process;
import com.observability.security.CurrentUserPrincipal;import jakarta.servlet.http.HttpSession;import java.util.function.BooleanSupplier;
/** Actual human session bound to the complete pinned declaration; never an approved source grant. */
final class RawApprovalOwnerBinding {
 private final String digest,approvalRef;private final long userId,authVersion;private final String sessionRef,system;private final BooleanSupplier humanLive;
 private RawApprovalOwnerBinding(RawApprovalLoader.Loaded declaration,BooleanSupplier live){var s=declaration.snapshot();digest=declaration.digest();approvalRef=s.approvalRef();userId=s.operator().userId();authVersion=s.operator().authVersion();sessionRef=s.operator().sessionRef();system=s.systemKey();humanLive=live;}
 static RawApprovalOwnerBinding bind(RawApprovalLoader.Loaded declaration,CurrentUserPrincipal authenticatedHuman,HttpSession actualSession,RawReasoningSessionAccess access){
  try{if(declaration==null||authenticatedHuman==null||actualSession==null||access==null)return null;var s=declaration.snapshot();var owner=s.operator();
   if(authenticatedHuman.getUserId()!=owner.userId()||authenticatedHuman.getAuthVersion()!=owner.authVersion()||!actualSession.getId().equals(owner.sessionRef()))return null;
   var live=access.bindApproval(authenticatedHuman,actualSession,s.systemKey(),owner.authVersion(),owner.sessionRef());if(!live.getAsBoolean())return null;return new RawApprovalOwnerBinding(declaration,live);
  }catch(RuntimeException stale){return null;}
 }
 boolean live(RawApprovalLoader.Loaded current){try{return current!=null&&digest.equals(current.digest())&&approvalRef.equals(current.snapshot().approvalRef())&&userId==current.snapshot().operator().userId()&&authVersion==current.snapshot().operator().authVersion()&&sessionRef.equals(current.snapshot().operator().sessionRef())&&system.equals(current.snapshot().systemKey())&&humanLive.getAsBoolean();}catch(RuntimeException stale){return false;}}
 @Override public String toString(){return "RawApprovalOwnerBinding[NECESSARY_HUMAN_ONLY]";}
}
