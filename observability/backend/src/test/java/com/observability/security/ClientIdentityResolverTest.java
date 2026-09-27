package com.observability.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Client identity used for rate budgets and audit source IP, with and without a trusted proxy. */
class ClientIdentityResolverTest {

    @Test
    void forwardedHeaderIsIgnoredWhenThePeerIsNotATrustedProxy() {
        MockHttpServletRequest request = requestFrom("203.0.113.9");
        request.addHeader("X-Forwarded-For", "198.51.100.7");

        assertThat(new ClientIdentityResolver(List.of("127.0.0.1")).resolve(request))
                .isEqualTo("203.0.113.9");
    }

    @Test
    void trustedPeerYieldsTheLeftMostUntrustedForwardedHop() {
        MockHttpServletRequest request = requestFrom("127.0.0.1");
        request.addHeader("X-Forwarded-For", "198.51.100.7, 10.20.30.40");

        assertThat(new ClientIdentityResolver(List.of("127.0.0.1", "10.20.30.40")).resolve(request))
                .isEqualTo("198.51.100.7");
    }

    @Test
    void emptyTrustedProxyListAlwaysFallsBackToTheSocketPeer() {
        MockHttpServletRequest request = requestFrom("127.0.0.1");
        request.addHeader("X-Forwarded-For", "198.51.100.7");

        assertThat(new ClientIdentityResolver(List.of()).resolve(request)).isEqualTo("127.0.0.1");
        assertThat(ClientIdentityResolver.loopbackOnly().resolve(requestFrom("127.0.0.1")))
                .isEqualTo("127.0.0.1");
    }

    @Test
    void anAllTrustedChainKeepsTheLeftMostEntryInsteadOfReturningNothing() {
        MockHttpServletRequest request = requestFrom("127.0.0.1");
        request.addHeader("X-Forwarded-For", "10.20.30.40, 10.20.30.41");

        assertThat(new ClientIdentityResolver(List.of("127.0.0.1", "10.20.30.*")).resolve(request))
                .isEqualTo("10.20.30.40");
    }

    @Test
    void ipv6ScopedAndPortSuffixedAddressesAreNormalized() {
        MockHttpServletRequest scoped = requestFrom("fe80:0:0:0:0:0:0:1%eth0");
        assertThat(ClientIdentityResolver.loopbackOnly().resolve(scoped))
                .isEqualTo("fe80:0:0:0:0:0:0:1");

        MockHttpServletRequest loopback = requestFrom("::1");
        loopback.addHeader("X-Forwarded-For", "198.51.100.7:5510");
        assertThat(ClientIdentityResolver.loopbackOnly().resolve(loopback)).isEqualTo("198.51.100.7");
    }

    private static MockHttpServletRequest requestFrom(String peer) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        return request;
    }
}
