package com.observability.service;

import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * 转化漏斗分析服务
 */
@Slf4j
@Service
public class ConversionFunnelService {

    private final SessionRepository sessionRepository;

    public ConversionFunnelService(SessionRepository sessionRepository) {
        this.sessionRepository = sessionRepository;
    }

    /**
     * 获取转化漏斗数据
     *
     * @param from 开始时间
     * @param to   结束时间
     */
    Map<String, Object> getFunnel(Instant from, Instant to) {
        return getFunnelInternal(from,to,null);
    }
    public Map<String,Object> getFunnel(Instant from,Instant to,com.observability.security.SystemQueryScope scope) {
        if(scope==null || scope.readableSystemKeys().isEmpty()) throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        return getFunnelInternal(from,to,scope);
    }
    private Map<String,Object> getFunnelInternal(Instant from,Instant to,com.observability.security.SystemQueryScope scope) {
        if (from == null) from = Instant.now().minusSeconds(86400);
        if (to == null) to = Instant.now();

        List<Session> sessions = scope==null ? sessionRepository.findByTimeRange(from,to,
                org.springframework.data.domain.PageRequest.of(0,Integer.MAX_VALUE)).getContent()
                : sessionRepository.findScopedByTimeRange(scope.readableSystemKeys(),from,to);

        // 漏斗阶段: 进入会话 → 意图识别 → 业务路由 → 业务执行 → 业务完成
        // 20260828 修复: 原判定 flow.contains("L1")/("L2") 与实际数据格式(intentFlow 存
        // "CHAT"/"TRANSFER→CHAT" 等意图链)永不匹配，导致路由/执行恒为 0。
        // 新语义（对齐银行 Agent 业务漏斗）:
        //   业务路由 = intentFlow 含业务域(TRANSFER/BILL/WEALTH) —— 纯闲聊会话在此自然衰减
        //   业务执行 = 已路由到业务域 且 会话轮次>=2（发生过参数补全/执行交互）
        //   业务完成 = 已路由业务域 且 status=completed
        long totalSessions = sessions.size();
        long intentRecognized = 0;
        long bizRouted = 0;
        long bizExecuted = 0;
        long businessCompleted = 0;

        for (Session s : sessions) {
            String flow = s.getIntentFlow();
            String status = s.getStatus();
            boolean hasIntent = flow != null && !flow.isBlank();
            boolean routedToBiz = hasIntent
                    && flow.toUpperCase().matches(".*\\b(TRANSFER|BILL|WEALTH)\\b.*|.*(TRANSFER|BILL_QUERY|BILL_DETAIL|WEALTH_FILTER|WEALTH_INTERPRET|WEALTH_PURCHASE|WEALTH_RECOMMEND).*");
            int turns = s.getTurnCount() == null ? 0 : s.getTurnCount();

            if (hasIntent) intentRecognized++;
            if (routedToBiz) bizRouted++;
            // 业务执行: 路由到业务域后，发生过多轮交互(参数补全/确认) 或 单轮已完成。
            // 保证漏斗单调: 业务完成(20) 不会大于 业务执行。
            if (routedToBiz && (turns >= 2 || "completed".equals(status))) bizExecuted++;
            if (routedToBiz && "completed".equals(status)) businessCompleted++;
        }

        long rateDenominator = totalSessions;

        List<Map<String, Object>> stages = new ArrayList<>();
        stages.add(Map.of("stage", "进入会话", "count", totalSessions,
                "rate", totalSessions == 0 ? 0.0 : 100.0));
        stages.add(Map.of("stage", "意图识别", "count", intentRecognized,
                "rate", rateDenominator == 0 ? 0.0 : Math.round(intentRecognized * 1000.0 / rateDenominator) / 10.0));
        stages.add(Map.of("stage", "业务路由", "count", bizRouted,
                "rate", rateDenominator == 0 ? 0.0 : Math.round(bizRouted * 1000.0 / rateDenominator) / 10.0));
        stages.add(Map.of("stage", "业务执行", "count", bizExecuted,
                "rate", rateDenominator == 0 ? 0.0 : Math.round(bizExecuted * 1000.0 / rateDenominator) / 10.0));
        stages.add(Map.of("stage", "业务完成", "count", businessCompleted,
                "rate", rateDenominator == 0 ? 0.0 : Math.round(businessCompleted * 1000.0 / rateDenominator) / 10.0));

        if(scope!=null && totalSessions==0) {
            for(int i=0;i<stages.size();i++) {
                Map<String,Object> stage=new LinkedHashMap<>(stages.get(i));stage.put("rate",null);stages.set(i,stage);
            }
        }
        // 流失节点
        List<Map<String, Object>> dropOffs = new ArrayList<>();
        long l1Drop = intentRecognized - bizRouted;
        long l2Drop = bizRouted - bizExecuted;
        long bizDrop = bizExecuted - businessCompleted;

        if (l1Drop > 0) {
            dropOffs.add(Map.of("stage", "意图识别→业务路由", "count", l1Drop,
                    "rate", Math.round(l1Drop * 1000.0 / Math.max(intentRecognized, 1)) / 10.0));
        }
        if (l2Drop > 0) {
            dropOffs.add(Map.of("stage", "业务路由→业务执行", "count", l2Drop,
                    "rate", Math.round(l2Drop * 1000.0 / Math.max(bizRouted, 1)) / 10.0));
        }
        if (bizDrop > 0) {
            dropOffs.add(Map.of("stage", "业务执行→业务完成", "count", bizDrop,
                    "rate", Math.round(bizDrop * 1000.0 / Math.max(bizExecuted, 1)) / 10.0));
        }

        // 放弃率饼图数据: 把 dropOffs 映射为 [{ name: stage, value: count }]
        List<Map<String, Object>> abandonPie = new ArrayList<>();
        for (Map<String, Object> drop : dropOffs) {
            abandonPie.add(Map.of(
                    "name", drop.get("stage"),
                    "value", drop.get("count")));
        }

        // 漏斗明细: 基于 stages 逐阶段生成明细行
        List<Map<String, Object>> details = new ArrayList<>();
        for (int i = 0; i < stages.size(); i++) {
            Map<String, Object> stageMap = stages.get(i);
            String stageName = (String) stageMap.get("stage");
            long entered = ((Number) stageMap.get("count")).longValue();
            long completed;
            if (i < stages.size() - 1) {
                completed = ((Number) stages.get(i + 1).get("count")).longValue();
            } else {
                completed = entered; // 末阶段完成数 = 自身
            }
            long abandoned = Math.max(0, entered - completed);

            String conversionRate;
            String abandonRate;
            if (entered == 0) {
                conversionRate = "—";
                abandonRate = "—";
            } else {
                conversionRate = String.format("%.1f%%", completed * 100.0 / entered);
                abandonRate = String.format("%.1f%%", abandoned * 100.0 / entered);
            }

            // 主要放弃原因: 在 dropOffs 中找以 "本阶段名→" 开头的那条
            String reason = "—";
            String prefix = stageName + "→";
            for (Map<String, Object> drop : dropOffs) {
                String dropStage = (String) drop.get("stage");
                if (dropStage.startsWith(prefix)) {
                    reason = dropStage.substring(prefix.length());
                    break;
                }
            }

            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("stage", stageName);
            detail.put("entered", entered);
            detail.put("completed", completed);
            detail.put("abandoned", abandoned);
            detail.put("conversionRate", conversionRate);
            detail.put("abandonRate", abandonRate);
            detail.put("reason", reason);
            details.add(detail);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("stages", stages);
        if(scope!=null) result.put("sourceStatus",sessions.isEmpty()?"NO_DATA":"FRESH");
        result.put("dropOffs", dropOffs);
        result.put("abandonPie", abandonPie);
        result.put("details", details);
        return result;
    }
}
