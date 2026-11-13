package com.observability.process;
import com.fasterxml.jackson.databind.*;import java.time.*;import java.util.*;
/** Server-configured pinned full proof fixture authority. Never install this TEST_ONLY factory in production. */
final class ControlledRawApprovalAuthority {
 record AckReferences(RawApprovalLoader.EvidenceRef producer,RawApprovalLoader.EvidenceRef receiver){}
 static final class VerifiedServerApproval {
  private final ControlledRawApprovalAuthority owner;private final RawApprovalLoader.Loaded declared;private final RawApprovalOwnerBinding human;private final Instant ackUntil;
  private VerifiedServerApproval(ControlledRawApprovalAuthority a,RawApprovalLoader.Loaded d,RawApprovalOwnerBinding h,Instant until){owner=a;declared=d;human=h;ackUntil=until;}
  RawApprovalLoader.Loaded declaration(){return declared;}
  boolean live(){return owner.current(this)&&human.live(declared);}
  void reserveWindow(){owner.reserveWindow(this);}
  Instant effectiveUntil(){Instant end=ackUntil.isBefore(declared.snapshot().limits().absoluteDeadline())?ackUntil:declared.snapshot().limits().absoluteDeadline();return end.isBefore(declared.snapshot().limits().entityDeadline())?end:declared.snapshot().limits().entityDeadline();}
  @Override public String toString(){return "ServerOwnedApprovalProof[TEST_ONLY_COMPLETE_BINDING]";}
 }
 private final RawApprovalLoader loader;private final BoundedRawApprovalRegistry registry;private final Map<String,AckReferences> serverAckIndex;private final Clock clock;private final Set<String> spentWindows=new HashSet<>();
 private ControlledRawApprovalAuthority(RawApprovalLoader loader,BoundedRawApprovalRegistry registry,Map<String,AckReferences> serverAckIndex,Clock clock){this.loader=Objects.requireNonNull(loader);this.registry=Objects.requireNonNull(registry);this.serverAckIndex=Map.copyOf(serverAckIndex);this.clock=Objects.requireNonNull(clock);}
 static ControlledRawApprovalAuthority testOnlyPinnedAuthority(RawApprovalLoader loader,BoundedRawApprovalRegistry registry,Map<String,AckReferences> serverAckIndex,Clock clock){return new ControlledRawApprovalAuthority(loader,registry,serverAckIndex,clock);}
 VerifiedServerApproval admit(String ref,RawApprovalOwnerBinding human){try{
  var d=registry.lookup(ref);if(d==null||d.snapshot().origin()!=RawApprovalLoader.Origin.TEST_ONLY||human==null||!human.live(d))throw denied();var refs=serverAckIndex.get(ref);if(refs==null)throw denied();
  Instant a=validateAck(d,refs.producer(),"PRODUCER",d.snapshot().producer()),b=validateAck(d,refs.receiver(),"RECEIVER",d.snapshot().receiver());return new VerifiedServerApproval(this,d,human,a.isBefore(b)?a:b);
 }catch(Exception unavailable){throw denied();}}
 synchronized void reserveWindow(VerifiedServerApproval p){if(!current(p)||!p.human.live(p.declared))throw denied();if(!spentWindows.add(p.declared.snapshot().approvalRef()))throw new IllegalStateException("RAW_SOURCE_WINDOW_CONFLICT");}
 private boolean current(VerifiedServerApproval p){try{return loader.testOnlySourcePinsLive()&&p.owner==this&&registry.lookup(p.declared.snapshot().approvalRef())==p.declared&&clock.instant().isBefore(p.ackUntil)&&clock.instant().isBefore(p.declared.snapshot().limits().absoluteDeadline());}catch(RuntimeException e){return false;}}
 private Instant validateAck(RawApprovalLoader.Loaded d,RawApprovalLoader.EvidenceRef ref,String side,RawApprovalLoader.RuntimeIdentity approved)throws Exception{
  if(ref==null)throw denied();byte[] bytes=loader.readPin(ref.ref(),ref.sha256(),4096);try{
   JsonNode n=new ObjectMapper().enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
   Set<String> keys=Set.of("kind","side","approvalRef","approvalDigest","deployment","instance","artifactSha256","executableSha256","launchSpecSha256","launchSpecEvidenceRef","observedAt","validUntil");if(!n.isObject()||n.size()!=keys.size())throw denied();n.fieldNames().forEachRemaining(k->{if(!keys.contains(k))throw denied();});
   if(!"TEST_ONLY_CONTROLLED_LOAD_ACK".equals(n.path("kind").asText())||!side.equals(n.path("side").asText())||!d.snapshot().approvalRef().equals(n.path("approvalRef").asText())||!d.digest().equals(n.path("approvalDigest").asText())||!approved.deployment().equals(n.path("deployment").asText())||!approved.instance().equals(n.path("instance").asText())||!approved.artifactSha256().equals(n.path("artifactSha256").asText())||!approved.executableSha256().equals(n.path("executableSha256").asText())||!approved.launchSpecSha256().equals(n.path("launchSpecSha256").asText()))throw denied();
   JsonNode specRef=n.path("launchSpecEvidenceRef");if(!specRef.isObject()||specRef.size()!=2||!specRef.path("sha256").asText().equals(approved.launchSpecSha256()))throw denied();byte[] spec=loader.readPin(specRef.path("ref").asText(),approved.launchSpecSha256(),4096);try{JsonNode full=new ObjectMapper().readTree(spec);Set<String> fields=Set.of("kind","executorRef","executorSha256","workingDirectory","orderedArguments","controlledConfigRefs","cleanEnvironmentAllowedNames","secretReferences");if(!full.isObject()||full.size()!=fields.size())throw denied();full.fieldNames().forEachRemaining(k->{if(!fields.contains(k))throw denied();});if(!full.path("kind").asText().equals("TEST_ONLY_FULL_LAUNCH_SPEC")||!full.path("executorSha256").asText().equals(approved.executableSha256())||!full.path("orderedArguments").isArray()||!full.path("controlledConfigRefs").isArray()||!full.path("cleanEnvironmentAllowedNames").isArray()||!full.path("secretReferences").isArray())throw denied();}finally{Arrays.fill(spec,(byte)0);}
   Instant observed=Instant.parse(n.path("observedAt").asText()),until=Instant.parse(n.path("validUntil").asText()),now=clock.instant();if(observed.isAfter(now)||!observed.isBefore(until)||!now.isBefore(until)||until.isAfter(d.snapshot().approvedUntil()))throw denied();return until;
  }finally{Arrays.fill(bytes,(byte)0);}
 }
 private static IllegalStateException denied(){return new IllegalStateException("RAW_SOURCE_APPROVAL_DENIED");}
}
