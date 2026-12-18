package com.observability.ingest;
import com.observability.service.*;
import com.observability.repository.*;
import com.observability.model.*;
import com.observability.dto.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.fasterxml.jackson.databind.*;import com.fasterxml.jackson.databind.node.*;
import com.observability.ingest.*;import com.observability.openjiuwen.*;import com.observability.metrics.*;import com.observability.metrics.catalog.*;import com.observability.security.*;import com.observability.controller.*;
import org.springframework.mock.web.*;import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.time.*;import java.nio.file.*;import java.util.*;import java.util.concurrent.atomic.*;
import static org.mockito.Mockito.*;
/** Actual filter/controller/decoder/normalizer/parser contract; repository captures entities in memory. No server, external files or credentials. */
public final class NativeDiagnosticIngressTest {
 static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules();
 static final String SYSTEM="mobile-bank-jiuwen-java",SERVICE="mobile-bank-jiuwen-java-workflow",PRODUCER="workflow-producer",DEDICATED="SYNTHETIC-DIAG-ONLY-01234567890123456789",SHARED="SYNTHETIC-SHARED-ONLY-0123456789012345";
 @org.junit.jupiter.api.AfterEach public void clearSecurityContext(){SecurityContextHolder.clearContext();}
 static int checks;static void check(boolean b){if(!b)throw new AssertionError("PRIVATE_DIAG_INGRESS_CONDITION_"+checks);checks++;}
 static final class MutableClock extends Clock {Instant now=Instant.parse("2026-11-12T00:00:00Z");public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}public Instant instant(){return now;}}
 static NativeDiagnosticSourceAdapter.AdmittedSource admitted(MutableClock c){return new NativeDiagnosticSourceAdapter.AdmittedSource("synthetic-dedicated-ref",SYSTEM,PRODUCER,SERVICE,"java-native-diagnostic-v1","bank-workflow","diag-test","a".repeat(64),"a".repeat(64),"synthetic-admission","synthetic-launcher","synthetic-deployment","Agent-3",c.now,c.now.plusSeconds(60));}
 static ObsSystem row(String system){var r=new ObsSystem();r.setSystemKey(system);r.setStatus("ACTIVE");r.setMappingProfile("openjiuwen-v1");r.setResourceServiceNames("[\""+SERVICE+"\"]");return r;}
 static ObsSystemRepository systems(){var r=mock(ObsSystemRepository.class);var s=row(SYSTEM);when(r.findById(SYSTEM)).thenReturn(Optional.of(s));when(r.findAll()).thenReturn(List.of(s));return r;}
 static ObsSystemProducerRepository producers(){var r=mock(ObsSystemProducerRepository.class);var p=new ObsSystemProducer();p.setProducer(PRODUCER);p.setSystemKey(SYSTEM);when(r.findById(PRODUCER)).thenReturn(Optional.of(p));return r;}
 static ObjectNode config(MutableClock c){var root=JSON.createObjectNode();root.putArray("sources").add(JSON.valueToTree(admitted(c)));return root;}
 static NativeDiagnosticIngress admittedIngress(MutableClock c){return NativeDiagnosticIngress.load(true,c,JSON,config(c),DEDICATED,SHARED,systems(),producers());}
 static ObjectNode payload(){return (ObjectNode)read("{\"resourceSpans\":[{\"resource\":{\"attributes\":[{\"key\":\"service.name\",\"value\":{\"stringValue\":\""+SERVICE+"\"}},{\"key\":\"producer.id\",\"value\":{\"stringValue\":\""+PRODUCER+"\"}}]},\"scopeSpans\":[{\"scope\":{\"name\":\"bank-workflow\",\"version\":\"diag-test\"},\"spans\":[{\"traceId\":\"11111111111111111111111111111111\",\"spanId\":\"1111111111111111\",\"name\":\"synthetic.input\",\"kind\":1,\"startTimeUnixNano\":\"1794434000000000000\",\"endTimeUnixNano\":\"1794434001000000000\",\"attributes\":[{\"key\":\"openjiuwen.agent.name\",\"value\":{\"stringValue\":\"Synthetic agent\"}},{\"key\":\"openjiuwen.meta_data\",\"value\":{\"stringValue\":\"SYNTHETIC_META_DENY\"}}]}]}]}]}");}
 static JsonNode read(String s){try{return JSON.readTree(s);}catch(Exception e){throw new RuntimeException(e);}}
 static final class MemoryStore implements AutoCloseable {
  final SpanRepository spans=mock(SpanRepository.class);final List<SpanEntity> saved=new ArrayList<>();
  MemoryStore(){when(spans.save(any(SpanEntity.class))).thenAnswer(call->{SpanEntity entity=call.getArgument(0);saved.add(entity);return entity;});}
  List<SpanEntity> read(String trace){return saved.stream().filter(row->trace.equals(row.getTraceId())).toList();}
  public void close(){}
 }
 static OtlpParserService parser(MemoryStore store,SystemDirectory directory,SemanticMappingRepository profiles,MetricRejectionLedger ledger){return new OtlpParserService(mock(RedisMetricsService.class),mock(MetricsAggRepository.class),store.spans,mock(LogRepository.class),JSON,o->MetricIngestResult.INSERTED,new BackendMetricCatalog(),(fp,at)->true,false,new SystemResolver(directory),directory,profiles,ledger,new IngestMaskingPolicy(),false);}
 static final class State implements AutoCloseable {
  final MemoryStore store;final NormalizedOtlpIngest ingest;final OtlpProtobufIngest protobuf;
  State(Path root,String name)throws Exception{store=new MemoryStore();var dir=mock(SystemDirectory.class);when(dir.systems()).thenReturn(List.of(new RegisteredSystem(SYSTEM,"openjiuwen-v1",Set.of(SERVICE),null,"ACTIVE")));when(dir.systemKeyForProducer(PRODUCER)).thenReturn(Optional.of(SYSTEM));var catalog=new BackendMetricCatalog();var profiles=new SemanticMappingRepository(catalog);var ledger=MetricRejectionLedger.memoryOnly();var normalizer=new OpenJiuwenEnvelopeNormalizer(JSON,dir,new OpenJiuwenCompatibilityRegistry(profiles),mock(ObservationIdentityQuarantine.class),ledger);var parser=parser(store,dir,profiles,ledger);ingest=new NormalizedOtlpIngest(normalizer,JSON,parser,ledger);protobuf=new OtlpProtobufIngest(new OtlpProtobufDecoder(JSON),ingest,ledger);}
  boolean diagnostic()throws Exception{return store.saved.size()==1&&JSON.readTree(store.read("11111111111111111111111111111111").get(0).getAttributes()).has("openjiuwen.agent.name");}
  public void close()throws Exception{store.close();}
 }
 static void call(IngestTokenFilter filter,String path,String token,jakarta.servlet.FilterChain chain)throws Exception{var req=new MockHttpServletRequest("POST",path);req.addHeader("Authorization","Bearer "+token);var res=new MockHttpServletResponse();filter.doFilter(req,res,chain);check(res.getStatus()==200);check(NativeDiagnosticIngress.requestContext(req)==null);}
 @Test
 public void actualIngestRequestContract(@TempDir Path root)throws Exception{
  checks=0;var groups=new ArrayList<String>();var clock=new MutableClock();
  var unusedSystems=mock(ObsSystemRepository.class);var unusedProducers=mock(ObsSystemProducerRepository.class);
  try(var disabled=NativeDiagnosticIngress.loadFile(false,clock,JSON,Path.of("NONEXISTENT_TEST_ONLY_FILE"),null,null,unusedSystems,unusedProducers)){check(disabled.authenticate(DEDICATED).isEmpty());verifyNoInteractions(unusedSystems,unusedProducers);}groups.add("default-off does not read source file/repositories or mint ctx");
  Path admissionFile=root.resolve("synthetic-server-admission.json");Files.write(admissionFile,JSON.writeValueAsBytes(config(clock)),StandardOpenOption.CREATE_NEW);
  try(var loaded=NativeDiagnosticIngress.loadFile(true,clock,JSON,admissionFile,DEDICATED,SHARED,systems(),producers())){
   var a=loaded.authenticate(DEDICATED).orElseThrow();var b=loaded.authenticate(DEDICATED).orElseThrow();a.close();check(!a.live()&&b.live());b.close();loaded.revoke();check(loaded.authenticate(DEDICATED).isEmpty());
  }groups.add("actual controlled JSON file loader; single request release isolated; revocation blocks mint");
  for(String type:List.of("duplicate-source","shared-credential","producer-conflict","service-ambiguous")){
   var cfg=config(clock);var sr=systems();var pr=producers();String dedicated=DEDICATED;
   if(type.equals("duplicate-source"))((ArrayNode)cfg.get("sources")).add(cfg.get("sources").get(0).deepCopy());
   if(type.equals("shared-credential"))dedicated=SHARED;
   if(type.equals("producer-conflict")){var p=new ObsSystemProducer();p.setSystemKey("other-system");when(pr.findById(PRODUCER)).thenReturn(Optional.of(p));}
   if(type.equals("service-ambiguous"))when(sr.findAll()).thenReturn(List.of(row(SYSTEM),row("other-system")));
   try{NativeDiagnosticIngress.load(true,clock,JSON,cfg,dedicated,SHARED,sr,pr);throw new AssertionError("expected reject");}catch(IllegalArgumentException expected){check(expected.getMessage().equals("NATIVE_DIAGNOSTIC_SOURCE_CONFIG_INVALID"));}
  }groups.add("loader rejects duplicate source/shared token/producer mismatch/service conflict");
  try(var ingress=admittedIngress(clock);var state=new State(root,"json-positive")){
   var filter=new IngestTokenFilter(SHARED,new JsonSecurityResponseWriter(JSON),Set.of(SYSTEM),ingress);var captured=new AtomicReference<NativeDiagnosticIngress.RequestContext>();var human=UsernamePasswordAuthenticationToken.authenticated("synthetic-human",null,List.of());SecurityContextHolder.getContext().setAuthentication(human);
   call(filter,"/v1/traces",DEDICATED,(req,res)->{captured.set(NativeDiagnosticIngress.requestContext((jakarta.servlet.http.HttpServletRequest)req));check(captured.get()!=null);new OtlpV1Receiver(state.ingest,state.protobuf).receiveTraces(payload(),(jakarta.servlet.http.HttpServletRequest)req);});
   check(state.diagnostic());check(!captured.get().live());check(SecurityContextHolder.getContext().getAuthentication()==human);check(!state.store.saved.get(0).getAttributes().contains("SYNTHETIC_META_DENY"));SecurityContextHolder.clearContext();
  }groups.add("actual filter JSON v1 controller normalized raw+DTO parser in-memory entity capture; release/context restore/meta deny");
  try(var ingress=admittedIngress(clock);var state=new State(root,"pb-positive")){
   // Build an actual standard protobuf payload via official messages; decoder and compatibility alias are actual code.
   var a=io.opentelemetry.proto.common.v1.KeyValue.newBuilder().setKey("service.name").setValue(io.opentelemetry.proto.common.v1.AnyValue.newBuilder().setStringValue(SERVICE));
   var attr=io.opentelemetry.proto.common.v1.KeyValue.newBuilder().setKey("openjiuwen.agent.name").setValue(io.opentelemetry.proto.common.v1.AnyValue.newBuilder().setStringValue("Synthetic agent"));
   var span=io.opentelemetry.proto.trace.v1.Span.newBuilder().setTraceId(com.google.protobuf.ByteString.copyFrom(java.util.HexFormat.of().parseHex("11".repeat(16)))).setSpanId(com.google.protobuf.ByteString.copyFrom(java.util.HexFormat.of().parseHex("11".repeat(8)))).setName("synthetic.input").setKind(io.opentelemetry.proto.trace.v1.Span.SpanKind.SPAN_KIND_INTERNAL).setStartTimeUnixNano(1794434000000000000L).setEndTimeUnixNano(1794434001000000000L).addAttributes(attr);
   var wire=io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest.newBuilder().addResourceSpans(io.opentelemetry.proto.trace.v1.ResourceSpans.newBuilder().setResource(io.opentelemetry.proto.resource.v1.Resource.newBuilder().addAttributes(a)).addScopeSpans(io.opentelemetry.proto.trace.v1.ScopeSpans.newBuilder().setScope(io.opentelemetry.proto.common.v1.InstrumentationScope.newBuilder().setName("bank-workflow").setVersion("diag-test")).addSpans(span))).build().toByteArray();
   var filter=new IngestTokenFilter(SHARED,new JsonSecurityResponseWriter(JSON),Set.of(SYSTEM),ingress);
   call(filter,"/api/v1/traces",DEDICATED,(req,res)->{var result=new OTLPReceiverController(state.ingest,state.protobuf).receiveProtobuf("traces",wire,(jakarta.servlet.http.HttpServletRequest)req);check(result.getStatusCode().value()==200);});check(state.diagnostic());
  }groups.add("actual filter alias controller protobuf decoder normalization parser in-memory entity capture");
  try(var ingress=admittedIngress(clock);var state=new State(root,"shared-legacy")){
   var filter=new IngestTokenFilter(SHARED,new JsonSecurityResponseWriter(JSON),Set.of(SYSTEM),ingress);
   call(filter,"/v1/traces",SHARED,(req,res)->{check(NativeDiagnosticIngress.requestContext((jakarta.servlet.http.HttpServletRequest)req)==null);new OtlpV1Receiver(state.ingest,state.protobuf).receiveTraces(payload(),(jakarta.servlet.http.HttpServletRequest)req);});check(!state.diagnostic());
   var req=new MockHttpServletRequest("POST","/v1/metrics");req.addHeader("Authorization","Bearer "+DEDICATED);var res=new MockHttpServletResponse();filter.doFilter(req,res,(q,s)->{throw new AssertionError("dedicated wrong signal accepted");});check(res.getStatus()==401);
  }groups.add("shared token ordinary trace no ctx; dedicated token wrong signal 401 mock servlet");
  try(var ingress=admittedIngress(clock);var state=new State(root,"wire-conflict")){
   var raw=payload();((ArrayNode)raw.at("/resourceSpans/0/scopeSpans/0/spans/0/attributes")).add(read("{\"key\":\"producer.id\",\"value\":{\"stringValue\":\"foreign-producer\"}}"));var context=ingress.authenticate(DEDICATED).orElseThrow();state.ingest.ingest("traces",raw,context);check(!state.diagnostic());context.close();
   var context2=ingress.authenticate(DEDICATED).orElseThrow();var raw2=payload();var span=raw2.at("/resourceSpans/0/scopeSpans/0/spans/0").deepCopy();((ObjectNode)span).put("spanId","2222222222222222");((ArrayNode)raw2.at("/resourceSpans/0/scopeSpans/0/spans")).add(span);var bundle=context2.materialize(JSON,raw2);var scope=bundle.payload().getResourceSpans().get(0).getScopeSpans().get(0);check(bundle.project(new NativeDiagnosticTraceBundle.Ordinal(0,0,1),scope.getSpans().get(0),SERVICE,SYSTEM,scope.getScope()).diagnostics().isEmpty());context2.close();
  }groups.add("span-level producer conflict + same-materialization ordinal mismatch refuse diagnostics");
  try(var ingress=admittedIngress(clock);var state=new State(root,"span-systemkey-conflict")){
   var raw=payload();((ArrayNode)raw.at("/resourceSpans/0/scopeSpans/0/spans/0/attributes")).add(read("{\"key\":\"system.key\",\"value\":{\"stringValue\":\"foreign-system\"}}"));var context=ingress.authenticate(DEDICATED).orElseThrow();state.ingest.ingest("traces",raw,context);check(!state.diagnostic());context.close();
  }groups.add("native span system.key conflict refuses diagnostic enrichment without inventing missing resource identity");
  try(var ingress=admittedIngress(clock);var state=new State(root,"expires-at-save")){
   var context=ingress.authenticate(DEDICATED).orElseThrow();when(state.store.spans.existsByTraceIdAndSpanId(anyString(),anyString())).thenAnswer(c->{clock.now=clock.now.plusSeconds(61);return false;});state.ingest.ingest("traces",payload(),context);check(!state.diagnostic());check(!context.live());
  }groups.add("actual parser save-boundary expiry strips diagnostics before repository save");
  var result=new LinkedHashMap<String,Object>();result.put("status","PRIVATE_SERVLET_UNIT_CONTRACT");result.put("groups",groups);result.put("assertions",checks);result.put("services",0);result.put("networkHttp",0);result.put("bankInputs",0);result.put("sourceAuthority","SYNTHETIC_TOKEN_SERVER_FILE_RECORD_AND_MOCK_REGISTRY_ONLY");result.put("persistence","actual parser with mock repository entity capture; no database/JPA/server or full query/UI");result.put("formalDelta",0);Files.write(root.resolve("result.json"),JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(result),StandardOpenOption.CREATE_NEW);System.out.println(JSON.writeValueAsString(result));
 }
}
