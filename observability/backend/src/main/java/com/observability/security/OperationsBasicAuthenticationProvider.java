package com.observability.security;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/** Independent, environment-backed Basic credentials for the loopback actuator. */
public final class OperationsBasicAuthenticationProvider implements AuthenticationProvider {

    private final String configuredUsername;
    private final String configuredPassword;

    public OperationsBasicAuthenticationProvider(String configuredUsername, String configuredPassword) {
        this.configuredUsername = configuredUsername == null ? "" : configuredUsername;
        this.configuredPassword = configuredPassword == null ? "" : configuredPassword;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        if (!StringUtils.hasText(configuredUsername) || !StringUtils.hasText(configuredPassword)) {
            throw new BadCredentialsException("operations credentials unavailable");
        }
        String username = authentication.getName();
        String password = authentication.getCredentials() == null ? ""
                : authentication.getCredentials().toString();
        if (!constantTimeEquals(configuredUsername, username)
                || !constantTimeEquals(configuredPassword, password)) {
            throw new BadCredentialsException("invalid operations credentials");
        }
        return UsernamePasswordAuthenticationToken.authenticated(
                configuredUsername, null,
                List.of(new SimpleGrantedAuthority("ROLE_ACTUATOR_OPERATIONS")));
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                (actual == null ? "" : actual).getBytes(StandardCharsets.UTF_8));
    }
}
