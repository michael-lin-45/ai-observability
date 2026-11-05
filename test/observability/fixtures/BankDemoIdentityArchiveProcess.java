package bankidentity.testsupport;

import com.bankdemo.jiuwen.result.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openjiuwen.service.adapters.common.middleware.redis.JedisPooledRuntimeRedisClient;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import redis.clients.jedis.JedisPooled;

/** Packaged-library verification only. Temporary credentials are generated in-process and never emitted. */
public final class BankDemoIdentityArchiveProcess {
    public static void main(String[] args) throws Exception {
        int port=Integer.parseInt(args[0]);long expected=Long.parseLong(args[1]);Path output=Path.of(args[2]);
        byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);
        String opaque=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(opaque.getBytes(StandardCharsets.UTF_8)));
        long now=System.currentTimeMillis();var clock=Clock.systemUTC();
        var row=new BankDemoCallerVerifier.Credential(digest,"owned-artifact-issuer","owned-artifact-caller",1,true,now-1000,now+60_000);
        var catalog=new AtomicReference<>(List.of(row));
        var verifier=new BankDemoCallerVerifier("DEMO_SIMULATION","owned-artifact-bank",catalog::get,clock);
        try(var redis=new JedisPooled("127.0.0.1",port)) {
            if(!redis.info("server").lines().anyMatch(s->s.equals("process_id:"+expected)))throw new IllegalStateException("IDENTITY_REDIS_OWNER");
            var ownership=new BankDemoSessionOwnership(new JedisPooledRuntimeRedisClient(redis),verifier,clock);
            String authorization="Bearer "+opaque;String request=UUID.randomUUID().toString();
            var original=ownership.createNewSession(authorization,request);
            new BankDemoSessionAccess(ownership,()->authorization).authenticateAndAuthorize(original.sessionId());
            var replay=ownership.createNewSession(authorization,request);
            if(!original.sessionId().equals(replay.sessionId()) || original.replayed() || !replay.replayed())throw new IllegalStateException("IDENTITY_ORIGINAL_SESSION");
            catalog.set(List.of(new BankDemoCallerVerifier.Credential(digest,row.issuer(),row.subject(),1,false,now-1000,now+60_000)));
            boolean denied=false;
            try { ownership.requireOwner(authorization,original.sessionId()); }
            catch(BankDemoCallerVerifier.Failure failure) { denied=failure.kind()==BankDemoCallerVerifier.Kind.UNAUTHENTICATED; }
            if(!denied)throw new IllegalStateException("IDENTITY_REVOKED_CALLER_ACCEPTED");
            var loaded=new LinkedHashMap<String,Object>();
            for(Class<?> type:List.of(BankDemoCallerVerifier.class,BankDemoCallerVerifier.Credential.class,
                    BankDemoCallerVerifier.Caller.class,BankDemoCallerVerifier.Kind.class,BankDemoCallerVerifier.Failure.class,
                    BankDemoSessionOwnership.class,BankDemoSessionOwnership.CreatedSession.class,BankDemoSessionAccess.class)) {
                try(var stream=type.getResourceAsStream("/"+type.getName().replace('.','/')+".class")) {
                    if(stream==null)throw new IllegalStateException("IDENTITY_CLASS_MISSING");
                    loaded.put(type.getName(),Map.of("source",type.getProtectionDomain().getCodeSource().getLocation().toExternalForm(),
                            "sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes()))));
                }
            }
            new ObjectMapper().writeValue(output.toFile(),Map.of("verified",true,"session",original.sessionId(),
                    "ownerVerified",true,"originalCreationReplayed",true,"revokedCallerDenied",true,"loadedClasses",loaded,
                    "pid",ProcessHandle.current().pid(),"redisPid",expected));
        }
        System.out.println("IDENTITY_JAR_VERIFIED");
    }
}
