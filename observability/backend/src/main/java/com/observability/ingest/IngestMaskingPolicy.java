package com.observability.ingest;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Tier-4 value masking. Only phone, national id, bank card and API key material
 * is rewritten. Names, addresses, emails and long order numbers stay intact.
 * Java boundaries are explicit; Collector RE2 rules require separate engine verification.
 */
@Component
public class IngestMaskingPolicy {

    /** Mainland mobile, 3 + 4 visible. */
    public static final Pattern PHONE = Pattern.compile("(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)");
    /** 18-digit resident id, 3 + 4 visible. Applied before the bank-card rule. */
    public static final Pattern NATIONAL_ID = Pattern.compile("(?<![0-9Xx])(\\d{3})\\d{11}(\\d{3}[\\dXx])(?![0-9Xx])");
    /**
     * 15-18 digit card-like runs whose BIN starts with 3-6.
     * 13-digit epoch millis and 19-digit order numbers are excluded (SEC-12).
     */
    public static final Pattern BANK_CARD = Pattern.compile("(?<!\\d)([3-6]\\d{3})\\d{7,10}(\\d{4})(?!\\d)");
    // Java word boundaries treat adjacent Chinese as word characters and can miss secrets.
    // Do not match inside an ASCII identifier; Chinese/punctuation are valid boundaries.
    public static final Pattern SECRET = Pattern.compile("(?i)(?<![A-Za-z0-9_])(?:sk|ak)-[A-Za-z0-9_\\-]{8,}");

    private static final List<Pattern> ORDER = List.of(SECRET, NATIONAL_ID, PHONE, BANK_CARD);
    private static final Set<String> TECHNICAL_NANOSECOND_KEYS = Set.of(
            "bank.model.dispatch.epoch_ns", "bank.model.first_output.epoch_ns",
            "bank.model.time_to_first_output_ns");
    private static final Pattern NONNEGATIVE_LONG = Pattern.compile("[0-9]{1,19}");

    /** Exact scalar clock fields only; never applies to text, identities or unknown keys.
     * This preserves encoding, not evidence qualification: the identity/clock validator
     * still decides whether a model observation can supply first-output timing.
     */
    public static boolean isTechnicalNanosecondValue(String key, String value) {
        if (key == null || value == null || !TECHNICAL_NANOSECOND_KEYS.contains(key)
                || !NONNEGATIVE_LONG.matcher(value).matches()) return false;
        try {
            long parsed = Long.parseLong(value);
            return parsed > 0 || "bank.model.time_to_first_output_ns".equals(key);
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    public String maskText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String current = raw.indexOf('-') < 0 ? raw : SECRET.matcher(raw).replaceAll("[REDACTED_KEY]");
        // Numeric patterns need at least eleven ASCII digits. Skipping them leaves other text untouched.
        int digits = 0;
        for (int i = 0; i < current.length(); i++) {
            char value = current.charAt(i);
            if (value >= '0' && value <= '9' && ++digits == 11) {
                current = NATIONAL_ID.matcher(current).replaceAll("$1***********$2");
                current = PHONE.matcher(current).replaceAll("$1****$2");
                return BANK_CARD.matcher(current).replaceAll("$1 **** **** $2");
            }
        }
        return current;
    }

    /** Read-only guard that exactly follows the value-rewrite patterns above. */
    public static boolean wouldMaskText(String raw) {
        return raw != null && !raw.isEmpty() && ORDER.stream().anyMatch(pattern -> pattern.matcher(raw).find());
    }

    /** Mask the entire value before shortening so a split secret cannot survive as a prefix. */
    public String boundedText(String value, int bytes) {
        String safe = maskText(value);
        if (safe == null) return null;
        int end = 0;
        while (end < safe.length()) {
            int cp = safe.codePointAt(end);
            bytes -= cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4;
            if (bytes < 0) break;
            end += Character.charCount(cp);
        }
        return safe.substring(0, end);
    }

    public String maskValue(String key, String rawValue) {
        if (isTechnicalNanosecondValue(key, rawValue)) {
            return rawValue;
        }
        if ("user.id".equals(key) || "user_id".equals(key) || "userId".equals(key)) {
            return stableUserToken(rawValue);
        }
        return maskText(rawValue);
    }

    /** Same pseudonymous namespace/16-byte SHA-256 contract as the existing producer stableToken.
     * Existing tokens survive collector retries. This is pseudonymization, not anonymization.
     */
    public static String stableUserToken(String source) {
        if (source == null || source.isBlank()) return source;
        String normalized = source.trim();
        if (normalized.matches("[a-f0-9]{32}")) return normalized;
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(("user:" + normalized).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest, 0, 16);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    public static List<Pattern> patterns() {
        return ORDER;
    }

    /** Keys whose values are stored in dedicated span columns. */
    public static List<String> governedIoKeys() {
        List<String> keys = new ArrayList<>();
        keys.add("ai.io.prompt");
        keys.add("ai.io.response");
        keys.add("graph.node.input");
        keys.add("graph.node.output");
        return List.copyOf(keys);
    }
}
