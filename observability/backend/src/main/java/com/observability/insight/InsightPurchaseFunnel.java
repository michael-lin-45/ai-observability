package com.observability.insight;

import com.observability.model.BusinessEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「产品购买漏斗」三步口径（WP-2）。
 *
 * <p>旧口径有四个结构性问题：只认 {@code WEALTH_PRODUCT}；把「点击购买 / 进入购买流程」拆成两个
 * 台阶、又把「模拟受理 / 实际成交」拆成两个；分母按单个产品卡 {@code exposureId} 计（1 轮推荐 3 个
 * 产品买 1 个就变成 33.3%）；强绑 {@code source='bound'}。</p>
 *
 * <p>现行口径：</p>
 * <ol>
 *   <li><b>产品曝光</b> — 产品品类集合内的 {@code mbank_result_card_impression}；</li>
 *   <li><b>点击购买</b> — {@code mbank_result_card_click(primary_action)} 或
 *       {@code mbank_business_flow_started} 任一到达即算（合并原两个台阶）；</li>
 *   <li><b>购买成功</b> — {@code mbank_business_flow_completed} 且结果为 SUCCESS / ACCEPTED。</li>
 * </ol>
 *
 * <p>三步统一按<b>单次推荐轮次</b> {@code (systemKey, producer, sessionId, turnId)} 去重：同一轮展示
 * N 个产品只记 1 次曝光，轮内点 1 个或 N 个也只记 1 次点击，轮内买成 1 个或 N 个同样只记 1 次成功。
 * 只有当一个会话的历史样本整轮都没有 {@code turnId} 时才回退 {@code searchId}，同轮绝不混用两种键
 * （混用会把一轮拆成两个桶，分子分母各自失真）。</p>
 *
 * <p>前置因果门禁保证数学不变量 {@code impressions >= clicks >= succeeded}（转化率不超过 100%）：
 * 点击必须发生在该轮首次曝光之后；成功必须命中已曝光轮次且在首次曝光后 24h 内。没有产品曝光的
 * 孤儿点击/发起/成交一律不计。服务端直推成交、浏览器侧漏报点击时，命中曝光即同步推进步骤 2 与
 * 步骤 3，绝不出现 {@code clicks < succeeded}。</p>
 */
final class InsightPurchaseFunnel {
    private static final Duration ORDER_WINDOW = Duration.ofHours(24);
    private static final Set<String> PRODUCT_CARD_TYPES =
            Set.of("WEALTH_PRODUCT", "FUND_PRODUCT", "PRODUCT");
    private static final Set<String> PRODUCT_BUSINESS_TYPES =
            Set.of("WEALTH_PURCHASE", "fund_purchase", "product_purchase");

    private InsightPurchaseFunnel() {}

    /**
     * @param impressions 命中产品曝光的推荐轮次数（步骤 1）
     * @param clicks      其中又命中点击购买的轮次数（步骤 2）
     * @param succeeded   其中又达成购买成功的轮次数（步骤 3）
     */
    record Counts(long impressions, long clicks, long succeeded) {}

    static Counts count(List<BusinessEvent> events) {
        if (events == null || events.isEmpty()) {
            return new Counts(0, 0, 0);
        }
        Set<SessionKey> turnScopedSessions = new LinkedHashSet<>();
        List<StageEvent> candidates = new ArrayList<>();
        for (BusinessEvent event : events) {
            int stage = stage(event);
            if (stage == 0 || !hasTrustedIdentity(event)) {
                continue;
            }
            String turn = trim(event.getTurnId());
            if (turn != null) {
                turnScopedSessions.add(new SessionKey(
                        trim(event.getSystemKey()), normalize(event.getProducer()), trim(event.getSessionId())));
            }
            candidates.add(new StageEvent(event, stage));
        }
        if (candidates.isEmpty()) {
            return new Counts(0, 0, 0);
        }

        Map<RoundKey, Round> rounds = new LinkedHashMap<>();
        Map<SessionKey, Round> latestRoundBySession = new LinkedHashMap<>();
        var ordered = candidates.stream()
                .sorted(Comparator.comparing((StageEvent item) -> item.event().getCreatedAt())
                        .thenComparingInt(StageEvent::stage))
                .toList();
        for (StageEvent item : ordered) {
            BusinessEvent event = item.event();
            SessionKey session = new SessionKey(
                    trim(event.getSystemKey()), normalize(event.getProducer()), trim(event.getSessionId()));
            RoundKey key = roundKey(event, session, turnScopedSessions);
            if (item.stage() == 1) {
                if (key == null) continue;
                Round round = rounds.get(key);
                if (round == null) {
                    round = new Round(event.getCreatedAt());
                    rounds.put(key, round);
                } else if (event.getCreatedAt().isBefore(round.impressedAt)) {
                    round.impressedAt = event.getCreatedAt();
                }
                latestRoundBySession.put(session, round);
                continue;
            }
            Round round = key == null ? null : rounds.get(key);
            if (round == null && item.stage() == 3) {
                // Multi-turn confirmation fallback: attach completion (stage 3) to the latest
                // impressed round in the same session within the 24h order window.
                round = latestRoundBySession.get(session);
            }
            if (round == null) {
                // Orphan click/start/completion: no product exposure in this window, never counted.
                continue;
            }
            Instant at = event.getCreatedAt();
            if (at.isBefore(round.impressedAt) || at.isAfter(round.impressedAt.plus(ORDER_WINDOW))) {
                continue;
            }
            round.stage = Math.max(round.stage, item.stage());
        }

        long clicks = 0;
        long succeeded = 0;
        for (Round round : rounds.values()) {
            if (round.stage >= 2) clicks++;
            if (round.stage >= 3) succeeded++;
        }
        return new Counts(rounds.size(), clicks, succeeded);
    }

