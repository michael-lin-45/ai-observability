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
     * The socket peer, unconditionally. Used by guards whose whole point is that the identity
     * cannot be chosen by the caller — see {@code LoginAttemptGuardFilter}. Behind the same-host
     * proxy every real user shares this bucket, which is exactly why per-client fairness for
     * login lives in nginx ({@code zone=obs_login}) and this layer only backstops direct access.
     */
    public String resolvePeerOnly(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String peer = normalize(request.getRemoteAddr());
        return peer.isEmpty() ? "unknown" : peer;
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
