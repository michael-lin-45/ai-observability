package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HttpPrometheusRangeClientTest {

    @Test
    void parsesQuotedPrometheusMatrixSamples() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(containsString("/api/v1/query_range")))
                .andRespond(withSuccess("""
                        {"status":"success","data":{"resultType":"matrix","result":[{
                          "metric":{"__name__":"workbuddy:metric:window_value","metric_id":"RUN-005","statistic":"p95","window":"5m"},
                          "values":[[1787652240.5,"780.25"]]
                        }]}}
                        """, MediaType.APPLICATION_JSON));
        HttpPrometheusRangeClient client = new HttpPrometheusRangeClient(
                builder, new ObjectMapper(), "http://prometheus.invalid", Duration.ofSeconds(3), Duration.ofSeconds(10));

        var result = client.queryRange(
                "workbuddy:metric:window_value{metric_id=\"RUN-005\"}",
                Instant.parse("2026-08-25T09:59:00Z"),
                Instant.parse("2026-08-25T10:04:00Z"),
                "5m");

        assertThat(result).singleElement().satisfies(series -> {
            assertThat(series.labels()).containsEntry("metric_id", "RUN-005");
            assertThat(series.samples()).singleElement().satisfies(sample -> {
                assertThat(sample.timestamp()).isEqualTo(Instant.parse("2026-08-25T10:04:00.500Z"));
                assertThat(sample.value()).isEqualTo(780.25);
            });
        });
        server.verify();
    }

    @Test
    void skipsPrometheusInfAndNaNWithoutFailingTheRange() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(containsString("/api/v1/query_range")))
                .andRespond(withSuccess("""
                        {"status":"success","data":{"resultType":"matrix","result":[{
                          "metric":{"__name__":"workbuddy:metric:window_value","metric_id":"AGT-002","statistic":"value","window":"5m"},
                          "values":[[1787652000,"0.8"],[1787652300,"+Inf"],[1787652600,"NaN"],[1787652900,"1"]]
                        }]}}
                        """, MediaType.APPLICATION_JSON));
        HttpPrometheusRangeClient client = new HttpPrometheusRangeClient(
                builder, new ObjectMapper(), "http://prometheus.invalid", Duration.ofSeconds(3), Duration.ofSeconds(10));

        var result = client.queryRange(
                "workbuddy:metric:window_value{metric_id=\"AGT-002\"}",
                Instant.parse("2026-08-25T09:59:00Z"),
                Instant.parse("2026-08-25T10:16:00Z"),
                "5m");

        assertThat(result).singleElement().satisfies(series -> {
            assertThat(series.samples()).extracting(PrometheusRangeClient.PrometheusSample::value)
                    .containsExactly(0.8, 1.0);
        });
        server.verify();
    }

    @Test
    void upstreamFailureUsesASanitizedException() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(containsString("/api/v1/query_range")))
                .andRespond(withServerError().body("sensitive upstream diagnostics"));
        HttpPrometheusRangeClient client = new HttpPrometheusRangeClient(
                builder, new ObjectMapper(), "http://prometheus.invalid", Duration.ofSeconds(3), Duration.ofSeconds(10));

        assertThatThrownBy(() -> client.queryRange(
                "up", Instant.EPOCH, Instant.EPOCH.plusSeconds(60), "1m"))
                .isInstanceOf(MetricSourceUnavailableException.class)
                .hasMessage("Prometheus range query failed")
                .hasMessageNotContaining("sensitive upstream diagnostics");
    }
}
