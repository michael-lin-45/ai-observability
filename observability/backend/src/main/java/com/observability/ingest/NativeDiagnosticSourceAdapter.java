package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** Private candidate: dedicated credential to server-admitted source. No HTTP filter, issuer or runtime attestation. */
public final class NativeDiagnosticSourceAdapter implements AutoCloseable {
    public enum Signal { TRACE, LOG, EVENT, METRICS }
    public record AdmittedSource(String credentialRef, String system, String producer, String service,
            String profile, String scope, String version, String approvedArtifactSha256,
            String admittedArtifactSha256, String admissionRef, String launcherRef,
            String deploymentRef, String instanceOwner, Instant validFrom, Instant validUntil) {
        public AdmittedSource {
            for(String v:List.of(Objects.requireNonNull(credentialRef),Objects.requireNonNull(system),
                    Objects.requireNonNull(producer),Objects.requireNonNull(service),Objects.requireNonNull(profile),
                    Objects.requireNonNull(scope),Objects.requireNonNull(admissionRef),Objects.requireNonNull(launcherRef),
                    Objects.requireNonNull(deploymentRef),Objects.requireNonNull(instanceOwner))) {
                if(!v.matches("[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}"))throw new IllegalArgumentException("Invalid admitted source metadata");
            }
            if(!system.matches("[A-Za-z0-9][A-Za-z0-9-]{0,63}")||!sha(approvedArtifactSha256)
                    ||!Objects.equals(approvedArtifactSha256,admittedArtifactSha256)
                    ||(version!=null&&!version.matches("[A-Za-z0-9_.-]{0,64}"))
                    ||validFrom==null||validUntil==null||!validUntil.isAfter(validFrom))
                throw new IllegalArgumentException("Invalid source artifact or admission deadline");
        }
        private static boolean sha(String v){return v!=null&&v.matches("[0-9a-f]{64}");}
        @Override public String toString(){return "AdmittedDiagnosticSource[REDACTED]";}
    }
    public record WireSource(String system,String producer,String service,String scope,String version) { }
    public record Result(String status,Map<String,String> diagnostics,Map<String,String> refused) {
        public Result{diagnostics=Map.copyOf(diagnostics);refused=Map.copyOf(refused);}
    }
    /** Opaque handle minted by this adapter only, with no secret or body-derived authority. */
    public static final class AuthenticatedSource {
        private final NativeDiagnosticSourceAdapter owner;
        private boolean released;
        private AuthenticatedSource(NativeDiagnosticSourceAdapter owner){this.owner=owner;}
        @Override public String toString(){return "AuthenticatedDiagnosticSource[REDACTED]";}
    }
    private final Clock clock;
    private final boolean enabled;
    private final AdmittedSource source;
    private final byte[] credential;
    private final NativeDiagnosticProjection projection;
    private boolean revoked,closed;
    public NativeDiagnosticSourceAdapter(){this(false,Clock.systemUTC(),List.of(),null);}
    /** Server-only configuration seam. Registration data alone is not credential authentication. */
    public NativeDiagnosticSourceAdapter(boolean enabled,Clock clock,List<AdmittedSource> registrations,byte[] dedicatedCredential){
        this.enabled=enabled;this.clock=Objects.requireNonNull(clock);
        var records=registrations==null?List.<AdmittedSource>of():List.copyOf(registrations);
        boolean configured=enabled&&records.size()==1&&dedicatedCredential!=null&&dedicatedCredential.length>=32&&dedicatedCredential.length<=256;
        source=configured?records.get(0):null;
        credential=configured?dedicatedCredential.clone():new byte[0];
        if(source==null){projection=new NativeDiagnosticProjection();}
        else {var id=new NativeDiagnosticProjection.Identity(source.system(),source.producer(),source.service(),source.profile());
            projection=new NativeDiagnosticProjection(true,List.of(new NativeDiagnosticProjection.Policy(id,source.scope(),source.version(),source.approvedArtifactSha256())));}
    }
    /** Non-consuming authentication, no slot, renewal, token issuance, request body, or caller boolean accepted. */
    public synchronized Optional<AuthenticatedSource> authenticate(byte[] presentedDedicatedCredential){
        if(!live()||presentedDedicatedCredential==null||presentedDedicatedCredential.length<32||presentedDedicatedCredential.length>256
                ||!MessageDigest.isEqual(credential,presentedDedicatedCredential))return Optional.empty();
        return Optional.of(new AuthenticatedSource(this));
    }
    public synchronized Result traceDiagnostics(AuthenticatedSource context,Signal signal,WireSource wire,JsonNode attributes){
        if(!enabled)return empty("NOT_ENABLED");
        if(context==null||context.owner!=this||context.released||!live())return empty("UNTRUSTED_CONTEXT");
        if(signal!=Signal.TRACE)return empty("WRONG_SIGNAL");
        if(wire==null)return empty("NO_MATCH");
        var id=new NativeDiagnosticProjection.Identity(source.system(),source.producer(),source.service(),source.profile());
        var envelope=new NativeDiagnosticProjection.Envelope(wire.system(),wire.producer(),wire.service(),wire.scope(),wire.version());
        var result=projection.traceDiagnostics(new NativeDiagnosticProjection.ServerContext(id),NativeDiagnosticProjection.Signal.TRACE,envelope,attributes);
        if(!live())return empty("UNTRUSTED_CONTEXT");
        return new Result(result.status().name(),result.diagnostics(),result.refused());
    }
    private boolean live(){
        if(!enabled||source==null||revoked||closed)return false;
        Instant now;try{now=clock.instant();}catch(RuntimeException unavailable){return false;}
        if(!now.isBefore(source.validUntil())){revoked=true;Arrays.fill(credential,(byte)0);return false;}
        return !now.isBefore(source.validFrom());
    }
    private static Result empty(String status){return new Result(status,Map.of(),Map.of());}
    /** Called by a future deployment owner idle sweep; this helper starts no background task. */
    public synchronized boolean expireIfDue(){
        if(source==null||closed||revoked)return false;
        Instant now;try{now=clock.instant();}catch(RuntimeException unavailable){return false;}
        if(now.isBefore(source.validUntil()))return false;revoke();return true;
    }
    public synchronized boolean isLiveContext(AuthenticatedSource context){return context!=null&&context.owner==this&&!context.released&&live();}
    public synchronized void release(AuthenticatedSource context){if(context!=null&&context.owner==this)context.released=true;}
    public synchronized void revoke(){revoked=true;Arrays.fill(credential,(byte)0);}
    @Override public synchronized void close(){closed=true;Arrays.fill(credential,(byte)0);}
}
