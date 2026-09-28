package com.observability.security;

import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

/**
 * Resolves the client identity used by security decisions (rate budgets, audit source IP).
 *
 * <p>{@code X-Forwarded-For} is only consulted when the socket peer is a configured trusted
 * proxy; otherwise a public client could pick its own audit identity. The left-most untrusted
 * entry is what the last trusted proxy appended, so we walk the list from the right.
 *
 * <p>When the edge sets {@code X-Real-IP} (this repo's nginx does, and it overwrites any
 * client-supplied value) that single value wins over the forwarded chain: an {@code X-Forwarded-For}
 * that a caller can extend at will is not an identity, it is a hint.
 */
public final class ClientIdentityResolver {

    private final List<String> trustedProxies;

    public ClientIdentityResolver(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies == null ? List.of() : List.copyOf(trustedProxies);
    }

    public static ClientIdentityResolver loopbackOnly() {
        return new ClientIdentityResolver(List.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1"));
    }

    /**
     * Identity for the login attempt budget: the edge's {@code X-Real-IP} when the socket peer is
     * a trusted proxy, otherwise the socket peer itself — and never anything derived from
     * {@code X-Forwarded-For}.
     *
     * <p>Why not the socket peer alone: in this deployment nginx connects from {@code 127.0.0.1},
     * so peer-only collapses every real user into one bucket, and roughly {@code 120 / 30 = 4}
     * proxy-IP attackers would already saturate the whole site's login budget. Peer-only is
     * unconditionally honest about identity but unusable as a per-client limit here.
     *
     * <p>Why not XFF: a caller can extend that chain at will, so it can never bound anything.
     * {@code X-Real-IP} is set by our own edge from {@code $remote_addr} and overwrites whatever
     * the client sent, so a remote attacker cannot choose it. That guarantee lives in the proxy
     * config, so it is pinned by a runtime assertion in
     * {@code test/observability/nginx_runtime_contract_test.py} rather than left to convention.
     */
    public String resolveLoginIdentity(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String peer = normalize(request.getRemoteAddr());
        if (peer.isEmpty()) {
            return "unknown";
        }
        if (trustedProxies.isEmpty() || !isTrusted(peer)) {
            return peer;
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp == null || realIp.isBlank() || realIp.contains(",")) {
            return peer;
        }
        String edge = normalize(realIp);
        return edge.isEmpty() ? peer : edge;
    }

    public String resolve(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String peer = request.getRemoteAddr();
        if (peer == null || peer.isBlank() || !isTrusted(peer) || trustedProxies.isEmpty()) {
            return normalize(peer);
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank() && !realIp.contains(",")) {
            return normalize(realIp);
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) {
            return normalize(peer);
        }
        String[] hops = forwarded.split(",");
        for (int index = hops.length - 1; index >= 0; index--) {
            String hop = normalize(hops[index]);
            if (!hop.isEmpty() && !isTrusted(hop)) {
                return hop;
            }
        }
        return normalize(hops[0]);
    }

    private boolean isTrusted(String address) {
        String candidate = normalize(address);
        if (candidate.isEmpty()) {
            return false;
        }
        for (String trusted : trustedProxies) {
            String pattern = normalize(trusted);
            if (pattern.isEmpty()) {
                continue;
            }
            if (pattern.endsWith("*")) {
                if (candidate.startsWith(pattern.substring(0, pattern.length() - 1))) {
                    return true;
                }
            } else if (pattern.equals(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        int percent = trimmed.indexOf('%');
        if (percent > 0) {
            // 链路本地地址的作用域后缀（fe80::1%eth0）不是身份的一部分
            trimmed = trimmed.substring(0, percent);
        }
        if (trimmed.startsWith("[")) {
            int close = trimmed.indexOf(']');
            if (close > 0) {
                return trimmed.substring(1, close);
            }
        }
        // 只剥掉 IPv4 形式的 ":port"（恰好一个冒号）；裸 IPv6 有多个冒号，不能截断。
        int colon = trimmed.indexOf(':');
        if (colon > 0 && colon == trimmed.lastIndexOf(':') && trimmed.indexOf('.') > 0) {
            trimmed = trimmed.substring(0, colon);
        }
        return trimmed;
    }
}
