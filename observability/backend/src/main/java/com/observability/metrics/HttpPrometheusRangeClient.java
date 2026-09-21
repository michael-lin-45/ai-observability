package com.observability.metrics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Prometheus {@code /api/v1/query_range} JSON client. */
@Component
public class HttpPrometheusRangeClient implements PrometheusRangeClient {

    private final RestClient.Builder builder;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private RestClient client;
    private final ObjectMapper objectMapper;
    private final String baseUrl;

    public HttpPrometheusRangeClient(
            RestClient.Builder builder,
            ObjectMapper objectMapper,
            @Value("${observability.metrics.prometheus.base-url:http://127.0.0.1:9091}") String baseUrl,
            @Value("${observability.metrics.prometheus.connect-timeout:3s}") Duration connectTimeout,
            @Value("${observability.metrics.prometheus.read-timeout:10s}") Duration readTimeout) {
        this.builder = builder;
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        this.client = builder.build();
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl;
    }

    /**
     * 容器启动时把超时装进注入的 builder（无超时的出站调用会让 Prometheus 挂起时批查询线程
     * 被无限占住，对照 Redis 路径的 250ms 超时范本）。放在 PostConstruct 而非构造器，
     * 是为了不覆盖测试里 MockRestServiceServer 绑定到 builder 的 mock 请求工厂。
     */
    @PostConstruct
    void applyTimeouts() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        this.client = builder.requestFactory(requestFactory).build();
    }

    @Override
    public List<PrometheusSeries> queryRange(String promql, Instant from, Instant to, String step) {
        try {
            URI target = UriComponentsBuilder.fromUriString(baseUrl)
                    .path("/api/v1/query_range")
                    .queryParam("query", "{query}")
                    .queryParam("start", "{start}")
                    .queryParam("end", "{end}")
                    .queryParam("step", "{step}")
                    .encode()
                    .buildAndExpand(Map.of(
                            "query", promql,
                            "start", from.toString(),
                            "end", to.toString(),
                            "step", step))
                    .toUri();
            String body = client.get()
                    .uri(target)
                    .retrieve()
                    .body(String.class);
            return parse(body);
        } catch (MetricSourceUnavailableException e) {
            throw e;
        } catch (Exception e) {
            throw new MetricSourceUnavailableException("Prometheus range query failed", e);
        }
    }

    private List<PrometheusSeries> parse(String body) throws Exception {
        JsonNode root = objectMapper.readTree(body);
        if (!"success".equals(root.path("status").asText())) {
            throw new MetricSourceUnavailableException("Prometheus returned a non-success status");
        }
        JsonNode result = root.path("data").path("result");
        if (!result.isArray()) {
            throw new MetricSourceUnavailableException("Prometheus returned an invalid matrix response");
        }
        List<PrometheusSeries> series = new ArrayList<>();
        for (JsonNode item : result) {
            Map<String, String> labels = new LinkedHashMap<>();
            item.path("metric").properties()
                    .forEach(entry -> labels.put(entry.getKey(), entry.getValue().asText()));
            List<PrometheusSample> samples = new ArrayList<>();
            for (JsonNode pair : item.path("values")) {
                if (!pair.isArray() || pair.size() < 2) {
                    continue;
                }
                BigDecimal epoch = pair.get(0).decimalValue();
                long seconds = epoch.longValue();
                int nanos = epoch.subtract(BigDecimal.valueOf(seconds))
                        .movePointRight(9).intValue();
                Double value = parseSampleValue(pair.get(1).asText());
                if (value != null) {
                    samples.add(new PrometheusSample(Instant.ofEpochSecond(seconds, nanos), value));
                }
            }
            series.add(new PrometheusSeries(labels, samples));
        }
        return List.copyOf(series);
    }

    /** Prom matrix uses NaN/+Inf/-Inf; those must not fail the whole 6h query. */
    static Double parseSampleValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if ("NaN".equalsIgnoreCase(raw)
                || "+Inf".equals(raw)
                || "-Inf".equals(raw)
                || "Inf".equals(raw)
                || "Infinity".equalsIgnoreCase(raw)
                || "+Infinity".equalsIgnoreCase(raw)
                || "-Infinity".equalsIgnoreCase(raw)) {
            return null;
        }
        try {
            double value = Double.parseDouble(raw);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
