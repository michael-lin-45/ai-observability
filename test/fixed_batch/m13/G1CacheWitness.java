package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** Offline only. No Spring context or Redis connection. Observe the key passed by the frozen query method. */
public final class G1CacheWitness {
    private static final class ReadOnly extends StringRedisTemplate {
        String payload;
        final List<String> reads = Collections.synchronizedList(new ArrayList<>());

        @Override @SuppressWarnings("unchecked")
        public ValueOperations<String, String> opsForValue() {
            return (ValueOperations<String, String>) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{ValueOperations.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("get") || args.length != 1) throw new AssertionError(method);
                    reads.add((String) args[0]);
                    return payload;
                });
        }
    }

    public static void main(String[] args) throws Exception {
        var json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        var in = json.readTree(System.in);
        var catalog = new BackendMetricCatalog();
        var store = new ReadOnly();
        String ns = in.required("namespace").asText();
        var cache = new CachedMetricQueryService(store, json, Clock.systemUTC(), ns,
            Duration.ofMinutes(1), Duration.ofMinutes(10), Duration.ofSeconds(1), Duration.ofSeconds(3),
            catalog::catalogVersion, 262144);
        var prefix = cache.getClass().getDeclaredField("keyPrefix");
        prefix.setAccessible(true);
        var fp = cache.getClass().getDeclaredMethod("fingerprint", MetricQuery.class);
        fp.setAccessible(true);
        var proof = new LinkedHashMap<String,Object>();
        proof.put("catalogVersion", catalog.catalogVersion());
        proof.put("sourceSha256", catalog.sourceSha256());
        proof.put("contentSha256", catalog.contentSha256());
        proof.put("catalogResource", catalog.getClass().getResource("/observability/metric-catalog-v1.yaml").toString());
        proof.put("cacheClass", cache.getClass().getResource("CachedMetricQueryService.class").toString());
        proof.put("catalogClass", catalog.getClass().getResource("BackendMetricCatalog.class").toString());
        proof.put("keyPrefix", prefix.get(cache));
        var rows = new LinkedHashMap<String,Object>();
        for (var spec : in.required("targets")) {
            String id = spec.required("metricId").asText();
            var q = catalog.governQuery(id, null, Instant.parse(in.required("from").asText()),
                Instant.parse(in.required("to").asText()), in.required("step").asText(), Map.of())
                .withGrantedSystemKeys(Arrays.asList(json.treeToValue(in.required("grants"), String[].class)))
                .withSystemKey(in.required("systemKey").asText());
            var point = new MetricPoint(q.to(), spec.required("value").doubleValue(), null, null,
                null, null, null, q.tags(), q.systemKey());
            var obj = new MetricQueryResult(id, q.canonicalName(), q.window(), List.of(point),
                MetricDataStatus.FRESH, Instant.now(), 0, "dirty-redis");
            store.payload = json.writeValueAsString(obj);
            store.reads.clear();
            var hit = cache.query(q, () -> { throw new AssertionError("unexpected cache miss " + id); });
            String digest = (String) fp.invoke(cache, q);
            if (!store.reads.equals(List.of(prefix.get(cache) + digest)) || !"redis-cache".equals(hit.source())
                    || !hit.points().equals(obj.points())) throw new AssertionError("cache hit mismatch " + id);
            rows.put(id, Map.of("query", q, "authorized", q.readableSystemKeys(), "fingerprint", digest,
                "observedGetKey", store.reads.get(0), "encoded", store.payload, "hit", hit));
        }
        proof.put("targets", rows);
        System.out.println("G1_WITNESS=" + json.writeValueAsString(proof));
    }
}
