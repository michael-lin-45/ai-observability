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
                .resolve("mbank-demo", "mobile-ai-bank-agent", "saa-wealth-recommend")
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
}
