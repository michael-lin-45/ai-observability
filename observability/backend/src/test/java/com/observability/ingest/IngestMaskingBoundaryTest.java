package com.observability.ingest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IngestMaskingBoundaryTest {
    @org.junit.jupiter.api.Test
    void maskBeforeUtf8Limit() {
        var policy = new IngestMaskingPolicy();
        for (int max : new int[]{128,256,8192}) {
            for (int delta : new int[]{-1,0,1}) {
                String input = "测" + "a".repeat(max + delta - 3);
                org.junit.jupiter.api.Assertions.assertEquals(Math.min(max,max+delta),
                        policy.boundedText(input,max).getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            }
            String prefix = "x".repeat(max-2);
            org.junit.jupiter.api.Assertions.assertEquals(prefix,policy.boundedText(prefix+"测",max));
            org.junit.jupiter.api.Assertions.assertFalse(policy.boundedText(" ".repeat(max-7)+"sk-"+"a".repeat(12),max).contains("sk-"));
        }
    }

    private final IngestMaskingPolicy policy = new IngestMaskingPolicy();

    @Test void chineseAndPunctuationDoNotHideAsciiSecretMaterial() {
        assertThat(policy.maskText("密钥sk-local92fixtureNOTREAL尾段"))
                .isEqualTo("密钥[REDACTED_KEY]尾段");
        assertThat(policy.maskText("（AK-fixture_12345678）与sk-fixture-tail---尾段"))
                .isEqualTo("（[REDACTED_KEY]）与[REDACTED_KEY]尾段");
        assertThat(policy.maskText("sk-fixture12345678;ak-fixture87654321"))
                .isEqualTo("[REDACTED_KEY];[REDACTED_KEY]");
    }

    @Test void asciiIdentifierInteriorAndShortNonSecretsAreNotRewritten() {
        String ordinary = "ask-local92fixtureNOTREAL _sk-fixture12345678 9ak-fixture12345678 sk-short";
        assertThat(policy.maskText(ordinary)).isEqualTo(ordinary);
        assertThat(policy.maskText("正常正文 姓名 地址 user@example.test 2026093012345678901 1756200000000"))
                .isEqualTo("正常正文 姓名 地址 user@example.test 2026093012345678901 1756200000000");
    }

    @Test void skippingScansPreservesTheOrderedMaskingRules() {
        for (String value : java.util.List.of("", "无数字", "1234567890", "13800138000",
                "中文 AK-fixturesuffix", "1234567890-１２３４５６７８９０１２",
                "sk-fixturesuffix 13800138000", "13800138000 110101199001011234 6222021234567890")) {
            String expected = IngestMaskingPolicy.SECRET.matcher(value).replaceAll("[REDACTED_KEY]");
            expected = IngestMaskingPolicy.NATIONAL_ID.matcher(expected).replaceAll("$1***********$2");
            expected = IngestMaskingPolicy.PHONE.matcher(expected).replaceAll("$1****$2");
            expected = IngestMaskingPolicy.BANK_CARD.matcher(expected).replaceAll("$1 **** **** $2");
            assertThat(policy.maskText(value)).isEqualTo(expected);
        }
    }

    @Test void repeatedGovernanceIsIdempotentAcrossTheFourClasses() {
        String raw = "密钥sk-local92fixtureNOTREAL 手机13800138000 身份110101199001011234 卡6222021234567890";
        String masked = "密钥[REDACTED_KEY] 手机138****8000 身份110***********1234 卡6222 **** **** 7890";
        assertThat(policy.maskText(raw)).isEqualTo(masked);
        assertThat(policy.maskText(masked)).isEqualTo(masked);
    }

    @Test void identityDecisionMatchesTheExistingMaskingRulesWithoutChangingTheValue() {
        assertThat(IngestMaskingPolicy.wouldMaskText("13800138000")).isTrue();
        assertThat(IngestMaskingPolicy.wouldMaskText("110101199001011234")).isTrue();
        assertThat(IngestMaskingPolicy.wouldMaskText("6222021234567890")).isTrue();
        assertThat(IngestMaskingPolicy.wouldMaskText("sk-local92fixtureNOTREAL")).isTrue();
        assertThat(IngestMaskingPolicy.wouldMaskText("138****8000")).isFalse();
        assertThat(IngestMaskingPolicy.wouldMaskText("safe-run-42")).isFalse();
        assertThat(GraphIdentitySafety.isUnsafeIdentifier("138****8000")).isTrue();
        assertThat(GraphIdentitySafety.isUnsafeIdentifier("safe-run-42")).isFalse();
    }
}
