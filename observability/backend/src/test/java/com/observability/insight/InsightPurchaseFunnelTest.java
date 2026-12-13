package com.observability.insight;

import com.observability.model.BusinessEvent;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 产品购买漏斗三步口径（FNL-BE-01 ~ FNL-BE-07）。
 *
 * <p>核心断言不是"数了多少事件"，而是：三步统一按<b>推荐轮次</b>去重后
 * {@code impressions >= clicks >= succeeded} 恒成立，且没有前置曝光的孤儿永远不计。</p>
 */
class InsightPurchaseFunnelTest {

    private static final Instant T0 = Instant.parse("2026-12-02T10:00:00Z");
    private static final long DAY = 24 * 3600;

    @Test
    void countsOneRoundWithThreeProductsAsSingleImpressionAndSingleSuccess() {
        // FNL-BE-01：1 轮推荐曝光 3 个基金产品，点击其中 1 个并购买成功 => 1/1/1（绝不是 1/3）。
        List<BusinessEvent> events = List.of(
                impression("i-1", "t-1", "c-1", "e-1", "FUND_PRODUCT", 10),
                impression("i-2", "t-1", "c-2", "e-2", "FUND_PRODUCT", 10),
                impression("i-3", "t-1", "c-3", "e-3", "FUND_PRODUCT", 10),
                click("k-2", "t-1", "c-2", "e-2", "FUND_PRODUCT", "primary_action", 20),
                completed("d-2", "t-1", "c-2", "f-2", "fund_purchase", "SUCCESS", 40));

        InsightPurchaseFunnel.Counts counts = InsightPurchaseFunnel.count(events);

        assertThat(counts).isEqualTo(new InsightPurchaseFunnel.Counts(1, 1, 1));
    }

    @Test
    void keepsImpressionsWithoutAnyInteraction() {
        // FNL-BE-02：曝光 3 个产品、未点击未购买 => 1/0/0，且不判为空数据。
        List<BusinessEvent> events = List.of(
                impression("i-1", "t-1", "c-1", "e-1", "FUND_PRODUCT", 10),
                impression("i-2", "t-1", "c-2", "e-2", "FUND_PRODUCT", 10),
                impression("i-3", "t-1", "c-3", "e-3", "FUND_PRODUCT", 10));

        assertThat(InsightPurchaseFunnel.count(events)).isEqualTo(new InsightPurchaseFunnel.Counts(1, 0, 0));
    }

    @Test
    void deduplicatesMultipleClicksAndPurchasesInsideOneRound() {
        // FNL-BE-03：同轮点 2 个、买成 2 个 => 仍是 1/1/1（绝不出现 clicks=2 或 succeeded=2）。
        List<BusinessEvent> events = List.of(
                impression("i-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", 10),
                impression("i-2", "t-1", "c-2", "e-2", "WEALTH_PRODUCT", 10),
                impression("i-3", "t-1", "c-3", "e-3", "WEALTH_PRODUCT", 10),
                click("k-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", "primary_action", 20),
                click("k-2", "t-1", "c-2", "e-2", "WEALTH_PRODUCT", "primary_action", 21),
                completed("d-1", "t-1", "c-1", "f-1", "fund_purchase", "SUCCESS", 40),
                completed("d-2", "t-1", "c-2", "f-2", "fund_purchase", "ACCEPTED", 41));

        InsightPurchaseFunnel.Counts counts = InsightPurchaseFunnel.count(events);

        assertThat(counts).isEqualTo(new InsightPurchaseFunnel.Counts(1, 1, 1));
        assertThat(counts.impressions()).isGreaterThanOrEqualTo(counts.clicks());
        assertThat(counts.clicks()).isGreaterThanOrEqualTo(counts.succeeded());
    }

