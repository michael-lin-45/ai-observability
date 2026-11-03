/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 */
package com.observability.ingest;

import com.observability.repository.BusinessEventRepository;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Bound-interaction wiring, default off. Key secrets arrive base64-encoded from the
 * vault-backed configuration; they never appear in URLs, logs or metric tags.
 */
@Configuration
@ConditionalOnProperty(name = "observability.bound-interaction.enabled", havingValue = "true")
public class BoundInteractionConfiguration {

    /** Keys by id: base64 HMAC secrets. */
    @ConfigurationProperties(prefix = "observability.bound-interaction")
    public static class BoundInteractionProperties {
        private Map<String, String> keys = new LinkedHashMap<>();
        private Map<String, IssuerProperties> issuers = new LinkedHashMap<>();

        public Map<String, IssuerProperties> getIssuers() { return issuers; }
        public void setIssuers(Map<String, IssuerProperties> issuers) { this.issuers = issuers; }

        public Map<String, String> getKeys() {
            return keys;
        }

        public void setKeys(Map<String, String> keys) {
            this.keys = keys;
        }
    }

    public static class IssuerProperties {
        private String systemKey;
        private String producer;
        public String getSystemKey() { return systemKey; }
        public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
        public String getProducer() { return producer; }
        public void setProducer(String producer) { this.producer = producer; }
    }

    @Bean
    public BoundInteractionService boundInteractionService(BusinessEventRepository repository,
            BoundInteractionProperties properties, SystemDirectory directory) {
        Map<String, byte[]> decoded = new LinkedHashMap<>();
        properties.getKeys().forEach((keyId, secret) -> decoded.put(keyId, Base64.getDecoder().decode(secret)));
        Map<String, BoundInteractionService.IssuerScope> issuers = new LinkedHashMap<>();
        properties.getIssuers().forEach((id, issuer) -> issuers.put(id,
                new BoundInteractionService.IssuerScope(issuer.getSystemKey(), issuer.getProducer())));
        return new BoundInteractionService(repository, decoded, directory, issuers);
    }

    @Bean
    public BoundInteractionProperties boundInteractionProperties() {
        return new BoundInteractionProperties();
    }
}
