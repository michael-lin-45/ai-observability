package com.observability.ingest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IngestMaskingBoundaryTest {
    private final IngestMaskingPolicy policy = new IngestMaskingPolicy();

    @Test void chineseAndPunctuationDoNotHideAsciiSecretMaterial() {
        assertThat(policy.maskText("密钥REDACTED_WP104尾段"))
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

    @Test void repeatedGovernanceIsIdempotentAcrossTheFourClasses() {
        String raw = "密钥REDACTED_WP104 手机13800138000 身份110101199001011234 卡6222021234567890";
        String masked = "密钥[REDACTED_KEY] 手机138****8000 身份110***********1234 卡6222 **** **** 7890";
        assertThat(policy.maskText(raw)).isEqualTo(masked);
        assertThat(policy.maskText(masked)).isEqualTo(masked);
    }

    @Test void identityDecisionMatchesTheExistingMaskingRulesWithoutChangingTheValue() {
        assertThat(IngestMaskingPolicy.wouldMaskText("13800138000")).isTrue();
        assertThat(IngestMaskingPolicy.wouldMaskText("110101199001011234")).isTrue();
        assertThat(IngestMaskingPolicy.wouldMaskText("6222021234567890")).isTrue();
        assertThat(IngestMaskingPolicy.wouldMaskText("REDACTED_WP104")).isTrue();
        assertThat(IngestMaskingPolicy.wouldMaskText("138****8000")).isFalse();
        assertThat(IngestMaskingPolicy.wouldMaskText("safe-run-42")).isFalse();
        assertThat(GraphIdentitySafety.isUnsafeIdentifier("138****8000")).isTrue();
        assertThat(GraphIdentitySafety.isUnsafeIdentifier("safe-run-42")).isFalse();
    }
}
