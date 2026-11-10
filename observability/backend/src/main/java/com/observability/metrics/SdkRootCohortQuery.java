package com.observability.metrics;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
@ConditionalOnProperty(name = SdkRootCohortQuery.ENABLED, havingValue = "true")
public class SdkRootCohortQuery implements MetricQueryPort {
    public static final String ENABLED = "observability.metrics.sdk-root-cohort-v1-enabled";
    public static final int MAX_BODY = 256 * 1024;
    private static final String SOURCE = "sql-sdk-root-cohort-v1";
    private static final String PREFIX = "observability.metrics.sdk-root-cohort.";
    private static final String VERSION = "SDK_ROOT_LIFECYCLE_FACT_V1";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .withCoercionConfigDefaults(config -> config
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String system, agent, owner, epoch;
    private final long maxAge;
    private final SecretKeySpec signingKey;

    public SdkRootCohortQuery(JdbcTemplate jdbc, PlatformTransactionManager transactions, Environment env) {
        this.jdbc = jdbc;
        tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        system = setting(env, "system-key");
        agent = setting(env, "agent-id");
        owner = setting(env, "source-owner");
        epoch = setting(env, "epoch");
        maxAge = env.getRequiredProperty(PREFIX + "max-proof-age-ms", Long.class);
        byte[] key = Base64.getDecoder().decode(env.getRequiredProperty("BANK_ROOT_COHORT_SIGNING_KEY"));
        if (maxAge < 100 || maxAge > 3_600_000 || key.length < 32) throw bad();
        signingKey = new SecretKeySpec(key, "HmacSHA256");
    }

    public String systemKey() {
        return system;
    }

    public String accept(byte[] bytes, String digest, String signature) {
        if (bytes.length == 0 || bytes.length > MAX_BODY || !hex(digest) || !hex(signature)
                || !digest.equals(sha(bytes)) || !MessageDigest.isEqual(HexFormat.of().parseHex(signature), mac(bytes))) {
            throw new SecurityException("ROOT_COHORT_AUTH_REQUIRED");
        }
        final Frame frame;
        try { frame = JSON.readValue(bytes, Frame.class); }
        catch (java.io.IOException invalid) { throw bad(); }
        if (frame == null || !system.equals(frame.systemKey()) || !agent.equals(frame.agentId())
                || !owner.equals(frame.sourceOwner()) || !epoch.equals(frame.epoch())) {
            throw new SecurityException("ROOT_COHORT_SCOPE_MISMATCH");
        }
        validate(frame, Instant.now().toEpochMilli());
        tx.executeWithoutResult(status -> persist(frame));
        // The outbox drops its pending bytes on this receipt. Flush H2 after the commit.
        jdbc.execute("CHECKPOINT SYNC");
        return digest;
    }

    private void validate(Frame frame, long now) {
        if (!"SDK_ROOT_COHORT_BATCH_V1".equals(frame.version()) || frame.fromMs() < 1
                || frame.throughMs() <= frame.fromMs() || frame.throughMs() > now
                || frame.expiresMs() != frame.fromMs() + maxAge || now >= frame.expiresMs()
                || frame.roots() == null || frame.roots().size() > 256) throw bad();
        var ids = new HashSet<String>();
        for (var root : frame.roots()) {
            if (root == null || !id(root.taskId()) || !ids.add(root.taskId()) || root.conflict() == null) throw bad();
            var birth = root.birth();
            if (!validFact(root.taskId(), birth, "BIRTH") || birth.generation() != 1 || birth.outcome() != null
                    || birth.sourceEventId() != null || birth.sourceSequence() != null || birth.sourceSchema() != null
                    || birth.sourceOccurredAt() != null || birth.observedMs() < frame.fromMs()
                    || birth.observedMs() >= frame.throughMs()) throw bad();
            var end = root.terminal();
            if (end != null && (!validFact(root.taskId(), end, "TERMINAL")
                    || (end.generation() == birth.generation() && !end.inputId().equals(birth.inputId()))
                    || end.observedMs() < birth.observedMs()
                    || end.observedMs() > now || !List.of("SUCCESS", "FAILED", "UNKNOWN", "UNSUPPORTED")
                       .contains(Objects.toString(end.outcome(), ""))
                    || !id(end.sourceEventId()) || end.sourceSequence() == null || end.sourceSequence() < 0
                    || !id(end.sourceSchema()) || !timestamp(end.sourceOccurredAt())
                    || (List.of("SUCCESS", "FAILED").contains(end.outcome()) && !"1.1".equals(end.sourceSchema())))) throw bad();
        }
    }

    private boolean validFact(String task, Fact fact, String kind) {
        return fact != null && kind.equals(fact.kind()) && id(fact.inputId()) && fact.generation() > 0
                && hex(fact.sdkReference()) && hex(fact.sdkTaskSha256())
                && hashJson(List.of(VERSION, kind, system, agent, owner, task)).equals(fact.id());
    }

    private void persist(Frame frame) {
        var ordered = frame.roots().stream().sorted(java.util.Comparator.comparing(Root::taskId)).toList();
        var roster = hashJson(ordered.stream().map(r -> List.of(r.taskId(), r.birth())).toList());
        var cover = new Cover(agent, owner, epoch, frame.fromMs(), frame.throughMs(), frame.expiresMs(), roster, ordered.size());
        var current = jdbc.query("""
                select agent_id, source_owner, epoch_id, covered_from, covered_through, expires_at, roster_sha, root_count
                from obs_sdk_root_source_coverage where system_key=? for update
                """, (rs,i) -> new Cover(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),
                        rs.getLong(5),rs.getLong(6),rs.getString(7),rs.getInt(8)), system);
        if (current.isEmpty()) {
            jdbc.update("insert into obs_sdk_root_source_coverage values(?,?,?,?,?,?,?,?,?,false)",
                    system, agent, owner, epoch, cover.from(), cover.through(), cover.expires(), roster, ordered.size());
            for (var root : ordered) {
                var end = root.terminal();
                jdbc.update("insert into obs_sdk_root_lifecycle_fact values(?,?,?,?,?,?,?)", system, root.taskId(),
                        root.birth().observedMs(), end == null ? null : end.observedMs(), end == null ? null : end.outcome(),
                        end == null ? null : hashJson(end), root.conflict());
            }
        } else if (!cover.equals(current.get(0))) {
            invalidate();
        } else {
            for (var root : ordered) reconcile(root);
        }
    }

