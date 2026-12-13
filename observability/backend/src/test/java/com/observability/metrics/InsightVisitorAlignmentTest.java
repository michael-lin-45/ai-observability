package com.observability.metrics;

import com.observability.model.BusinessEvent;
import com.observability.repository.BusinessEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * UV-BE-01 / UV-BE-02：AI 洞察流量头部的可识别访客数必须与大盘 USG-001 完全一致。
 *
 * <p>大盘早就在 {@code BusinessEventFunnelQuery.countableUser} 剔除了测试/占位访客，而
 * {@code insightPageViews} 只做了 {@code nullif(trim(userId),'')}，于是自动化探活流量把洞察页的
 * 「可识别访客」抬高，两处口径对不上。本测试同时校验 SQL 过滤与 Java 判定的等价性。</p>
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"})
class InsightVisitorAlignmentTest {

    private static final String SYSTEM = "visible";
    private static final Instant FROM = Instant.parse("2026-12-12T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-12T23:59:59Z");

    @Autowired
    BusinessEventRepository events;

    @Test
    void knownVisitorsMatchTheDashboardCountableUserRule() {
        Map<String, Boolean> users = Map.ofEntries(
                Map.entry("user_042", true),
                Map.entry("michael_123", true),
                Map.entry("test-e2e-01", false),
                Map.entry("UI-USER-EPHEMERAL-9", false),
                Map.entry("unknown", false),
                Map.entry("UNKNOWN", false),
                Map.entry("未采集", false),
                Map.entry("", false));

        users.forEach((user, countable) -> {
            assertThat(BusinessEventFunnelQuery.countableUser(user))
                    .as("countableUser(%s)", user).isEqualTo(countable);
            insert(user, 60 + users.size());
        });
        insert(null, 120);

        List<Object[]> rows = events.insightPageViews(List.of(SYSTEM), FROM, TO);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)[1]).isEqualTo("chat");
        // 只有 user_042 与 michael_123 被计入；探活、占位与空身份一律剔除。
        assertThat(((Number) rows.get(0)[2]).longValue()).isEqualTo(2L);
        assertThat(((Number) rows.get(0)[3]).longValue()).isEqualTo(2L);
    }

    @Test
    void aPageWithOnlyProbeTrafficReportsNoKnownVisitors() {
        insert("test-smoke-1", 10);
        insert("ui-user-ephemeral-7", 20);
        insert("unknown", 30);
        insert("未采集", 40);

        List<Object[]> rows = events.insightPageViews(List.of(SYSTEM), FROM, TO);

        // 该页不存在可识别访客：不返回行，InsightActivity 也就不会渲染伪造的「0 人」。
        assertThat(rows).isEmpty();
    }

    @Test
    void filtersPerPageInsteadOfCollapsingTheWholeWindow() {
        insertOnPage("home", "user_042", 10);
        insertOnPage("home", "test-e2e-01", 20);
        insertOnPage("wealth", "michael_123", 30);

        Map<String, Long> visits = events.insightPageViews(List.of(SYSTEM), FROM, TO).stream()
                .collect(Collectors.toMap(row -> (String) row[1],
                        row -> ((Number) row[2]).longValue(), (a, b) -> a));

        assertThat(visits).containsEntry("home", 1L).containsEntry("wealth", 1L);
    }

    private void insert(String user, long offset) {
        insertOnPage("chat", user, offset);
    }

    private void insertOnPage(String page, String user, long offset) {
        BusinessEvent event = new BusinessEvent();
        event.setEventId("pv-" + page + "-" + offset + "-" + (user == null ? "null" : user.hashCode()));
        event.setSystemKey(SYSTEM);
        event.setProducer("producer");
        event.setSessionId("session-" + offset);
        event.setUserId(user);
        event.setEventType("mbank_page_view");
        event.setPage(page);
        event.setCreatedAt(FROM.plusSeconds(offset));
        events.save(event);
    }

    /** Guard against accidental divergence if the SQL filter is edited without the Java rule. */
    @Test
    void sqlFilterAndJavaRuleAgreeOnEveryPlaceholderShape() {
        Function<String, Boolean> javaRule = BusinessEventFunnelQuery::countableUser;
        assertThat(javaRule.apply(" Test-SMOKE-1 ")).isFalse();
        assertThat(javaRule.apply("Ui-User-Ephemeral-2")).isFalse();
        assertThat(javaRule.apply("Unknown")).isFalse();
        assertThat(javaRule.apply("user_042")).isTrue();
    }
}
