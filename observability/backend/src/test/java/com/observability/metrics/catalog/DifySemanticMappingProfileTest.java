package com.observability.metrics.catalog;

import com.observability.metrics.BackendMetricCatalog;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * dify-v1 profile contract (design/73 §5, design/74 §B).
 *
 * <p>Dify's truth source is the DB projector, so these rules must resolve the
 * canonical semconv names the projector emits. The current generated catalog is the single
 * source of truth for which ids exist:
 * <ul>
 *   <li>present and expected to light up: RUN-005 / RUN-011 / RUN-012 / REL-016 / QLT-021..023</li>
 *   <li>unmapped here: bank-only AGT-020; absent globally: AGT-021/022 and RUN-013 — never referenced</li>
 *   <li>forbidden: RUN-004 (TTFT not exported until probed), AGT-016..018 (no Skill concept),
 *       RUN-015 (node-level token attribution unavailable)</li>
 * </ul>
 */
class DifySemanticMappingProfileTest {

    private static SemanticMappingProfile profile;

    @BeforeAll
    static void loadProfile() {
        // Constructing the repository loads every classpath profile, so an invalid
        // dify-v1.yaml fails here (and in every other profile test) instead of silently.
        profile = new SemanticMappingRepository(new BackendMetricCatalog()).require("dify-v1");
    }

    @Test
    void bankCountCatalogAdditionDoesNotAuthorizeDifyToolSources() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        Set<String> ids = Set.copyOf(catalog.listCatalog().stream()
                .map(BackendMetricCatalog.MetricCatalogEntry::metricId).toList());

        assertThat(ids).contains("RUN-005", "RUN-011", "RUN-012", "REL-016",
                "QLT-021", "QLT-022", "QLT-023");
        // Global existence is different from a profile's authorization to produce the source.
        assertThat(ids).contains("AGT-020").doesNotContain("AGT-021", "AGT-022");
        assertThat(catalog.describe("AGT-020").status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);
        assertThat(profile.resolve("bank.jiuwen.tool.execution.count", Map.of()).mapped()).isFalse();
        assertThat(profile.rules()).noneMatch(rule -> "AGT-020".equals(rule.metricId())
                || rule.onAttr().values().stream().anyMatch(targets -> targets.containsValue("AGT-020")));
        assertThat(ids).doesNotContain("RUN-013");
    }

    @Test
    void durationAndTokenRulesResolveToTheirCatalogIds() {
        assertThat(profile.resolve("gen_ai.client.operation.duration", Map.of()).metricId())
                .isEqualTo("RUN-005");
        assertThat(profile.resolve("gen_ai.client.operation.duration", Map.of()).renameCanonicalTo())
                .isEqualTo("gen_ai.client.operation.duration");
        assertThat(profile.resolve("gen_ai.client.token.usage", Map.of("gen_ai.token.type", "input")).metricId())
                .isEqualTo("RUN-011");
        assertThat(profile.resolve("gen_ai.client.token.usage", Map.of("gen_ai.token.type", "output")).metricId())
                .isEqualTo("RUN-012");
        // A token type outside the catalogued pair must not be coerced into a neighbouring id.
        assertThat(profile.resolve("gen_ai.client.token.usage", Map.of("gen_ai.token.type", "cache_read")).mapped())
                .isFalse();
    }

    @Test
    void difyNamespaceIsStrippedBeforeMatching() {
        // The projector emits `dify.request.count`; the rule is declared on the stripped name.
        assertThat(profile.strip("dify.request.count")).isEqualTo("request.count");
        assertThat(profile.resolve("dify.request.count", Map.of()).metricId()).isEqualTo("REL-016");
        assertThat(profile.resolve("request.count", Map.of()).metricId()).isEqualTo("REL-016");
        assertThat(profile.strip("node.execution.count")).isEqualTo("execution.count");
    }

    @Test
    void feedbackFamilyMapsToQualityIds() {
        // message_feedbacks is the only real user-feedback source in the project (73 DFY-Q5).
        assertThat(profile.resolve("dify.feedback.rating.up.count", Map.of()).metricId()).isEqualTo("QLT-021");
        assertThat(profile.resolve("dify.feedback.rating.down.count", Map.of()).metricId()).isEqualTo("QLT-022");
        assertThat(profile.resolve("dify.feedback.rating.coverage", Map.of()).metricId()).isEqualTo("QLT-023");
        // Mobile-bank funnel ids are a different measurement and must never be produced here.
        assertThat(profile.resolve("bus.conversion.rate", Map.of()).mapped()).isFalse();
        assertThat(profile.resolve("usg.visited.user.count", Map.of()).mapped()).isFalse();
    }

    @Test
    void toolAndSkillInstrumentsStayUnmapped() {
        // Bank-only AGT-020 is not a Dify source; AGT-021/022 remain absent and Skill has no Dify concept.
        assertThat(profile.resolve("gen_ai.tool.call.count", Map.of()).mapped()).isFalse();
        assertThat(profile.resolve("gen_ai.tool.duration", Map.of()).mapped()).isFalse();
        assertThat(profile.resolve("gen_ai.tool.error.count", Map.of()).mapped()).isFalse();
        assertThat(profile.resolve("gen_ai.skill.call.count", Map.of()).mapped()).isFalse();
    }

    @Test
    void forbiddenMetricsAreNeverProducedByAnyRule() {
        for (String forbidden : Set.of("RUN-004", "AGT-016", "AGT-017", "AGT-018", "RUN-015")) {
            assertThat(profile.rules())
                    .as("forbidden id %s must not appear in any match rule", forbidden)
                    .noneMatch(rule -> forbidden.equals(rule.metricId())
                            || rule.onAttr().values().stream()
                                    .anyMatch(targets -> targets.containsValue(forbidden)));
        }
    }

    @Test
    void sessionAliasRejectsTheLangSmithProjectKey() {
        // langsmith.trace.session_id is a LangSmith project alias, never a business session key.
        assertThat(profile.aliasTargets()).doesNotContainKey("langsmith.trace.session_id");
        assertThat(profile.aliasGroups().get("session")).containsExactly("dify.conversation.id");
        assertThat(profile.aliasGroups().get("provider"))
                .containsExactlyInAnyOrder("gen_ai.provider.name", "gen_ai.system");
    }

    @Test
    void selfDeclaredMetricIdStillWins() {
        // The projector may declare its own catalog id; the catalog remains the validator.
        assertThat(profile.resolve("anything", Map.of("ai.metric.id", "RUN-005")).metricId())
                .isEqualTo("RUN-005");
    }
}
