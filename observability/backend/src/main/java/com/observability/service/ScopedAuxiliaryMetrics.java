package com.observability.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.model.MetricsAgg;
import com.observability.security.SystemQueryScope;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.*;

/** UI adapters read authoritative facts through the SQL MetricQueryPort, never legacy counters. */
@Component
public class ScopedAuxiliaryMetrics {
    private final MetricQueryPort port;
    private final BackendMetricCatalog catalog;
    private final ObjectMapper mapper;
    public ScopedAuxiliaryMetrics(@Qualifier("sqlMetricQueryAdapter") MetricQueryPort port,
                                  BackendMetricCatalog catalog,ObjectMapper mapper) {
        this.port=port; this.catalog=catalog; this.mapper=mapper;
    }
    public MetricQueryResult query(String id,Instant from,Instant to,String step,SystemQueryScope scope) {
        if(scope==null || scope.readableSystemKeys().isEmpty())
            throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        MetricQuery query=catalog.governQuery(id,null,from,to,step,Map.of())
                .withGrantedSystemKeys(scope.readableSystemKeys());
        if(scope.requestedSystemKey()!=null && !scope.requestedSystemKey().isBlank()) query=query.withSystemKey(scope.requestedSystemKey().trim());
        MetricDataStatus directoryStatus=catalog.describe(id).directoryDataStatus();
        if(directoryStatus!=null) return ScopedMetricQueryResults.queryEachSystem(query,
                scoped -> MetricQueryResult.empty(scoped,directoryStatus,"catalog"));
        return port.query(query);
    }
    public List<MetricsAgg> rows(String id,Instant from,Instant to,String step,SystemQueryScope scope) {
        return rows(query(id,from,to,step,scope));
    }
    public List<MetricsAgg> rows(MetricQueryResult result) {
        List<MetricsAgg> rows=new ArrayList<>();
        for(MetricPoint point:result.points()) {
            if(point.value()==null) continue;
            Map<String,String> tags=new LinkedHashMap<>(point.tags());
            alias(tags,"model","gen_ai.request.model","gen_ai.response.model","model.name");
            alias(tags,"agent.name","gen_ai.agent.name");
            try {
                MetricsAgg row=new MetricsAgg(result.metricId(),mapper.writeValueAsString(tags),point.value(),result.window(),point.timestamp());
                row.setSystemKey(point.systemKey()!=null?point.systemKey():tags.get("system_key")); rows.add(row);
            } catch(JsonProcessingException impossible) { throw new IllegalStateException(impossible); }
        }
        return rows;
    }
    private void alias(Map<String,String> tags,String target,String... aliases) {
        if(tags.containsKey(target)) return;
        for(String alias:aliases) if(tags.containsKey(alias)) { tags.put(target,tags.get(alias)); return; }
    }
}
