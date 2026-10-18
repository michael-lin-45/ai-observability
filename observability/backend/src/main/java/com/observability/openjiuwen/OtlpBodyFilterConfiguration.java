package com.observability.openjiuwen;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class OtlpBodyFilterConfiguration {
    @Bean FilterRegistrationBean<OtlpBodyLimitFilter> otlpBodyRegistration(OtlpBodyLimitFilter filter) {
        var registration=new FilterRegistrationBean<>(filter);
        registration.setOrder(SecurityProperties.DEFAULT_FILTER_ORDER+1);
        registration.setAsyncSupported(true);
        registration.setDispatcherTypes(DispatcherType.REQUEST,DispatcherType.ASYNC);
        return registration;
    }
}
