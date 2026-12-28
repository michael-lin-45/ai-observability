package com.observability.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class DifyNativeAdmissionMultiSourceTest {
    private static final String SYSTEM = "df-a";
    private static final String TENANT = "e50503c2-8b5f-41a3-8d00-31c74a4d9f16";
    private static final String APP_1 = "5b8edda1-2add-4605-a26f-fdb8e145722a";
    private static final String APP_2 = "af41209d-4d57-4706-b03a-b8d4b785ae61";
    private static final String REL_1 = "a2223feb-ce27-4188-903c-629c33836bbe";
    private static final String REL_2 = "85c9faa5-d32e-4a93-aeeb-ec439dc3cd49";

    private static String config(String apps, String releases) {
        return String.join(",", SYSTEM, TENANT, apps, releases, "dfe2e-one", "dify-native-export", "-", "-");
    }

    private static DifyNativeAdmission admission(String apps, String releases) {
        return new DifyNativeAdmission(mock(SystemResolver.class), config(apps, releases));
    }

    @Test void singleAppMultipleReleasesRemainsValid() {
        var subject = admission(APP_1, REL_1 + "+" + REL_2);
        assertThat(subject.allowsDomain(new DifySourceDomain(TENANT, APP_1, REL_1))).isTrue();
        assertThat(subject.allowsDomain(new DifySourceDomain(TENANT, APP_1, REL_2))).isTrue();
        assertThat(subject.allowsDomain(new DifySourceDomain(TENANT, APP_2, REL_1))).isFalse();
    }

    @Test void multipleAppReleasePairsAreMatchedPositionally() {
        var resolver = mock(SystemResolver.class);
        when(resolver.resolveProducer("df-agent")).thenReturn(SystemResolution.matched(SYSTEM));
        var subject = new DifyNativeAdmission(resolver, config(APP_1 + "+" + APP_2, REL_1 + "+" + REL_2));
        assertThat(subject.allowsDomain(new DifySourceDomain(TENANT, APP_1, REL_1))).isTrue();
        assertThat(subject.allowsDomain(new DifySourceDomain(TENANT, APP_2, REL_2))).isTrue();
        assertThat(subject.allowsDomain(new DifySourceDomain(TENANT, APP_1, REL_2))).isFalse();
        assertThat(subject.allowsDomain(new DifySourceDomain(TENANT, APP_2, REL_1))).isFalse();
        assertThat(subject.allowsGraphSource(SYSTEM, new DifySourceDomain(TENANT, APP_2, REL_2))).isTrue();
        assertThat(subject.allowsGraphSource(SYSTEM, new DifySourceDomain(TENANT, APP_1, REL_2))).isFalse();
    }

    @Test void mismatchedAppAndReleaseCountsAreRejected() {
        assertThatThrownBy(() -> admission(APP_1 + "+" + APP_2, REL_1))
                .isInstanceOf(IllegalStateException.class).hasMessage("INVALID_DIFY_NATIVE_SOURCE");
    }

    @Test void moreThanThirtyTwoPairsAreRejected() {
        String apps = IntStream.range(0, 33).mapToObj(i -> String.format("10000000-0000-0000-0000-%012d", i + 1))
                .collect(Collectors.joining("+"));
        String releases = IntStream.range(0, 33).mapToObj(i -> String.format("20000000-0000-0000-0000-%012d", i + 1))
                .collect(Collectors.joining("+"));
        assertThatThrownBy(() -> admission(apps, releases))
                .isInstanceOf(IllegalStateException.class).hasMessage("INVALID_DIFY_NATIVE_SOURCE");
    }

    @Test void duplicateOrInvalidDomainsAreRejected() {
        assertThatThrownBy(() -> admission(APP_1 + "+" + APP_1, REL_1 + "+" + REL_1))
                .isInstanceOf(IllegalStateException.class).hasMessage("INVALID_DIFY_NATIVE_SOURCE");
        assertThatThrownBy(() -> admission(APP_1 + "+not-a-uuid", REL_1 + "+" + REL_2))
                .isInstanceOf(IllegalStateException.class).hasMessage("INVALID_DIFY_NATIVE_SOURCE");
        assertThatThrownBy(() -> admission(APP_1 + "+00000000-0000-0000-0000-000000000000", REL_1 + "+" + REL_2))
                .isInstanceOf(IllegalStateException.class).hasMessage("INVALID_DIFY_NATIVE_SOURCE");
    }

    @Test void asymmetricWorkflowFieldsAreRejected() {
        assertThatThrownBy(() -> new DifyNativeAdmission(mock(SystemResolver.class),
                String.join(",", SYSTEM, TENANT, APP_1 + "+" + APP_2, REL_1 + "+" + REL_2,
                        "dfe2e-one", "dify-native-export", "workflow.op", "-")))
                .isInstanceOf(IllegalStateException.class).hasMessage("INVALID_DIFY_NATIVE_SOURCE");
    }
}
