package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.repository.SessionTurnRepository;
import com.observability.session.SessionFactEventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class TraceRootFactBindingConfigurationTest {
    @TempDir Path temp;
    private static final String PROFILE="""
            {"schemaVersion":1,"systemKey":"mobile-bank-jiuwen-java","rootServiceName":"intent-bank-router",
             "sessionProducer":"mobile-bank-jiuwen-java-e2e","entryProfileId":"consumer-restricted-recovery-v1"}
            """;
    private final SystemDirectory directory=mock(SystemDirectory.class);
    private final ApplicationContextRunner runner=new ApplicationContextRunner()
            .withUserConfiguration(TraceRootFactBindingConfiguration.class)
            .withBean(SystemDirectory.class,()->directory)
            .withBean(ObjectMapper.class,ObjectMapper::new)
            .withBean(SessionFactEventRepository.class,()->mock(SessionFactEventRepository.class))
            .withBean(SessionTurnRepository.class,()->mock(SessionTurnRepository.class));

    private ApplicationContextRunner enabled(String text) throws Exception {
        Path file=temp.resolve("profile.json");Files.writeString(file,text);
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        when(directory.systems()).thenReturn(List.of(new RegisteredSystem("mobile-bank-jiuwen-java","openjiuwen-v1",
                Set.of("intent-bank-router","transfer-agent"),"demo","ACTIVE")));
        when(directory.systemKeyForProducer("mobile-bank-jiuwen-java-e2e")).thenReturn(Optional.of("mobile-bank-jiuwen-java"));
        return runner.withPropertyValues("observability.trace.root-fact-binding.enabled=true",
                "observability.trace.root-fact-binding.file="+file,
                "observability.trace.root-fact-binding.sha256="+sha);
    }
    @Test void defaultAndExplicitOffDoNotReadAnyProfileOrDirectory() {
        runner.run(c->assertThat(c).doesNotHaveBean(TraceRootFactBinding.class));
        runner.withPropertyValues("observability.trace.root-fact-binding.enabled=false")
                .run(c->assertThat(c).doesNotHaveBean(TraceRootFactBinding.class));
        verifyNoInteractions(directory);
    }
    @Test void exactApprovedFileAndRegistrationEnableOneBinding() throws Exception {
        enabled(PROFILE).run(c->assertThat(c).hasNotFailed().hasSingleBean(TraceRootFactBinding.class));
    }
    @Test void sdkVersionRequiresItsExactClosedProfile() throws Exception {
        String sdk=PROFILE.replace("\"schemaVersion\":1","\"schemaVersion\":2")
                .replace("consumer-restricted-recovery-v1","consumer-sdk-root-v2");
        enabled(sdk).run(c->assertThat(c).hasNotFailed().hasSingleBean(TraceRootFactBinding.class));
        enabled(PROFILE.replace("\"schemaVersion\":1","\"schemaVersion\":2"))
                .run(c->assertThat(c.getStartupFailure()).hasRootCauseMessage("TRACE_ROOT_FACT_BINDING_INVALID"));
        enabled(PROFILE.replace("consumer-restricted-recovery-v1","consumer-sdk-root-v2"))
                .run(c->assertThat(c.getStartupFailure()).hasRootCauseMessage("TRACE_ROOT_FACT_BINDING_INVALID"));
    }
    @Test void absentFileAndHashMismatchFailStartupWithoutParserText() throws Exception {
        runner.withPropertyValues("observability.trace.root-fact-binding.enabled=true")
                .run(c->assertThat(c.getStartupFailure()).hasRootCauseMessage("TRACE_ROOT_FACT_BINDING_INVALID"));
        enabled(PROFILE).withPropertyValues("observability.trace.root-fact-binding.sha256="+"0".repeat(64))
                .run(c->assertThat(c.getStartupFailure()).hasRootCauseMessage("TRACE_ROOT_FACT_BINDING_INVALID"));
    }
    @ParameterizedTest @ValueSource(strings={"null","[]","{}","duplicate","extra","wrong-producer","wrong-root",
            "wrong-system","wrong-entry","bool-schema","trailing","oversize"})
    void invalidProfileShapeAndNamespaceFailStartup(String variant) throws Exception {
        String raw=switch(variant){
            case "duplicate"->PROFILE.replace("\"schemaVersion\":1","\"schemaVersion\":1,\"schemaVersion\":1");
            case "extra"->PROFILE.replace("\"schemaVersion\":1","\"schemaVersion\":1,\"requestOverride\":true");
            case "wrong-producer"->PROFILE.replace("mobile-bank-jiuwen-java-e2e","foreign-source");
            case "wrong-root"->PROFILE.replace("intent-bank-router","transfer-agent");
            case "wrong-system"->PROFILE.replace("\"systemKey\":\"mobile-bank-jiuwen-java\"","\"systemKey\":\"foreign\"");
            case "wrong-entry"->PROFILE.replace("consumer-restricted-recovery-v1","other-entry");
            case "bool-schema"->PROFILE.replace("\"schemaVersion\":1","\"schemaVersion\":true");
            case "trailing"->PROFILE+" {}";
            case "oversize"->PROFILE+" ".repeat(8192);
            default->variant;
        };
        enabled(raw).run(c->assertThat(c.getStartupFailure()).hasRootCauseMessage("TRACE_ROOT_FACT_BINDING_INVALID"));
    }
    @ParameterizedTest @ValueSource(strings={"inactive","unregistered","cross-domain","duplicate-root-owner","missing-root"})
    void invalidRegistryRejectsAtStartup(String variant) throws Exception {
        var configured=enabled(PROFILE);
        if("unregistered".equals(variant))when(directory.systemKeyForProducer(anyString())).thenReturn(Optional.empty());
        if("cross-domain".equals(variant))when(directory.systemKeyForProducer(anyString())).thenReturn(Optional.of("foreign"));
        if("inactive".equals(variant))when(directory.systems()).thenReturn(List.of(new RegisteredSystem("mobile-bank-jiuwen-java",
                "openjiuwen-v1",Set.of("intent-bank-router"),"demo","INACTIVE")));
        if("missing-root".equals(variant))when(directory.systems()).thenReturn(List.of(new RegisteredSystem("mobile-bank-jiuwen-java",
                "openjiuwen-v1",Set.of("transfer-agent"),"demo","ACTIVE")));
        if("duplicate-root-owner".equals(variant))when(directory.systems()).thenReturn(List.of(
                new RegisteredSystem("mobile-bank-jiuwen-java","openjiuwen-v1",Set.of("intent-bank-router"),"demo","ACTIVE"),
                new RegisteredSystem("foreign","other",Set.of("intent-bank-router"),"demo","ACTIVE")));
        configured.run(c->assertThat(c.getStartupFailure()).hasRootCauseMessage("TRACE_ROOT_FACT_BINDING_INVALID"));
    }
}
