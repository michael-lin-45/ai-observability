package com.observability.process;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * profile-v1 的 source_kinds 是「源种类」（MODEL_CALL/DECLARED_PLAN/...），不是 record_kind。
 * 来源能力判定必须把 record_kind 映射回源种类，再核对 channel 与声明。
 */
class ProcessSourceProfileTest {

    private static ProcessSourceProfile parse(String sourcesJson) {
        TraceProcessProperties properties = new TraceProcessProperties();
        properties.setEnabled(true);
        properties.setRetentionDays(7);
        properties.setProfileV1("{\"schema_version\":\"1\",\"sources\":[" + sourcesJson + "]}");
        ProcessSourceProfile profile = new ProcessSourceProfile(properties);
        profile.parse();
        return profile;
    }

    private static final String WEALTH_SOURCE = "{"
            + "\"system_key\":\"mbank-demo\","
            + "\"producer\":\"mobile-ai-bank-agent\","
            + "\"service_name\":\"mobile-ai-bank-agent\","
            + "\"scope_name\":\"saa-wealth-recommend\","
            + "\"scope_version\":\"1\","
            + "\"framework\":\"SAA\","
            + "\"source_channels\":[\"SPRING_MODEL\",\"SPRING_PLANNER\",\"SPRING_TOOL\",\"SPRING_RULE\"],"
            + "\"source_kinds\":[\"MODEL_CALL\",\"DECLARED_PLAN\",\"TOOL_EXECUTION\",\"RULE_RESULT\"]"
            + "}";

    @Test
    void acceptsSourceKindsAndMapsRecordKinds() {
        ProcessSourceProfile profile = parse(WEALTH_SOURCE);

        assertTrue(profile.isConfigured());
        ProcessSourceProfile.Source source = profile
                .resolve("mbank-demo", "mobile-ai-bank-agent", "mobile-ai-bank-agent", "saa-wealth-recommend", "1")
                .orElseThrow();

        assertTrue(source.allows("SPRING_PLANNER", "PLAN_DECLARED"));
        assertTrue(source.allows("SPRING_TOOL", "TOOL_COMPLETED"));
        assertTrue(source.allows("SPRING_RULE", "RULE_EVALUATED"));
        assertFalse(source.allows("SPRING_PLANNER", "MODEL_STARTED"));
        assertFalse(source.allows("JIUWEN_MODEL", "MODEL_COMPLETED"));
    }

    @Test
    void rejectsRecordKindInSourceKinds() {
        String invalid = WEALTH_SOURCE.replace(
                "\"source_kinds\":[\"MODEL_CALL\"",
                "\"source_kinds\":[\"MODEL_STARTED\"");

        assertThrows(IllegalStateException.class, () -> parse(invalid));
    }

    @Test
    void bindsEachDimensionAndDoesNotGuessWhenLegacyIdentityIsAmbiguous() {
        String second = WEALTH_SOURCE.replace("\"producer\":\"mobile-ai-bank-agent\"", "\"producer\":\"second\"");
        String next = WEALTH_SOURCE.replace("\"scope_version\":\"1\"", "\"scope_version\":\"2\"");
        ProcessSourceProfile profile = parse(WEALTH_SOURCE + "," + second + "," + next);
        String system = "mbank-demo";
        String service = "mobile-ai-bank-agent";
        String scope = "saa-wealth-recommend";
        assertTrue(profile.resolve(system, service, service, scope, "1").isPresent());
        assertTrue(profile.resolve(system, service, "second", scope, "1").isPresent());
        assertTrue(profile.resolve(system, service, service, scope, "2").isPresent());
        assertFalse(profile.resolve(system, service, "second", scope, "2").isPresent());
        assertFalse(profile.resolve("another-system", service, service, scope, "1").isPresent());
        assertFalse(profile.resolve(system, "another-service", service, scope, "1").isPresent());
        assertFalse(profile.resolve(system, service, service, "another-scope", "1").isPresent());
        assertFalse(profile.resolveLegacyIngest(system, service, scope, "1").isPresent());
        assertFalse(profile.resolveLegacyRead(system, service, null, null).isPresent());
        assertFalse(profile.resolveLegacyRead(system, service, scope, "1").isPresent());
        assertFalse(profile.resolveLegacyRead(system, service, scope, null).isPresent());
        assertTrue(profile.resolveLegacyRead(system, service, scope, "2").isPresent());
        assertTrue(parse(WEALTH_SOURCE).resolveLegacyRead(system, service, null, null).isPresent());
        assertTrue(parse(WEALTH_SOURCE).resolveLegacyIngest(system, service, scope, "1").isPresent());
    }

    @Test
    void rejectsDuplicateIdentityEvenWhenSourceCapabilitiesDiffer() {
        String differentCapabilities = WEALTH_SOURCE.replace("\"MODEL_CALL\",", "")
                .replace("\"SPRING_MODEL\",", "");
        assertThrows(IllegalStateException.class, () -> parse(WEALTH_SOURCE + "," + differentCapabilities));
    }
}
