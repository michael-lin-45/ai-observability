package com.observability.insight;

/**
 * 同形 404：请求的 snapshot/finding/event 不存在、已过期或不在当前授权范围内。
 *
 * <p>三种情况对调用方完全同形 —— 不得通过响应差异泄露「对象存在但属于他人」。
 * 控制器把它映射为 404，而不是 403（B1-R03：猜他域 snapshotId / 幂等 eventId 同形 404）。</p>
 */
public class InsightObjectNotFoundException extends RuntimeException {

    public InsightObjectNotFoundException(String message) {
        super(message);
    }
}
