package com.observability.support;

import com.observability.openjiuwen.OtlpBodyLimitFilter;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;

/**
 * MockMvc's DelegatingServletInputStream deliberately has no ReadListener implementation.
 * These auth-only suites keep every other real filter, user, scope and assertion unchanged.
 * Non-blocking transport + machine authentication are tested on real Tomcat separately.
 * This configuration is explicitly imported by MOCK tests, never production/native tests.
 */
@TestConfiguration(proxyBeanMethods=false)
public class MockMvcWithoutNonBlockingTransport {
    @Bean static BeanPostProcessor mockMvcBodyTransportRegistration() {
        return new BeanPostProcessor() {
            @Override public Object postProcessBeforeInitialization(Object bean,String name) {
                if(bean instanceof FilterRegistrationBean<?> registration
                        && registration.getFilter() instanceof OtlpBodyLimitFilter) registration.setEnabled(false);
                return bean;
            }
        };
    }
}
