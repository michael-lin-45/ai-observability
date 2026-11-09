package com.observability.security;

import com.observability.controller.SdkRootCohortController;
import com.observability.metrics.SdkRootCohortQuery;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

/** Only this signed machine-write endpoint bypasses session authentication and browser CSRF. */
@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name=SdkRootCohortQuery.ENABLED,havingValue="true")
public class SdkRootCohortSecurity {
    @Bean
    @Order(0)
    SecurityFilterChain sdkRootCohortSecurityFilterChain(HttpSecurity http) throws Exception {
        return http.securityMatcher(new AntPathRequestMatcher(SdkRootCohortController.PATH,"POST"))
                .csrf(AbstractHttpConfigurer::disable).requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
    }
}
