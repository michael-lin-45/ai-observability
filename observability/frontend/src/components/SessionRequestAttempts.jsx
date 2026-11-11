import React from 'react';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

export default function SessionRequestAttempts({ turn, session, onTraceClick }) {
  useI18n();
  if (!Array.isArray(turn.attempts) || !turn.attempts.length) return null;
  const { systemKey, producer, sessionId } = session;
  const canOpenTrace = onTraceClick && systemKey && producer && sessionId;
  const label = phrase('已记录的请求尝试');

  return (
    <section aria-label={label} style={{ fontSize: 12, marginBlock: 8 }}>
      <strong>{label}</strong>
      {Number.isSafeInteger(turn.recordedAttemptTokens) && (
        <span style={{ marginInlineStart: 8 }}>
          {phrase('已记录尝试 Token 合计 {0}', [turn.recordedAttemptTokens])}
        </span>
      )}
      <ol>
        {turn.attempts.map((attempt, index) => (
          <li key={attempt.attemptId} style={{ overflowWrap: 'anywhere' }}>
            {phrase('尝试 {0}', [index + 1])}{' · '}
            {attempt.status === 'failed' && <>{phrase('请求失败')} · </>}
            {attempt.status === 'completed' && <>{phrase('请求完成')} · </>}
            {attempt.status === 'waiting' && <>{phrase('请求等待输入')} · </>}
            {attempt.status === 'cancelled' && <>{phrase('请求已取消')} · </>}
            <code>{attempt.attemptId}</code>
            {Number.isSafeInteger(attempt.tokens) && <span> · {attempt.tokens} Token</span>}
            {attempt.traceId && canOpenTrace && (
              <button type="button" style={{ marginInlineStart: 8 }}
                onClick={() => onTraceClick(attempt.traceId, { systemKey, producer, sessionId, sourceSystemKey: systemKey })}>
                {phrase('查看尝试 {0} 的 Trace', [index + 1])}
              </button>
            )}
          </li>
        ))}
      </ol>
    </section>
  );
}