    private void reconcile(Root root) {
        var old = jdbc.query("select terminal_sha from obs_sdk_root_lifecycle_fact where system_key=? and task_id=?",
                (rs,i) -> rs.getString(1), system, root.taskId());
        if (old.size() != 1) { invalidate(); return; }
        var end = root.terminal();
        String hash = end == null ? null : hashJson(end);
        if (root.conflict() || old.get(0) != null && hash != null && !hash.equals(old.get(0))) {
            jdbc.update("update obs_sdk_root_lifecycle_fact set conflict=true where system_key=? and task_id=?", system, root.taskId());
        } else if (old.get(0) == null && end != null) {
            jdbc.update("update obs_sdk_root_lifecycle_fact set terminal_at=?,outcome=?,terminal_sha=? where system_key=? and task_id=?",
                    end.observedMs(),end.outcome(),hash,system,root.taskId());
        }
    }

    private void invalidate() {
        jdbc.update("update obs_sdk_root_source_coverage set conflict=true where system_key=?",system);
    }

    @Override public MetricQueryResult query(MetricQuery query) {
        if (!"AGT-002".equals(query.metricId()) || !query.readableSystemKeys().equals(List.of(system))
                || !query.tags().isEmpty() || !query.from().isBefore(query.to())) return MetricQueryResult.noData(query,SOURCE);
        long from = ceilingMs(query.from()), to = ceilingMs(query.to()), now = Instant.now().toEpochMilli();
        final Counts r;
        try {
            r = jdbc.queryForObject("""
                select count(*), coalesce(sum(case when not f.conflict and f.terminal_at < ?
                    and f.outcome in ('SUCCESS','FAILED') then 1 else 0 end),0),
                    coalesce(sum(case when not f.conflict and f.terminal_at < ? and f.outcome='SUCCESS' then 1 else 0 end),0),
                    max(c.covered_through)
                from obs_sdk_root_lifecycle_fact f join obs_sdk_root_source_coverage c on c.system_key=f.system_key
                where c.system_key=? and c.agent_id=? and c.source_owner=? and c.epoch_id=?
                    and not c.conflict and c.covered_from<=? and c.covered_through>=? and c.expires_at>?
                    and c.root_count=(select count(*) from obs_sdk_root_lifecycle_fact all_roots where all_roots.system_key=c.system_key)
                    and f.born_at>=? and f.born_at<?
                """, (rs,i) -> new Counts(rs.getInt(1),rs.getInt(2),rs.getInt(3),rs.getLong(4)),
                to,to,system,agent,owner,epoch,from,to,now,from,to);
        } catch (org.springframework.dao.DataAccessException unavailable) {
            return MetricQueryResult.noData(query,SOURCE);
        }
        if (r == null || r.roots() == 0 || r.roots() != r.terminal()) return MetricQueryResult.noData(query,SOURCE);
        var point = new MetricPoint(query.to(), (double)r.success()/r.roots(), (double)r.roots(), null,null,null,null,Map.of(),system);
        return new MetricQueryResult(query.metricId(),query.canonicalName(),query.window(),List.of(point),
                MetricDataStatus.FRESH,Instant.ofEpochMilli(r.through()),Math.max(0,(now-r.through())/1000),SOURCE);
    }

