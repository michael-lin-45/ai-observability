package com.observability.process;
import com.fasterxml.jackson.core.*;import com.fasterxml.jackson.databind.*;
import java.nio.file.*;import java.nio.file.attribute.BasicFileAttributes;import java.nio.channels.*;import java.nio.*;import java.security.*;import java.time.*;import java.util.*;
/** Controlled server pins only. Loading declared evidence never grants RAW or proves a live source. */
final class RawApprovalLoader {
 enum Origin { TEST_ONLY, APPROVED }
 record Pin(String fileName,String sha256){Pin{if(fileName==null||!fileName.matches("[A-Za-z0-9._-]{1,128}")||fileName.equals(".")||fileName.equals("..")||!hex(sha256))throw denied();}}
 record EvidenceRef(String ref,String sha256){}
 record RuntimeIdentity(String deployment,String instance,String artifactSha256,EvidenceRef launcherEvidenceRef,String executableSha256,String launchSpecSha256){}
 record Owner(long userId,long authVersion,String sessionRef){}
 record Profile(String id,String revision,String routeFingerprint){}
 record Invocation(String traceId,String spanId,String invocationId){}
 record Limits(long sourceBytes,long deltaBytes,long lineBytes,long entityBytes,int callLimit,int windowLimit,Instant setupDeadline,Instant callStartDeadline,Instant entityDeadline,Instant absoluteDeadline){}
 record Snapshot(Origin origin,String approvalRef,EvidenceRef basis,String approverRef,Instant notBefore,Instant approvedUntil,Owner operator,String systemKey,RuntimeIdentity producer,RuntimeIdentity receiver,Profile profile,Invocation invocation,Set<String> allowedProofs,Limits limits){Snapshot{allowedProofs=Set.copyOf(allowedProofs);}}
 static final class Loaded {
  private final Snapshot snapshot;private final String digest;
  private Loaded(Snapshot s,String d){snapshot=s;digest=d;}
  Snapshot snapshot(){return snapshot;}String digest(){return digest;}
  @Override public String toString(){return "LoadedRawApproval[DECLARED_METADATA_ONLY]";}
 }
 private final Path root;private final Map<String,Pin> pins;private final boolean testOnly;private final RawApprovalRootAdmissionInspector.NativeFixtureLease heldFixture;
 private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxDocumentLength(16384).maxNestingDepth(12).maxStringLength(1024).maxNumberLength(20).build()).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
 RawApprovalLoader(Path controlledRoot,Map<String,Pin> serverPins,boolean testOnly)throws java.io.IOException{
  if(serverPins==null||serverPins.isEmpty()||serverPins.size()>32||Files.isSymbolicLink(controlledRoot))throw denied();root=controlledRoot.toRealPath();if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))throw denied();for(String k:serverPins.keySet())id(k);pins=Map.copyOf(serverPins);this.testOnly=testOnly;this.heldFixture=null;
 }
 private RawApprovalLoader(RawApprovalRootAdmissionInspector.NativeFixtureLease lease){if(lease==null)throw denied();root=lease.root();pins=lease.pins();testOnly=true;heldFixture=lease;}
 static RawApprovalLoader testOnlyHeldPins(RawApprovalRootAdmissionInspector.NativeFixtureLease lease){return new RawApprovalLoader(lease);}
 boolean testOnlySourcePinsLive(){return heldFixture==null||heldFixture.sourcePinsLive();}
 Loaded load(String approvedRef){byte[] data=null;try{
  data=readPin(approvedRef,null,16384);String digest=sha(data);JsonNode n=JSON.readTree(data);
  fields(n,"schemaVersion","origin","approvalRef","basis","approverRef","notBefore","approvedUntil","operator","systemKey","producer","receiver","profile","invocation","allowedProofs","limits");if(num(n,"schemaVersion")!=1)throw denied();Origin origin=Origin.valueOf(text(n,"origin"));if(heldFixture!=null&&origin!=Origin.TEST_ONLY)throw denied();if(origin==Origin.TEST_ONLY&&!testOnly)throw denied();if(!id(text(n,"approvalRef")).equals(approvedRef))throw denied();
  EvidenceRef basis=evidence(n.get("basis"));byte[] basisBytes=readPin(basis.ref(),basis.sha256(),16384);Arrays.fill(basisBytes,(byte)0);String approver=id(text(n,"approverRef"));Instant start=instant(n,"notBefore"),until=instant(n,"approvedUntil");if(!start.isBefore(until))throw denied();
  JsonNode o=n.get("operator");fields(o,"userId","authVersion","sessionRef");long uid=num(o,"userId"),version=num(o,"authVersion");if(uid<1||version<0||approver.equals(Long.toString(uid)))throw denied();Owner owner=new Owner(uid,version,bounded(text(o,"sessionRef"),128));
  RuntimeIdentity producer=identity(n.get("producer"),"PRODUCER"),receiver=identity(n.get("receiver"),"RECEIVER");
  JsonNode p=n.get("profile");fields(p,"id","revision","routeFingerprint");Profile profile=new Profile(id(text(p,"id")),id(text(p,"revision")),hash(text(p,"routeFingerprint")));
  JsonNode i=n.get("invocation");fields(i,"traceId","spanId","invocationId");String trace=text(i,"traceId"),span=text(i,"spanId");if(!trace.matches("[a-f0-9]{32}")||trace.equals("0".repeat(32))||!span.matches("[a-f0-9]{16}")||span.equals("0".repeat(16)))throw denied();Invocation invocation=new Invocation(trace,span,id(text(i,"invocationId")));
  JsonNode proofs=n.get("allowedProofs");if(!proofs.isArray()||proofs.isEmpty()||proofs.size()>2)throw denied();Set<String> allowed=new HashSet<>();for(JsonNode proof:proofs){if(!proof.isTextual()||!Set.of("PROVIDER_HTTP_BODY_COMPLETE","PROVIDER_PROTOCOL_WITH_SDK_COMPLETE").contains(proof.textValue())||!allowed.add(proof.textValue()))throw denied();}
  JsonNode l=n.get("limits");fields(l,"sourceBytes","deltaBytes","lineBytes","entityBytes","callLimit","windowLimit","setupDeadline","callStartDeadline","entityDeadline","absoluteDeadline");long source=positive(l,"sourceBytes",65536),delta=positive(l,"deltaBytes",4096),line=positive(l,"lineBytes",32768),entity=positive(l,"entityBytes",4194304);if(delta>source||num(l,"callLimit")!=1||num(l,"windowLimit")!=1)throw denied();
  Instant setup=instant(l,"setupDeadline"),call=instant(l,"callStartDeadline"),end=instant(l,"entityDeadline"),absolute=instant(l,"absoluteDeadline");for(Instant t:List.of(setup,call,end,absolute))if(!t.isAfter(start)||t.isAfter(until))throw denied();if(setup.isAfter(call)||call.isAfter(end))throw denied();
  return new Loaded(new Snapshot(origin,approvedRef,basis,approver,start,until,owner,id(text(n,"systemKey")),producer,receiver,profile,invocation,allowed,new Limits(source,delta,line,entity,1,1,setup,call,end,absolute)),digest);
 }catch(Exception invalid){throw denied();}finally{if(data!=null)Arrays.fill(data,(byte)0);}}
 private RuntimeIdentity identity(JsonNode n,String side)throws Exception{
  fields(n,"deployment","instance","artifactSha256","launcherEvidenceRef");String artifact=hash(text(n,"artifactSha256"));EvidenceRef ref=evidence(n.get("launcherEvidenceRef"));byte[] b=readPin(ref.ref(),ref.sha256(),4096);
  try{JsonNode e=JSON.readTree(b);fields(e,"kind","side","artifactSha256","executableSha256","launchSpecSha256");if(!text(e,"kind").equals("LAUNCHER_EVIDENCE")||!text(e,"side").equals(side)||!text(e,"artifactSha256").equals(artifact))throw denied();return new RuntimeIdentity(id(text(n,"deployment")),id(text(n,"instance")),artifact,ref,hash(text(e,"executableSha256")),hash(text(e,"launchSpecSha256")));}finally{Arrays.fill(b,(byte)0);}
 }
 byte[] readPin(String ref,String expected,int limit)throws Exception{
  id(ref);Pin pin=pins.get(ref);if(pin==null||(expected!=null&&!pin.sha256().equals(expected)))throw denied();if(heldFixture!=null)return heldFixture.readPin(ref,pin.sha256(),limit);Path p=root.resolve(pin.fileName()).normalize();if(!p.getParent().equals(root)||Files.isSymbolicLink(p)||!p.toRealPath().getParent().equals(root))throw denied();BasicFileAttributes before=Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);if(!before.isRegularFile()||before.size()>limit)throw denied();
  byte[] bytes=null;try(SeekableByteChannel ch=Files.newByteChannel(p,Set.of(StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS))){ByteBuffer out=ByteBuffer.allocate(limit+1);while(out.hasRemaining()&&ch.read(out)>0){}if(out.position()>limit)throw denied();bytes=Arrays.copyOf(out.array(),out.position());Arrays.fill(out.array(),(byte)0);BasicFileAttributes after=Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);if(bytes.length!=before.size()||!Objects.equals(before.fileKey(),after.fileKey())||before.size()!=after.size()||!before.lastModifiedTime().equals(after.lastModifiedTime())||!sha(bytes).equals(pin.sha256()))throw denied();return bytes;}catch(Exception ex){if(bytes!=null)Arrays.fill(bytes,(byte)0);throw ex;}
 }
 private static void fields(JsonNode n,String... keys){if(n==null||!n.isObject()||n.size()!=keys.length)throw denied();Set<String> expected=Set.of(keys);n.fieldNames().forEachRemaining(k->{if(!expected.contains(k))throw denied();});}
 private static String text(JsonNode n,String key){JsonNode v=n.get(key);if(v==null||!v.isTextual())throw denied();return bounded(v.textValue(),1024);}
 private static String bounded(String s,int max){if(s==null||s.isBlank()||s.length()>max||s.chars().anyMatch(c->c<32||c==127))throw denied();return s;}
 private static String id(String s){if(s==null||!s.matches("[A-Za-z0-9._:-]{1,128}"))throw denied();return s;}
 private static String hash(String s){if(!hex(s))throw denied();return s;}private static boolean hex(String s){return s!=null&&s.matches("[a-f0-9]{64}");}
 private static long num(JsonNode n,String k){JsonNode v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToLong())throw denied();return v.longValue();}
 private static long positive(JsonNode n,String k,long max){long v=num(n,k);if(v<1||v>max)throw denied();return v;}
 private static Instant instant(JsonNode n,String k){return Instant.parse(text(n,k));}
 private static EvidenceRef evidence(JsonNode n){fields(n,"ref","sha256");return new EvidenceRef(id(text(n,"ref")),hash(text(n,"sha256")));}
 private static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
 private static IllegalStateException denied(){return new IllegalStateException("RAW_APPROVAL_UNAVAILABLE");}
}
