package com.observability.security;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordPolicyTest {

    private final PasswordPolicy policy = new PasswordPolicy();

    @Test
    void rejectsPasswordsShorterThanTheMinimum() {
        assertThatThrownBy(() -> policy.validate("alice", randomWeakPassword()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsAValidPasswordWithoutChangingItsContents() {
        String password = randomPassword();
        assertThat(policy.validate("alice", password)).isEqualTo(password);
    }

    @Test
    void rejectsPasswordEqualToNormalizedUsername() {
        assertThatThrownBy(() -> policy.validate(" Alice ", "alice"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void normalizesUsernamesBeforePersistence() {
        assertThat(policy.normalizeUsername("  Alice.Admin  "))
                .isEqualTo("alice.admin");
    }

    @Test
    void rejectsMalformedUsernames() {
        assertThatThrownBy(() -> policy.normalizeUsername("not a username"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }

    private static String randomWeakPassword() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
