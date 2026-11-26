package com.observability.security;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class IngestScopeDefaultsTest {
    @Test void omittedBlankAllAndWildcardResolveToAll() {
        for(String value:new String[]{null,"","  ","ALL","all","*"}) {
            var principal=new IngestServicePrincipal("test",SecurityConfig.parseIngestSystems(value));
            assertThat(principal.allowsAllSystems()).isTrue();
            assertThat(principal.allowsSystem("new-framework")).isTrue();
            assertThat(principal.allowsSystem(null)).isFalse();
        }
    }
    @Test void explicitListAndNoneStayRestricted() {
        var principal=new IngestServicePrincipal("test",SecurityConfig.parseIngestSystems("mbank-demo,mobile-bank-jiuwen-java,orders_api,inventory.api"));
        assertThat(principal.allowsSystem("mbank-demo")).isTrue();
        assertThat(principal.allowsSystem("new-framework")).isFalse();
        assertThat(principal.allowsSystem("orders_api")).isTrue();
        assertThat(principal.allowsSystem("inventory.api")).isTrue();
        assertThat(new IngestServicePrincipal("test",SecurityConfig.parseIngestSystems("NONE")).allowsSystem("mbank-demo")).isFalse();
    }
    @Test void malformedOrMixedControlsCannotSilentlyWidenCollection() {
        for(String value:new String[]{",", "mbank-demo,ALL", "*,mbank-demo", "NONE,mbank-demo", "bad/key"}) {
            assertThatThrownBy(()->SecurityConfig.parseIngestSystems(value)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(()->new IngestServicePrincipal("test",Set.of("*","mbank-demo"))).isInstanceOf(IllegalArgumentException.class);
    }
}
