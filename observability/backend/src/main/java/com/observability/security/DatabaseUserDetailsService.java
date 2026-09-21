package com.observability.security;

import com.observability.model.AuthUser;
import com.observability.repository.AuthUserRepository;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/** Loads the authenticated principal from the Task 1 database model. */
@Service
public class DatabaseUserDetailsService implements UserDetailsService {

    private final AuthUserRepository userRepository;
    private final PasswordPolicy passwordPolicy = new PasswordPolicy();

    public DatabaseUserDetailsService(AuthUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        final String normalized;
        try {
            normalized = passwordPolicy.normalizeUsername(username);
        } catch (IllegalArgumentException ex) {
            throw new UsernameNotFoundException("user not found");
        }
        AuthUser user = userRepository.findByUsername(normalized)
                .orElseThrow(() -> new UsernameNotFoundException("user not found"));
        return CurrentUserPrincipal.from(user);
    }
}