    private static long ceilingMs(Instant value) {
        return value.toEpochMilli() + (value.getNano() % 1_000_000 == 0 ? 0 : 1);
    }
    private static String hashJson(Object value) {
        try { return sha(JSON.writeValueAsBytes(value)); }
        catch (java.io.IOException ex) { throw new IllegalStateException("ROOT_COHORT_ENCODE_FAILED", ex); }
    }
    private static String sha(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private byte[] mac(byte[] data) {
        try { var mac = Mac.getInstance("HmacSHA256"); mac.init(signingKey); return mac.doFinal(data); }
        catch (java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    private static String setting(Environment env, String name) {
        String value=env.getRequiredProperty(PREFIX+name);
        if (!value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}")) throw bad();
        return value;
    }
    private static boolean id(String x) { return x!=null && !x.isBlank() && x.length()<=256 && x.chars().noneMatch(Character::isISOControl); }
    private static boolean timestamp(String value) {
        if (!id(value)) return false;
        try { Instant.parse(value); return true; }
        catch (java.time.format.DateTimeParseException invalid) { return false; }
    }
    private static boolean hex(String x) { return x!=null && x.matches("[0-9a-f]{64}"); }
    private static IllegalArgumentException bad() { return new IllegalArgumentException("ROOT_COHORT_SCHEMA_INVALID"); }

    private record Counts(int roots,int terminal,int success,long through) {}
    private record Cover(String agent,String owner,String epoch,long from,long through,long expires,String rosterSha,int roots) {}
    private record Frame(String version,String systemKey,String agentId,String sourceOwner,String epoch,
                         long fromMs,long throughMs,long expiresMs,List<Root> roots) {}
    private record Root(String taskId,Fact birth,Fact terminal,Boolean conflict) {}
    private record Fact(String id,String kind,String inputId,long generation,String sdkReference,String sdkTaskSha256,
                        String outcome,String sourceEventId,Long sourceSequence,String sourceSchema,String sourceOccurredAt,long observedMs) {}
}
