package com.observability.security;

import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

/**
 * Resolves the client identity used by security decisions (rate budgets, audit source IP).
 *
 * <p>{@code X-Forwarded-For} is only consulted when the socket peer is a configured trusted
 * proxy; otherwise a public client could pick its own audit identity. The left-most untrusted
 * entry is what the last trusted proxy appended, so we walk the list from the right.
 */
public final class ClientIdentityResolver {

    private final List<String> trustedProxies;

    public ClientIdentityResolver(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies == null ? List.of() : List.copyOf(trustedProxies);
    }

    public static ClientIdentityResolver loopbackOnly() {
        return new ClientIdentityResolver(List.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1"));
    }

    public String resolve(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String peer = request.getRemoteAddr();
        if (peer == null || peer.isBlank() || !isTrusted(peer) || trustedProxies.isEmpty()) {
            return normalize(peer);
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
