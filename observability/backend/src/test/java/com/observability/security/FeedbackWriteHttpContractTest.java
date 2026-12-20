package com.observability.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.*;
import com.observability.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Real login/CSRF servlet requests and persistent rows, no mocked scope/service. */
@SpringBootTest(classes=ObservabilityBackendApplication.class, webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 properties={"observability.demo.seed-systems=true","spring.jpa.hibernate.ddl-auto=none", "spring.sql.init.mode=never",
 "observability.demo.seed-business-events=false", "observability.alerts.scheduler-enabled=false",
 "observability.metrics.cache.enabled=false", "spring.task.scheduling.enabled=false",
 "app.ingest.public.rate-limit-per-minute=1000", "management.server.port=0", "server.address=127.0.0.1"})
class FeedbackWriteHttpContractTest {
 @DynamicPropertySource static void props(DynamicPropertyRegistry p) {
  p.add("spring.datasource.url", () -> "jdbc:h2:mem:feedback-http;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
  p.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> "feedback-bootstrap");
  p.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> "P-"+UUID.randomUUID()+"!9a");
 }
 @LocalServerPort int port;
 @Autowired SessionRepository sessions;
 @Autowired AuthUserRepository users;
 @Autowired AuthRoleRepository roles;
 @Autowired UserSystemScopeRepository scopes;
 @Autowired AnswerFeedbackRepository feedback;
 @Autowired AnswerPresentedRepository presented;
 @Autowired PasswordEncoder encoder;
 @Autowired ObjectMapper mapper;
 @Autowired SecurityAuditEventRepository audits;
 String prefix;
 @BeforeEach void init() { prefix="fb-"+UUID.randomUUID(); }
 Session row(String system, String producer, String sid) {
  return sessions.saveAndFlush(Session.builder().systemKey(system).producer(producer).sessionId(sid)
   .userId("test-user").startTime(Instant.now().minusSeconds(10)).endTime(Instant.parse("2026-10-01T00:00:00Z")).build());
 }
 AuthUser userWithRole(String roleCode, boolean grant) {
  AuthUser user=users.saveAndFlush(AuthUser.builder().username(prefix+"-"+roleCode.toLowerCase()).displayName("feedback-"+roleCode.toLowerCase())
   .passwordHash(encoder.encode(password())).enabled(true).mustChangePassword(false).authVersion(0).failedAttempts(0)
   .createdAt(Instant.now()).updatedAt(Instant.now()).roles(Set.of(roles.findByCode(roleCode).orElseThrow())).build());
  if(grant) scopes.saveAndFlush(ObsUserSystemScope.builder().userId(user.getId()).systemKey("mbank-demo")
    .createdAt(Instant.now()).grantedBy("test").build());
  return user;
 }
 AuthUser viewer(boolean grant) { return userWithRole("OPERATOR", grant); }
 String password() { return "P-"+prefix+"!9a"; }
 HttpClient login(AuthUser user) throws Exception {
  HttpClient c=client(); String token=csrf(c);
  var result=c.send(HttpRequest.newBuilder(uri("/api/v1/auth/login")).header("Content-Type","application/x-www-form-urlencoded")
   .header("X-XSRF-TOKEN",token).POST(HttpRequest.BodyPublishers.ofString("username="+user.getUsername()+"&password="+
    URLEncoder.encode(password(), StandardCharsets.UTF_8))).build(),HttpResponse.BodyHandlers.ofString());
  assertThat(result.statusCode()).isEqualTo(200); return c;
 }
 HttpClient client() { return HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build(); }
 URI uri(String path) { return URI.create("http://127.0.0.1:"+port+path); }
 String csrf(HttpClient c) throws Exception { return mapper.readTree(c.send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).GET().build(),
  HttpResponse.BodyHandlers.ofString()).body()).path("data").path("token").asText(); }
 HttpResponse<String> post(HttpClient c, String path, Map<String,String> body, boolean withCsrf) throws Exception {
  var b=HttpRequest.newBuilder(uri(path)).header("Content-Type","application/json");
  if(withCsrf) b.header("X-XSRF-TOKEN",csrf(c));
  return c.send(b.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
 }
 Map<String,String> payload(String sid, String... identity) {
  var b=new LinkedHashMap<String,String>(); b.put("sessionId",sid); b.put("rating","satisfied");
  if(identity.length>0) b.put("systemKey",identity[0]); if(identity.length>1) b.put("producer",identity[1]); return b;
 }
 String rating(Session s) { return sessions.findById(s.getId()).orElseThrow().getSatisfactionRating(); }

 @Test void preciseProducerWriteChangesExactlyOneRowAndNotBusinessEndTime() throws Exception {
  var p=row("mbank-demo","p",prefix); var q=row("mbank-demo","q",prefix); var b=row("other-system","r",prefix);
  var c=login(viewer(true));
  assertThat(post(c,"/api/v1/ai/satisfaction",payload(prefix,"mbank-demo","p"),true).statusCode()).isEqualTo(200);
  assertThat(rating(p)).isEqualTo("satisfied"); assertThat(rating(q)).isNull(); assertThat(rating(b)).isNull();
  assertThat(sessions.findById(p.getId()).orElseThrow().getEndTime()).isEqualTo(p.getEndTime());
 }
 @Test void legacyResolutionIsAuthorizedUniqueOr409NeverLatest() throws Exception {
  var p=row("mbank-demo","p",prefix); var b=row("other-system","r",prefix); var c=login(viewer(true));
  assertThat(post(c,"/api/v1/ai/satisfaction",payload(prefix),true).statusCode()).isEqualTo(200);
  assertThat(rating(p)).isEqualTo("satisfied"); assertThat(rating(b)).isNull();
  var q=row("mbank-demo","q",prefix);
  var response=post(c,"/api/v1/ai/satisfaction",payload(prefix),true);
  assertThat(response.statusCode()).isEqualTo(409); assertThat(response.body()).doesNotContain("other-system");
  assertThat(rating(q)).isNull();
 }
 @Test void foreignUnknownAndRevokedAreIdentical404WithZeroWrites() throws Exception {
  var foreign=row("other-system","r",prefix); var own=row("mbank-demo","p",prefix+"own"); var u=viewer(true); var c=login(u);
  var f=post(c,"/api/v1/ai/satisfaction",payload(prefix),true);
  var missing=post(c,"/api/v1/ai/satisfaction",payload(prefix+"missing"),true);
  assertThat(f.statusCode()).isEqualTo(404); assertThat(f.body()).isEqualTo(missing.body());
  assertThat(post(c,"/api/v1/ai/satisfaction",payload(prefix,"other-system","r"),true).statusCode()).isEqualTo(404);
  scopes.deleteAll(scopes.findByUserIdOrderBySystemKeyAsc(u.getId())); scopes.flush();
  assertThat(post(c,"/api/v1/ai/satisfaction",payload(prefix+"own","mbank-demo","p"),true).statusCode()).isEqualTo(404);
  assertThat(rating(foreign)).isNull(); assertThat(rating(own)).isNull();
  assertThat(audits.findAll()).anySatisfy(a -> { assertThat(a.getActorUserId()).isEqualTo(u.getId());
   assertThat(a.getAction()).isEqualTo("ACCESS_DENIED"); assertThat(a.getRequestId()).isNotBlank(); });
 }
 @Test void viewerWithSystemScopeAndCsrfIsForbiddenFromSatisfactionWrite() throws Exception {
  var s=row("mbank-demo","p",prefix);
  var c=login(userWithRole("VIEWER", true));
  assertThat(post(c,"/api/v1/ai/satisfaction",payload(prefix,"mbank-demo","p"),true).statusCode()).isEqualTo(403);
  assertThat(rating(s)).isNull();
 }
 @Test void anonymousCsrfAndPartialIdentityNeverWrite() throws Exception {
  var s=row("mbank-demo","p",prefix); var c=login(viewer(true));
  assertThat(post(client(),"/api/v1/ai/satisfaction",payload(prefix),true).statusCode()).isEqualTo(401);
  assertThat(post(c,"/api/v1/ai/satisfaction",payload(prefix),false).statusCode()).isEqualTo(403);
  assertThat(post(c,"/api/v1/ai/satisfaction",payload(prefix,"mbank-demo"),true).statusCode()).isEqualTo(400);
  assertThat(rating(s)).isNull();
 }
 void presentation(String sid, String aid, String hash) {
  presented.saveAndFlush(AnswerPresented.builder().eventId(UUID.randomUUID().toString()).sessionId(sid).turnId(aid)
   .answerId(aid).userIdHash(hash).answerStatus("COMPLETED").presentedAt(Instant.now()).presentationVersion(1).build());
 }
 @Test void publicCompatibilityAcceptsPresentedLateDemoButRefusesForeignAndAmbiguousIdentity() throws Exception {
  var c=client(); String aid=prefix+"answer"; presentation(prefix,aid,"a".repeat(64));
  var body=payload(prefix); body.put("messageId",aid);
  assertThat(post(c,"/api/v1/public/answer-feedback",body,false).statusCode()).isEqualTo(200);
  long before=feedback.count(); var foreign=row("other-system","r",prefix);
  body.put("rating","unsatisfied");
  assertThat(post(c,"/api/v1/public/answer-feedback",body,false).statusCode()).isEqualTo(404);
  assertThat(feedback.count()).isEqualTo(before); assertThat(rating(foreign)).isNull();
  assertThat(feedback.findAll().stream().filter(f -> aid.equals(f.getAnswerId())).findFirst().orElseThrow().getRating()).isEqualTo("satisfied");
  String second=prefix+"2"; presentation(second,aid+"2","a".repeat(64)); presentation(second,aid+"2","b".repeat(64));
  assertThat(post(c,"/api/v1/public/answer-feedback",Map.of("sessionId",second,"messageId",aid+"2","rating","satisfied"),false).statusCode()).isEqualTo(404);
  assertThat(feedback.count()).isEqualTo(before);
 }
 @Test void answerWriteNeverDowngradesOrUsesUnscopedTablesForOtherProducer() throws Exception {
  var own=row("mbank-demo","p",prefix); presentation(prefix,prefix+"a","a".repeat(64)); var c=login(viewer(true));
  var body=payload(prefix,"mbank-demo","p"); body.put("messageId",prefix+"a"); long before=feedback.count();
  assertThat(post(c,"/api/v1/ai/satisfaction",body,true).statusCode()).isEqualTo(404);
  assertThat(feedback.count()).isEqualTo(before); assertThat(rating(own)).isNull();
 }
 @Test void zeroScopeCannotWriteAndPublicIdentityClaimsAreRejected() throws Exception {
  var s=row("mbank-demo","mobile-ai-bank-agent",prefix); var c=login(viewer(false));
  assertThat(post(c,"/api/v1/ai/satisfaction",payload(prefix,"mbank-demo","mobile-ai-bank-agent"),true).statusCode()).isEqualTo(404);
  var body=payload(prefix,"mbank-demo","mobile-ai-bank-agent"); body.put("messageId",prefix+"a");
  assertThat(post(client(),"/api/v1/public/answer-feedback",body,false).statusCode()).isEqualTo(400);
  assertThat(rating(s)).isNull();
 }
 @Test void trustedDemoAnswerIsCompatibleAndCollisionCannotChangeIt() throws Exception {
  var s=row("mbank-demo","mobile-ai-bank-agent",prefix); presentation(prefix,prefix+"a","a".repeat(64));
  var c=login(viewer(true)); var body=payload(prefix,"mbank-demo","mobile-ai-bank-agent"); body.put("messageId",prefix+"a");
  assertThat(post(c,"/api/v1/ai/satisfaction",body,true).statusCode()).isEqualTo(200);
  assertThat(rating(s)).isNull(); long before=feedback.count();
  row("mbank-demo","other-producer",prefix); body.put("rating","unsatisfied");
  assertThat(post(c,"/api/v1/ai/satisfaction",body,true).statusCode()).isEqualTo(404);
  body.remove("systemKey"); body.remove("producer");
  assertThat(post(client(),"/api/v1/public/answer-feedback",body,false).statusCode()).isEqualTo(404);
  assertThat(feedback.count()).isEqualTo(before);
  assertThat(feedback.findAll().stream().filter(f -> (prefix+"a").equals(f.getAnswerId())).findFirst().orElseThrow().getRating()).isEqualTo("satisfied");
 }
}
