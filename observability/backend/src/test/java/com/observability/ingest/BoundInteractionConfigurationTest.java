package com.observability.ingest;

import com.observability.repository.BusinessEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class BoundInteractionConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                    org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration.class))
            .withUserConfiguration(BoundInteractionConfiguration.class)
            .withBean(BusinessEventRepository.class, () -> mock(BusinessEventRepository.class))
            .withBean(SystemDirectory.class, () -> mock(SystemDirectory.class));

    private ApplicationContextRunner keyed() {
        String key = java.util.Base64.getEncoder().encodeToString(new byte[32]);
        return runner.withPropertyValues("observability.bound-interaction.enabled=true",
                "observability.bound-interaction.keys.owned=" + key);
    }

    @Test void defaultOffNeedsNoKeysOrIssuerScopes() {
        runner.run(context -> assertThat(context).doesNotHaveBean(BoundInteractionService.class));
    }
    @Test void enabledWithoutKeysRefusesStartup() {
        runner.withPropertyValues("observability.bound-interaction.enabled=true")
                .run(context -> assertThat(context).hasFailed());
    }
    @Test void enabledKeyWithoutTrustedScopeRefusesStartup() {
        keyed().run(context -> assertThat(context).hasFailed());
    }
    @Test void enabledTrustedScopeBindsWithoutReadingPayloadIdentity() {
        keyed().withPropertyValues("observability.bound-interaction.issuers.owned.system-key=mobile-bank-jiuwen-java",
                "observability.bound-interaction.issuers.owned.producer=bank-vertical-root")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(BoundInteractionService.class);
                });
    }
    @Test void incompleteTrustedScopeRefusesStartup() {
        keyed().withPropertyValues("observability.bound-interaction.issuers.owned.system-key=mobile-bank-jiuwen-java")
                .run(context -> assertThat(context).hasFailed());
    }
    @Test void weakKeyRefusesStartup() {
        String key = java.util.Base64.getEncoder().encodeToString(new byte[8]);
        keyed().withPropertyValues("observability.bound-interaction.keys.owned=" + key,
                "observability.bound-interaction.issuers.owned.system-key=mobile-bank-jiuwen-java",
                "observability.bound-interaction.issuers.owned.producer=bank-vertical-root")
                .run(context -> assertThat(context).hasFailed());
    }
}