    @Test
    void mergesFlowStartedIntoClickStepAndRecoversMissingBrowserClick() {
        // FNL-BE-05a：有曝光 + 发起但缺点击包 => 1/1/0。
        List<BusinessEvent> startedWithoutClick = List.of(
                impression("i-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", 10),
                started("s-1", "t-1", "c-1", "f-1", "WEALTH_PURCHASE", 30));

        assertThat(InsightPurchaseFunnel.count(startedWithoutClick))
                .isEqualTo(new InsightPurchaseFunnel.Counts(1, 1, 0));

        // FNL-BE-05b：服务端直推成交、浏览器漏报点击 => 同步推进为 1/1/1，绝不倒挂成 1/0/1。
        List<BusinessEvent> completedWithoutClick = List.of(
                impression("i-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", 10),
                completed("d-1", "t-1", "c-1", "f-1", "WEALTH_PURCHASE", "ACCEPTED", 40));

        InsightPurchaseFunnel.Counts recovered = InsightPurchaseFunnel.count(completedWithoutClick);

        assertThat(recovered).isEqualTo(new InsightPurchaseFunnel.Counts(1, 1, 1));
        assertThat(recovered.clicks()).isEqualTo(recovered.succeeded());
    }

    @Test
    void rejectsOrphansNonPrimaryAndNonProductEvents() {
        // FNL-BE-07：缺曝光的孤儿 clicks/started/completed 一律不计。
        List<BusinessEvent> orphans = List.of(
                click("k-1", "t-orphan", "c-1", "e-1", "WEALTH_PRODUCT", "primary_action", 20),
                started("s-1", "t-orphan", "c-1", "f-1", "WEALTH_PURCHASE", 30),
                completed("d-1", "t-orphan", "c-1", "f-1", "WEALTH_PURCHASE", "ACCEPTED", 40));

        assertThat(InsightPurchaseFunnel.count(orphans)).isEqualTo(new InsightPurchaseFunnel.Counts(0, 0, 0));

        // 有曝光但只有 open 解读点击 => 1/0/0；secondary_action 同样不进步骤 2。
        List<BusinessEvent> interpretationOnly = List.of(
                impression("i-open", "t-open", "c-1", "e-1", "WEALTH_PRODUCT", 10),
                click("k-open", "t-open", "c-1", "e-1", "WEALTH_PRODUCT", "open", 20),
                click("k-secondary", "t-open", "c-1", "e-1", "WEALTH_PRODUCT", "secondary_action", 21));

        assertThat(InsightPurchaseFunnel.count(interpretationOnly))
                .isEqualTo(new InsightPurchaseFunnel.Counts(1, 0, 0));

        // 转账卡不是产品卡：曝光与点击都不进漏斗。
        List<BusinessEvent> transfer = new ArrayList<>(List.of(
                impression("i-x", "t-x", "c-1", "e-1", "TRANSFER", 10),
                click("k-x", "t-x", "c-1", "e-1", "TRANSFER", "primary_action", 20)));
        transfer.add(started("s-x", "t-x", "c-1", "f-x", "TRANSFER", 30));
        transfer.add(completed("d-x", "t-x", "c-1", "f-x", "TRANSFER", "SUCCESS", 40));

        assertThat(InsightPurchaseFunnel.count(transfer)).isEqualTo(new InsightPurchaseFunnel.Counts(0, 0, 0));
    }

    @Test
    void rejectsEventsWithoutTrustedAttribution() {
        // FNL-BE-04：匿名隔离事件（无 producer / 无 eventId）不计入；受信任写入照常计入。
        BusinessEvent anonymous = impression("i-anon", "t-anon", "c-1", "e-1", "WEALTH_PRODUCT", 10);
        anonymous.setProducer(null);
        anonymous.setEventId(null);

        BusinessEvent trustedBff = impression("i-bff", "t-bff", "c-1", "e-1", "WEALTH_PRODUCT", 10);
        trustedBff.setSource("bff");
        BusinessEvent trustedBound = impression("i-bound", "t-bound", "c-1", "e-1", "WEALTH_PRODUCT", 10);
        trustedBound.setSource("bound");

        assertThat(InsightPurchaseFunnel.count(List.of(anonymous, trustedBff, trustedBound)))
                .isEqualTo(new InsightPurchaseFunnel.Counts(2, 0, 0));
    }

