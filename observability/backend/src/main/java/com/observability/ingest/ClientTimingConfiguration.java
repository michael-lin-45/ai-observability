package com.observability.ingest;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "observability.client-timing.enabled", havingValue = "true")
@EnableConfigurationProperties(ClientTimingConfiguration.Settings.class)
public class ClientTimingConfiguration {
    @ConfigurationProperties("observability.client-timing")
    public record Settings(Map<String, String> keys, Map<String, ClientTimingBindingVerifier.Issuer> issuers) {}

    @Bean
    ClientTimingBindingVerifier clientTimingBindingVerifier(Settings settings, SystemDirectory directory) {
        if (settings.keys() == null || settings.issuers() == null) {
            throw new IllegalArgumentException("timing ingress requires keys and issuer scopes");
        }
        Map<String, byte[]> keys = new LinkedHashMap<>();
        settings.keys().forEach((id, secret) -> keys.put(id, Base64.getDecoder().decode(secret)));
        return new ClientTimingBindingVerifier(keys, settings.issuers(), directory, Clock.systemUTC());
    }
}
