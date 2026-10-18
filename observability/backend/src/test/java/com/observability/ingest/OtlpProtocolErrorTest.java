package com.observability.ingest;

import com.google.rpc.Status;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.*;

class OtlpProtocolErrorTest {
    @ParameterizedTest @CsvSource({"400,3", "401,16", "403,7", "408,4", "413,8", "415,3", "429,8", "500,13", "503,14", "504,4"})
    void protocolErrorsNeverSayRpcOk(int http, int rpc) throws Exception {
        var response = OtlpProtocolError.binary(http, "SAFE_REASON");
        assertThat(response.getStatusCode().value()).isEqualTo(http);
        assertThat(Status.parseFrom(response.getBody()).getCode()).isEqualTo(rpc);
        assertThat(Status.parseFrom(response.getBody()).getMessage()).isEqualTo("SAFE_REASON");
    }
}
