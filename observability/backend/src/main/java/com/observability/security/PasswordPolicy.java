package com.observability.security;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Password and username rules shared by bootstrap and later user-management
 * services.  The raw password is returned only so callers can pass it to a
 * password encoder; this class never stores or logs it.
 */
public final class PasswordPolicy {

    /** 2026-12-13 主人产品决定：密码下限从 12 放宽到 8。 */
    public static final int MIN_PASSWORD_LENGTH = 8;
    public static final int MAX_PASSWORD_LENGTH = 128;
    public static final int MAX_USERNAME_LENGTH = 64;

    private static final Pattern USERNAME_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._@-]{0,63}");

    /** Normalizes a username for all persistence and lookup operations. */
    public String normalizeUsername(String username) {
        if (username == null) {
            throw new IllegalArgumentException("username is required");
        }
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.length() > MAX_USERNAME_LENGTH
                || !USERNAME_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("username is invalid");
        }
        return normalized;
    }

    /**
     * Validates a raw password and returns it unchanged.  Error messages do
     * not include the password or any other secret.
     */
    public String validate(String username, String rawPassword) {
        String normalizedUsername = normalizeUsername(username);
        if (rawPassword == null || rawPassword.length() < MIN_PASSWORD_LENGTH
                || rawPassword.length() > MAX_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("password length must be between "
                    + MIN_PASSWORD_LENGTH + " and " + MAX_PASSWORD_LENGTH + " characters");
        }
        if (rawPassword.equalsIgnoreCase(normalizedUsername)) {
            throw new IllegalArgumentException("password must not equal username");
        }
        return rawPassword;
    }
}
