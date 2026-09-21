package com.observability.security;

import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable authentication projection of {@link AuthUser}.  The password
 * hash is retained only because Spring's {@code DaoAuthenticationProvider}
 * needs it during authentication; it is deliberately absent from
 * {@link #toString()} and all API DTOs.
 */
public final class CurrentUserPrincipal implements UserDetails {

    private final Long userId;
    private final String username;
    private final String displayName;
    private final String passwordHash;
    private final boolean enabled;
    private final boolean mustChangePassword;
    private final int failedAttempts;
    private final Instant lockedUntil;
    private final long authVersion;
    private final Set<String> roleCodes;
    private final Set<String> permissionCodes;
    private final Set<GrantedAuthority> authorities;

    private CurrentUserPrincipal(Long userId, String username, String displayName,
                                 String passwordHash, boolean enabled,
                                 boolean mustChangePassword, int failedAttempts,
                                 Instant lockedUntil, long authVersion,
                                 Set<String> roleCodes, Set<String> permissionCodes) {
        this.userId = userId;
        this.username = username;
        this.displayName = displayName;
        this.passwordHash = passwordHash;
        this.enabled = enabled;
        this.mustChangePassword = mustChangePassword;
        this.failedAttempts = failedAttempts;
        this.lockedUntil = lockedUntil;
        this.authVersion = authVersion;
        this.roleCodes = Set.copyOf(roleCodes);
        this.permissionCodes = Set.copyOf(permissionCodes);
        LinkedHashSet<GrantedAuthority> resolved = new LinkedHashSet<>();
        for (String role : this.roleCodes) {
            resolved.add(new SimpleGrantedAuthority("ROLE_" + role));
        }
        for (String permission : this.permissionCodes) {
            resolved.add(new SimpleGrantedAuthority(permission));
        }
        this.authorities = Set.copyOf(resolved);
    }

    public static CurrentUserPrincipal from(AuthUser user) {
        LinkedHashSet<String> roles = new LinkedHashSet<>();
        LinkedHashSet<String> permissions = new LinkedHashSet<>();
        if (user.getRoles() != null) {
            for (AuthRole role : user.getRoles()) {
                if (role == null) {
                    continue;
                }
                roles.add(role.getCode());
                if (role.getPermissions() != null) {
                    for (AuthPermission permission : role.getPermissions()) {
                        if (permission != null && permission.getCode() != null) {
                            permissions.add(permission.getCode());
                        }
                    }
                }
            }
        }
        return new CurrentUserPrincipal(user.getId(), user.getUsername(), user.getDisplayName(),
                user.getPasswordHash(), user.isEnabled(), user.isMustChangePassword(),
                user.getFailedAttempts(), user.getLockedUntil(), user.getAuthVersion(),
                roles, permissions);
    }

    public Long getUserId() {
        return userId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isMustChangePassword() {
        return mustChangePassword;
    }

    public long getAuthVersion() {
        return authVersion;
    }

    public Set<String> getRoleCodes() {
        return roleCodes;
    }

    public Set<String> getPermissionCodes() {
        return permissionCodes;
    }

    public int getFailedAttempts() {
        return failedAttempts;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return lockedUntil == null || !lockedUntil.isAfter(Instant.now());
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof CurrentUserPrincipal that)) {
            return false;
        }
        return Objects.equals(userId, that.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId);
    }

    @Override
    public String toString() {
        return "CurrentUserPrincipal{" +
                "userId=" + userId +
                ", username='" + username + '\'' +
                ", displayName='" + displayName + '\'' +
                ", mustChangePassword=" + mustChangePassword +
                ", authVersion=" + authVersion +
                ", roleCodes=" + roleCodes +
                ", permissionCodes=" + permissionCodes +
                '}';
    }
}
