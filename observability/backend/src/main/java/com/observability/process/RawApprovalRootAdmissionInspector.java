package com.observability.process;
import com.fasterxml.jackson.core.*;import com.fasterxml.jackson.databind.*;import java.nio.file.*;import java.security.*;import java.util.*;import java.util.concurrent.*;
/** Only this inspector's owned pinned process can construct RootAdmission; never deserialize one from HTTP. */
final class RawApprovalRootAdmissionInspector {
 static final class RootAdmission {
  private final String root,policyDigest,pinIndexDigest,aclObservationDigest;
  private RootAdmission(String r,String p,String i,String a){root=r;policyDigest=p;pinIndexDigest=i;aclObservationDigest=a;}
  String root(){return root;}String policyDigest(){return policyDigest;}String pinIndexDigest(){return pinIndexDigest;}String aclObservationDigest(){return aclObservationDigest;}
  @Override public String toString(){return "RootAdmission[OWNER_WRITE_ACL_ONLY]";}
 }
 private final Path pwsh,script;private final String pwshSha,scriptSha;
 RawApprovalRootAdmissionInspector(Path pwsh,String expectedPwshSha,Path script,String expectedScriptSha){this.pwsh=pwsh;this.script=script;pwshSha=expectedPwshSha;scriptSha=expectedScriptSha;}
 RootAdmission inspect(Path policyPath,String expectedPolicySha,Path privateOutputDirectory)throws Exception {
  check(pwsh,pwshSha,33554432);check(script,scriptSha,32768);check(policyPath,expectedPolicySha,65536);ObjectMapper mapper=new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);byte[] policyBytes=Files.readAllBytes(policyPath);if(policyBytes.length>65536)throw denied();JsonNode policy=mapper.readTree(policyBytes);Set<String> expected=Set.of("schemaVersion","root","ownerSid","allowedWriterSids","relativeFiles","pinIndexSha256");if(!policy.isObject()||policy.size()!=expected.size())throw denied();policy.fieldNames().forEachRemaining(k->{if(!expected.contains(k))throw denied();});
  Files.createDirectory(privateOutputDirectory);Path stdout=privateOutputDirectory.resolve("acl.stdout"),stderr=privateOutputDirectory.resolve("acl.stderr");
  Process p=new ProcessBuilder(pwsh.toString(),"-NoProfile","-NonInteractive","-File",script.toString(),"-PolicyPath",policyPath.toString(),"-ExpectedPolicySha256",expectedPolicySha).start();
  ExecutorService readers=Executors.newFixedThreadPool(2,r->{Thread t=new Thread(r,"raw-root-owned-pipe");t.setDaemon(true);return t;});
  Future<byte[]> out=readers.submit(()->readPipe(p.getInputStream(),65536));Future<byte[]> err=readers.submit(()->readPipe(p.getErrorStream(),65536));
  boolean done=false;try{done=p.waitFor(5,TimeUnit.SECONDS);if(!done)throw denied();byte[] ownedOutput=out.get(500,TimeUnit.MILLISECONDS),ownedError=err.get(500,TimeUnit.MILLISECONDS);
   // Files are audit copies only; admission parses only bytes from this child's bounded stdout pipe.
   Files.write(stdout,ownedOutput,StandardOpenOption.CREATE_NEW);Files.write(stderr,ownedError,StandardOpenOption.CREATE_NEW);
   if(p.exitValue()!=0)throw denied();JsonNode n=mapper.readTree(ownedOutput);check(pwsh,pwshSha,33554432);check(script,scriptSha,32768);check(policyPath,expectedPolicySha,65536);if(!"ROOT_ACL_ADMITTED".equals(n.path("status").asText())||!expectedPolicySha.equals(n.path("policySha256").asText())||!policy.path("pinIndexSha256").asText().equals(n.path("pinIndexSha256").asText())||!Path.of(policy.path("root").asText()).toAbsolutePath().normalize().equals(Path.of(n.path("root").asText()).toAbsolutePath().normalize()))throw denied();return new RootAdmission(n.path("root").asText(),expectedPolicySha,n.path("pinIndexSha256").asText(),sha(ownedOutput));}
  finally{if(!done||p.isAlive()){p.destroy();if(!p.waitFor(250,TimeUnit.MILLISECONDS)){p.destroyForcibly();if(!p.waitFor(1,TimeUnit.SECONDS))throw denied();}}p.getInputStream().close();p.getErrorStream().close();out.cancel(true);err.cancel(true);readers.shutdownNow();}

 }
 private static byte[] readPipe(java.io.InputStream in,int max)throws Exception{try(in){byte[] b=in.readNBytes(max+1);if(b.length>max)throw denied();return b;}}
 private static void check(Path p,String expected,int max)throws Exception{if(expected==null||!expected.matches("[a-f0-9]{64}")||Files.isSymbolicLink(p)||Files.size(p)>max||!sha(readBounded(p,max)).equals(expected))throw denied();}
 private static byte[] readBounded(Path p,int max)throws Exception{try(var in=Files.newInputStream(p)){byte[] b=in.readNBytes(max+1);if(b.length>max)throw denied();return b;}}
 private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
 private static IllegalStateException denied(){return new IllegalStateException("RAW_ROOT_ADMISSION_DENIED");}
 static NativeFixtureLease holdTestOnlyFixturePin(Path pwsh,String pwshSha,Path script,String scriptSha,Path nativeSource,String nativeSha,Path fixtureRoot,String ref,RawApprovalLoader.Pin pin,Path audit)throws Exception {
  return holdTestOnlyFixturePins(pwsh,pwshSha,script,scriptSha,nativeSource,nativeSha,fixtureRoot,Map.of(ref,pin),audit);
 }
 static NativeFixtureLease holdTestOnlyFixturePins(Path pwsh,String pwshSha,Path script,String scriptSha,Path nativeSource,String nativeSha,Path fixtureRoot,Map<String,RawApprovalLoader.Pin> pins,Path audit)throws Exception {
  return new NativeFixtureLease(pwsh,pwshSha,script,scriptSha,nativeSource,nativeSha,fixtureRoot,pins,audit);
 }
 static final class NativeFixtureLease implements AutoCloseable {
  private final Path root;private final Map<String,RawApprovalLoader.Pin> pins;
  private final LinkedHashMap<String,OwnedPinChild> children=new LinkedHashMap<>();private boolean closed;
  private NativeFixtureLease(Path pwsh,String pwshSha,Path script,String scriptSha,Path nativeSource,String nativeSha,Path root,Map<String,RawApprovalLoader.Pin> pins,Path audit)throws Exception {
   if(pins==null||pins.isEmpty()||pins.size()>8)throw denied();
   var sorted=new TreeMap<String,RawApprovalLoader.Pin>();var leaves=new HashSet<String>();
   for(var e:pins.entrySet()){if(e.getKey()==null||!e.getKey().matches("[A-Za-z0-9._:-]{1,128}")||e.getValue()==null||!leaves.add(e.getValue().fileName().toLowerCase(Locale.ROOT)))throw denied();sorted.put(e.getKey(),e.getValue());}
   this.root=root.toRealPath();this.pins=Map.copyOf(sorted);Files.createDirectory(audit);
   try{String identity=null;for(var e:sorted.entrySet()){
    var child=new OwnedPinChild(pwsh,pwshSha,script,scriptSha,nativeSource,nativeSha,this.root,e.getKey(),e.getValue(),audit.resolve(e.getKey()));children.put(e.getKey(),child);
    if(identity==null)identity=child.rootIdentity();else if(!identity.equals(child.rootIdentity()))throw denied();
   }}catch(Exception original){try{close();}catch(Exception cleanup){original.addSuppressed(cleanup);}throw original;}
  }
  Path root(){return root;}Map<String,RawApprovalLoader.Pin> pins(){return pins;}
  synchronized boolean readerThreadsTerminated(){return children.values().stream().allMatch(OwnedPinChild::readerThreadsTerminated);}
  synchronized List<Map<String,Object>> childObservations(){var rows=new ArrayList<Map<String,Object>>();for(var e:children.entrySet()){var c=e.getValue();rows.add(Map.of("ref",e.getKey(),"pid",c.pid(),"birth",c.childBirth(),"pinIdentity",c.pinIdentity(),"rootIdentity",c.rootIdentity(),"reads",c.reads(),"actualExit",c.actualExit(),"readerThreadsTerminated",c.readerThreadsTerminated()));}return rows;}
  synchronized void terminateOwnedFixtureForDeathControl(String ref)throws Exception {if(closed||!children.containsKey(ref))throw denied();children.get(ref).terminateOwnedFixtureForDeathControl();}
  synchronized boolean sourcePinsLive(){try{if(closed)return false;for(var child:children.values())child.live();return true;}catch(Exception failed){try{close();}catch(Exception cleanup){}return false;}}
  synchronized byte[] readPin(String name,String expected,int max)throws Exception {
   var pin=pins.get(name);if(pin==null||!pin.sha256().equals(expected)||max<1||max>16384)throw denied();
   try{if(closed)throw denied();for(var c:children.values())c.live();return children.get(name).readPin(name,expected,max);}
   catch(Exception original){try{close();}catch(Exception cleanup){original.addSuppressed(cleanup);}throw original;}
  }
  public synchronized void close()throws Exception {
   if(closed)return;closed=true;Exception first=null;var all=new ArrayList<>(children.values());Collections.reverse(all);
   for(var child:all){try{child.close();}catch(Exception e){if(first==null)first=e;else first.addSuppressed(e);}}
   if(first!=null)throw first;
  }
 }
 static final class OwnedPinChild implements AutoCloseable {
  private final Process child;private final java.io.OutputStream input;private final java.io.InputStream output;private final ExecutorService reader;
  private final ObjectMapper json=new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private final Path root,audit;private final String ref;private final RawApprovalLoader.Pin pin;private final java.time.Instant birth;
  private final java.io.ByteArrayOutputStream stdout=new java.io.ByteArrayOutputStream(),stderr=new java.io.ByteArrayOutputStream();
  private final Thread errorReader;private boolean closed;private String rootId,pinId;private int reads;private int lineCount;private int exit=Integer.MIN_VALUE;
  private OwnedPinChild(Path pwsh,String pwshSha,Path script,String scriptSha,Path nativeSource,String nativeSha,Path fixtureRoot,String ref,RawApprovalLoader.Pin pin,Path audit)throws Exception {
   check(pwsh,pwshSha,33554432);check(script,scriptSha,32768);check(nativeSource,nativeSha,32768);
   root=fixtureRoot.toRealPath();Path base=script.toRealPath().getParent().resolve("fixtures").toRealPath();
   if(!root.startsWith(base)||root.equals(base)||!base.startsWith(Path.of("E:/CodexScratch/1101/agent2").toRealPath())||ref==null||!ref.matches("[A-Za-z0-9._:-]{1,128}")||pin==null)throw denied();
   this.ref=ref;this.pin=pin;this.audit=audit;Files.createDirectory(audit);
   var argv=List.of(pwsh.toString(),"-NoProfile","-NonInteractive","-File",script.toString(),"-Root",root.toString(),"-Leaf",pin.fileName(),"-PinSha",pin.sha256(),"-Limit","16384");
   child=new ProcessBuilder(argv).start();input=child.getOutputStream();output=child.getInputStream();birth=child.info().startInstant().orElse(java.time.Instant.MIN);
   reader=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"fixture-held-native-pipe");t.setDaemon(true);return t;});
   errorReader=new Thread(()->{try(var e=child.getErrorStream()){int c;while((c=e.read())!=-1){synchronized(stderr){if(stderr.size()>=65536){child.destroy();break;}stderr.write(c);}}}catch(Exception ignored){}},"fixture-held-native-errors");errorReader.setDaemon(true);errorReader.start();
   try{
   Files.writeString(audit.resolve("command.json"),json.writeValueAsString(Map.of("argv",argv,"pid",child.pid(),"birth",birth.toString(),"scope","TEST_ONLY_NO_ROOT_AUTHORITY")),StandardOpenOption.CREATE_NEW);
    JsonNode host=line();if(!host.path("status").asText().equals("OWNED_NATIVE_HOST_STARTED")||host.path("pid").asLong()!=child.pid()||host.path("parentPid").asLong()!=ProcessHandle.current().pid()||java.time.Instant.parse(host.path("birthUtc").asText()).toEpochMilli()!=birth.toEpochMilli()||!host.path("imageSha").asText().equals(pwshSha)||!Path.of(host.path("image").asText()).toAbsolutePath().normalize().equals(pwsh.toAbsolutePath().normalize()))throw denied();
    JsonNode ready=line();if(!ready.path("status").asText().equals("PRIVATE_NATIVE_PIN_HELD")||ready.path("pid").asLong()!=child.pid())throw denied();
    rootId=ready.path("rootIdentity").asText();pinId=ready.path("pinIdentity").asText();if(rootId.isBlank()||pinId.isBlank())throw denied();check(pwsh,pwshSha,33554432);check(script,scriptSha,32768);check(nativeSource,nativeSha,32768);
   }catch(Exception e){close();throw e;}
  }
  Path root(){return root;}Map<String,RawApprovalLoader.Pin> pins(){return Map.of(ref,pin);}String rootIdentity(){return rootId;}String pinIdentity(){return pinId;}int reads(){return reads;}long pid(){return child.pid();}String childBirth(){return birth.toString();}boolean readerThreadsTerminated(){return reader.isTerminated()&&!errorReader.isAlive();}int actualExit(){return exit;}
  private void live(){if(closed||!child.isAlive()||!child.info().startInstant().orElse(java.time.Instant.MIN).equals(birth))throw denied();}
  private JsonNode line()throws Exception {
   Future<byte[]> f=reader.submit(()->{var b=new java.io.ByteArrayOutputStream();while(true){int c=output.read();if(c<0)throw denied();if(c==10)break;if(b.size()>=32768)throw denied();b.write(c);}byte[] v=b.toByteArray();synchronized(stdout){if(stdout.size()+v.length>65536)throw denied();stdout.write(v);stdout.write(10);}Files.write(audit.resolve("line-"+(++lineCount)+".stdout"),v,StandardOpenOption.CREATE_NEW);return v;});
   byte[] bytes=null;try{bytes=f.get(3,TimeUnit.SECONDS);return json.readTree(bytes);}finally{f.cancel(true);if(bytes!=null)Arrays.fill(bytes,(byte)0);}
  }
  synchronized byte[] readPin(String name,String expected,int max)throws Exception {
   if(!ref.equals(name)||!pin.sha256().equals(expected)||max<1||max>16384)throw denied();byte[] bytes=null;
   try{live();input.write("READ\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));input.flush();JsonNode n=line();live();if(!n.path("status").asText().equals("READ_SAME_OWNED_HANDLE")||!n.path("pinIdentity").asText().equals(pinId)||!n.path("sha256").asText().equals(expected)||!n.path("bytes").isIntegralNumber()||n.path("bytes").asInt()<0||n.path("bytes").asInt()>max||!n.path("reads").isIntegralNumber()||n.path("reads").asInt()!=reads+2)throw denied();
    bytes=Base64.getDecoder().decode(n.path("data").asText());if(bytes.length!=n.path("bytes").asInt()||bytes.length>max||!sha(bytes).equals(expected))throw denied();reads++;return bytes;
   }catch(Exception e){if(bytes!=null)Arrays.fill(bytes,(byte)0);close();throw e;}
  }
  synchronized void terminateOwnedFixtureForDeathControl()throws Exception {live();child.destroy();if(!child.waitFor(1,TimeUnit.SECONDS))child.destroyForcibly();if(!child.waitFor(1,TimeUnit.SECONDS))throw denied();}
  public synchronized void close()throws Exception {
   if(closed)return;closed=true;try{if(child.isAlive()){try{input.write("CLOSE\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));input.flush();}catch(Exception ignored){}if(!child.waitFor(1,TimeUnit.SECONDS)){child.destroy();if(!child.waitFor(250,TimeUnit.MILLISECONDS)){child.destroyForcibly();if(!child.waitFor(1,TimeUnit.SECONDS))throw denied();}}}exit=child.exitValue();}
   finally{for(var stream:List.<java.io.Closeable>of(input,output,child.getErrorStream())){try{stream.close();}catch(java.io.IOException ignored){}}reader.shutdownNow();errorReader.join(500);if(!reader.awaitTermination(500,TimeUnit.MILLISECONDS)||errorReader.isAlive())throw denied();Files.write(audit.resolve("stdout"),stdout.toByteArray(),StandardOpenOption.CREATE_NEW);synchronized(stderr){Files.write(audit.resolve("stderr"),stderr.toByteArray(),StandardOpenOption.CREATE_NEW);}Files.writeString(audit.resolve("closed.json"),json.writeValueAsString(Map.of("pid",child.pid(),"birth",birth.toString(),"alive",child.isAlive(),"actualExit",exit,"reads",reads,"scope","TEST_ONLY_NO_ROOT_AUTHORITY")),StandardOpenOption.CREATE_NEW);}
  }
 }

}
