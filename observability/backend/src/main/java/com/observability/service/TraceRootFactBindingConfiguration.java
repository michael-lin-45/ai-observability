package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.SystemDirectory;
import com.observability.repository.SessionTurnRepository;
import com.observability.session.SessionFactEventRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Default-off server configuration; no HTTP/client-provided alias registration. */
@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="observability.trace.root-fact-binding.enabled",havingValue="true")
public class TraceRootFactBindingConfiguration {
    @Bean
    TraceRootFactBinding traceRootFactBinding(
            @Value("${observability.trace.root-fact-binding.file:}") String file,
            @Value("${observability.trace.root-fact-binding.sha256:}") String sha,
            SystemDirectory directory, SessionFactEventRepository facts,
            SessionTurnRepository turns, ObjectMapper mapper) {
        return TraceRootFactBinding.load(file,sha,directory,facts,turns,mapper);
    }
}