    /** Latest product exposure among the events the funnel counts, or {@code null} when there is none. */
    static Instant lastImpression(List<BusinessEvent> events) {
        Instant latest = null;
        for (BusinessEvent event : events) {
            if (stage(event) != 1 || !hasTrustedIdentity(event)) continue;
            if (latest == null || event.getCreatedAt().isAfter(latest)) latest = event.getCreatedAt();
        }
        return latest;
    }

    /** Round identity: turn first, search only for payloads that never carried a turn. */
    private static RoundKey roundKey(BusinessEvent event, SessionKey session, Set<SessionKey> turnScopedSessions) {
        String turn = trim(event.getTurnId());
        if (turn != null) {
            return new RoundKey(session, "turn:" + turn);
        }
        if (turnScopedSessions.contains(session)) {
            return null;
        }
        String search = trim(event.getSearchId());
        return search == null ? null : new RoundKey(session, "search:" + search);
    }

    private static int stage(BusinessEvent event) {
        String type = event.getEventType();
        if (type == null) {
            return 0;
        }
        return switch (type) {
            case "mbank_result_card_impression" -> isProductCard(event) ? 1 : 0;
            case "mbank_result_card_click" -> isProductCard(event) && isPrimaryAction(event) ? 2 : 0;
            case "mbank_business_flow_started" -> isProductFlow(event) ? 2 : 0;
            case "mbank_business_flow_completed" ->
                    isProductFlow(event) && isSuccess(event.getResult()) ? 3 : 0;
            default -> 0;
        };
    }

    private static boolean isProductCard(BusinessEvent event) {
        String cardType = trim(event.getCardType());
        // Card events must declare a product category; a TRANSFER card is not a product.
        return cardType != null && PRODUCT_CARD_TYPES.contains(cardType);
    }

    private static boolean isPrimaryAction(BusinessEvent event) {
        String action = trim(event.getActionType());
        return "primary_action".equals(action);
    }

    private static boolean isProductFlow(BusinessEvent event) {
        String businessType = trim(event.getBusinessType());
        String cardType = trim(event.getCardType());
        boolean productBusiness = businessType != null && PRODUCT_BUSINESS_TYPES.contains(businessType);
        boolean productCard = cardType == null || PRODUCT_CARD_TYPES.contains(cardType);
        return productBusiness && productCard;
    }

    private static boolean isSuccess(String result) {
        String normalized = trim(result);
        return normalized != null
                && ("SUCCESS".equalsIgnoreCase(normalized) || "ACCEPTED".equalsIgnoreCase(normalized));
    }

    /** Trusted attribution only: an anonymously quarantined row has no producer or event id. */
    private static boolean hasTrustedIdentity(BusinessEvent event) {
        return event.getCreatedAt() != null
                && present(event.getSystemKey()) && present(event.getProducer())
                && present(event.getSessionId()) && present(event.getEventId());
    }

    private static String normalize(String value) {
        String trimmed = trim(value);
        return trimmed == null ? "" : trimmed;
    }

    private static String trim(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private record SessionKey(String system, String producer, String session) {}
    private record RoundKey(SessionKey session, String round) {}
    private record StageEvent(BusinessEvent event, int stage) {}

    private static final class Round {
        private Instant impressedAt;
        private int stage = 1;

        private Round(Instant impressedAt) {
            this.impressedAt = impressedAt;
        }
    }
}
