package com.observability.ingest;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tier-4 value masking. Only phone, national id, bank card and API key material
 * is rewritten. Names, addresses, emails and long order numbers stay intact.
 * Patterns are the same constants the Collector {@code replace_pattern} rules copy.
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
    public static final Pattern SECRET = Pattern.compile("(?i)\\b(?:sk|ak)-[A-Za-z0-9_\\-]{8,}\\b");

    private static final List<Pattern> ORDER = List.of(SECRET, NATIONAL_ID, PHONE, BANK_CARD);

    public String maskText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String current = raw;
        current = replace(SECRET, current, "[REDACTED_KEY]");
        current = replace(NATIONAL_ID, current, "$1***********$2");
        current = replace(PHONE, current, "$1****$2");
        current = replace(BANK_CARD, current, "$1 **** **** $2");
        return current;
    }

    public String maskValue(String key, String rawValue) {
        return maskText(rawValue);
    }

    public static List<Pattern> patterns() {
        return ORDER;
    }

    private static String replace(Pattern pattern, String input, String replacement) {
        Matcher matcher = pattern.matcher(input);
        if (!matcher.find()) {
            return input;
        }
        return matcher.replaceAll(replacement);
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