    @Test
    void separatesRoundsByTurnAndNeverJoinsAcrossSystemsOrSessions() {
        BusinessEvent sameTurnOtherSystem = impression("i-sys", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", 10);
        sameTurnOtherSystem.setSystemKey("sys-b");

        List<BusinessEvent> events = List.of(
                impression("i-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", 10),
                sameTurnOtherSystem,
                click("k-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", "primary_action", 20),
                // 第二轮：独立曝光但没有任何交互
                impression("i-2", "t-2", "c-9", "e-9", "PRODUCT", 30));

        assertThat(InsightPurchaseFunnel.count(events)).isEqualTo(new InsightPurchaseFunnel.Counts(3, 1, 0));
    }

    @Test
    void boundsSuccessToTwentyFourHoursAfterFirstExposure() {
        List<BusinessEvent> inWindow = List.of(
                impression("i-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", 10),
                click("k-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", "primary_action", 20),
                completed("d-1", "t-1", "c-1", "f-1", "WEALTH_PURCHASE", "ACCEPTED", 10 + DAY));

        assertThat(InsightPurchaseFunnel.count(inWindow)).isEqualTo(new InsightPurchaseFunnel.Counts(1, 1, 1));

        List<BusinessEvent> outOfWindow = List.of(
                impression("i-2", "t-2", "c-1", "e-1", "WEALTH_PRODUCT", 10),
                click("k-2", "t-2", "c-1", "e-1", "WEALTH_PRODUCT", "primary_action", 20),
                completed("d-2", "t-2", "c-1", "f-2", "WEALTH_PURCHASE", "ACCEPTED", 10 + DAY + 1));

        assertThat(InsightPurchaseFunnel.count(outOfWindow)).isEqualTo(new InsightPurchaseFunnel.Counts(1, 1, 0));
    }

    @Test
    void fallsBackToSearchIdOnlyWhenNoTurnEverCarriedOne() {
        // 历史样本整轮无 turnId => 单 searchId 一轮只记 1 次曝光（不是每卡一次）。
        BusinessEvent legacyImpressionA = impression("legacy-i-1", null, "c-1", "e-1", "WEALTH_PRODUCT", 10);
        legacyImpressionA.setSearchId("search-legacy");
        BusinessEvent legacyImpressionB = impression("legacy-i-2", null, "c-2", "e-2", "WEALTH_PRODUCT", 10);
        legacyImpressionB.setSearchId("search-legacy");
        BusinessEvent legacyClick = click("legacy-k-1", null, "c-1", "e-1", "WEALTH_PRODUCT", "primary_action", 20);
        legacyClick.setSearchId("search-legacy");

        assertThat(InsightPurchaseFunnel.count(List.of(legacyImpressionA, legacyImpressionB, legacyClick)))
                .isEqualTo(new InsightPurchaseFunnel.Counts(1, 1, 0));

        // 同一会话已有 turnId 时，不带 turnId 的事件不再用 searchId 另开一桶。
        List<BusinessEvent> mixed = List.of(
                impression("i-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", 10),
                click("k-1", "t-1", "c-1", "e-1", "WEALTH_PRODUCT", "primary_action", 20),
                legacyClick);

        assertThat(InsightPurchaseFunnel.count(mixed)).isEqualTo(new InsightPurchaseFunnel.Counts(1, 1, 0));
    }

    private static BusinessEvent impression(String id, String turn, String card, String exposure,
                                            String cardType, long sec) {
        var event = base(id, turn, sec);
        event.setCardId(card);
        event.setExposureId(exposure);
        event.setCardType(cardType);
        event.setSearchId("search-1");
        event.setEventType("mbank_result_card_impression");
        return event;
    }

    private static BusinessEvent click(String id, String turn, String card, String exposure,
                                       String cardType, String actionType, long sec) {
        var event = impression(id, turn, card, exposure, cardType, sec);
        event.setEventType("mbank_result_card_click");
        event.setActionType(actionType);
        return event;
    }

    private static BusinessEvent started(String id, String turn, String card, String flow,
                                         String businessType, long sec) {
        var event = base(id, turn, sec);
        event.setCardId(card);
        event.setFlowId(flow);
        event.setBusinessType(businessType);
        event.setEventType("mbank_business_flow_started");
        return event;
    }

    private static BusinessEvent completed(String id, String turn, String card, String flow,
                                           String businessType, String result, long sec) {
        var event = started(id, turn, card, flow, businessType, sec);
        event.setEventType("mbank_business_flow_completed");
        event.setResult(result);
        return event;
    }

    private static BusinessEvent base(String id, String turn, long sec) {
        var event = new BusinessEvent();
        event.setEventId(id);
        event.setSystemKey("sys-a");
        event.setProducer("prod-a");
        event.setSessionId("session-1");
        event.setTurnId(turn);
        event.setSource("bff");
        event.setCreatedAt(T0.plusSeconds(sec));
        return event;
    }
}
