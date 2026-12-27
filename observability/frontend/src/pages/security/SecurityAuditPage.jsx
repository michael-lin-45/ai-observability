import { useI18n } from '../../i18n/I18nProvider';
import { phrase } from '../../i18n/phrases';
import React, { useEffect, useMemo, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Empty from 'antd/es/empty';
import Input from 'antd/es/input';
import Modal from 'antd/es/modal';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import { fetchSecurityAuditEvents } from '../../api/security';
import { formatBeijingTime } from '../../utils/time';
import './securityAudit.css';

const PAGE_SIZE = 50;

const EMPTY_FILTERS = Object.freeze({
  actorUsername: '',
  action: '',
  targetType: '',
  outcome: '',
  from: '',
  to: '',
});

const EMPTY_PAGE = Object.freeze({
  content: [],
  page: 0,
  size: PAGE_SIZE,
  totalElements: 0,
  totalPages: 0,
  sort: 'occurredAt:desc,eventId:desc',
});

const ACTION_OPTIONS = [
  'LOGIN',
  'LOGOUT',
  'USER_CREATE',
  'USER_UPDATE',
  'USER_DISABLE',
  'USER_UNLOCK',
  'USER_ROLE_UPDATE',
  'USER_PASSWORD_RESET',
  'ROLE_CREATE',
  'ROLE_UPDATE',
  'ROLE_DELETE',
  'ROLE_PERMISSION_UPDATE',
  'ACCESS_DENIED',
];

const TARGET_TYPE_OPTIONS = [
  'AUTH_USER',
  'AUTH_ROLE',
  'AUTH_PERMISSION',
  'AUTH_SESSION',
  'SYSTEM',
];

const OUTCOME_OPTIONS = ['SUCCESS', 'DENIED', 'FAILURE'];

function toIso(value) {
  if (!value) return '';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '' : date.toISOString();
}

function applyFilters(draft) {
  return {
    actorUsername: String(draft.actorUsername || '').trim(),
    action: String(draft.action || '').trim(),
    targetType: String(draft.targetType || '').trim(),
    outcome: String(draft.outcome || '').trim(),
    from: toIso(draft.from),
    to: toIso(draft.to),
  };
}

function normalizePage(payload) {
  const content = Array.isArray(payload?.content) ? payload.content : [];
  const size = Number(payload?.size) > 0 ? Number(payload.size) : PAGE_SIZE;
  const totalElements = Number(payload?.totalElements) >= 0 ? Number(payload.totalElements) : content.length;
  const totalPages = Number(payload?.totalPages) >= 0
    ? Number(payload.totalPages)
    : Math.ceil(totalElements / size);
  return {
    ...EMPTY_PAGE,
    ...payload,
    content,
    page: Number(payload?.page) >= 0 ? Number(payload.page) : 0,
    size,
    totalElements,
    totalPages,
  };
}

function displayValue(value) {
  if (value === null || value === undefined || value === '') return '-';
  return String(value);
}

const SENSITIVE_DETAIL_KEY_NAMES = new Set([
  'password',
  'passwordhash',
  'temporarypassword',
  'oldpassword',
  'newpassword',
  'secret',
  'token',
  'csrftoken',
  'accesstoken',
  'refreshtoken',
  'ingesttoken',
  'authorization',
  'cookie',
  'session',
  'sessionid',
  'apikey',
  'clientsecret',
  'secretkey',
  'privatekey',
  'credential',
  'credentials',
  'passcode',
  'pin',
]);

function normalizeDetailKey(key) {
  return String(key).replace(/[\s_-]/g, '').toLowerCase();
}

function isSensitiveDetailKey(key) {
  const normalized = normalizeDetailKey(key);
  return SENSITIVE_DETAIL_KEY_NAMES.has(normalized)
    || normalized.includes('token')
    || normalized.includes('secret')
    || normalized.endsWith('password')
    || normalized.endsWith('passwordhash')
    || normalized.endsWith('sessionid');
}

function sanitizeAuditDetails(value, seen = new Set()) {
  if (Array.isArray(value)) {
    if (seen.has(value)) return '[Circular]';
    const nextSeen = new Set(seen);
    nextSeen.add(value);
    return value.map((item) => sanitizeAuditDetails(item, nextSeen));
  }
  if (value && typeof value === 'object') {
    if (seen.has(value)) return '[Circular]';
    const nextSeen = new Set(seen);
    nextSeen.add(value);
    return Object.entries(value).reduce((result, [key, item]) => {
      if (!isSensitiveDetailKey(key)) {
        result[key] = sanitizeAuditDetails(item, nextSeen);
      }
      return result;
    }, {});
  }
  return value;
}

function serializeDetails(details) {
  if (details === null || details === undefined) return '{}';
  try {
    const sanitized = sanitizeAuditDetails(details);
    const serialized = JSON.stringify(
      sanitized,
      (_key, value) => (typeof value === 'bigint' ? `${value}n` : value),
      2,
    );
    return serialized === undefined ? '[Unserializable details]' : serialized;
  } catch {
    return '[Unserializable details]';
  }
}

function FilterSelect({ id, label, value, options, onChange }) {
  return (
    <label className="security-audit-filter" htmlFor={id}>
      <span>{label}</span>
      <select id={id} value={value} onChange={onChange}>
        <option value="">{phrase("全部")}</option>
        {options.map((option) => <option key={option} value={option}>{option}</option>)}
      </select>
    </label>
  );
}

function SecurityAuditPage() {
  const { locale } = useI18n();
  const [draftFilters, setDraftFilters] = useState(EMPTY_FILTERS);
  const [filters, setFilters] = useState(EMPTY_FILTERS);
  const [page, setPage] = useState(0);
  const [result, setResult] = useState(EMPTY_PAGE);
  const [selectedEvent, setSelectedEvent] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const [retryToken, setRetryToken] = useState(0);

  // 钳制必须发生在**发请求之前**：结果集变小（别的会话在清审计、或筛选收紧）后，
  // 只把钳制值拿去做分页文案，请求仍在要一个越界的空页，页面就会显示「暂无记录」。
  // 上限取服务端回传的 totalPages 与本地按 totalElements 推算的页数里较大的一个。
  const totalPages = Math.max(result.totalPages, Math.ceil(result.totalElements / PAGE_SIZE));
  const currentPage = Math.min(page, Math.max(totalPages - 1, 0));

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(false);
    fetchSecurityAuditEvents({
      page: currentPage,
      size: PAGE_SIZE,
      ...filters,
    })
      .then((response) => {
        if (active) setResult(normalizePage(response));
      })
      .catch(() => {
        if (active) setError(true);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => { active = false; };
  }, [filters, currentPage, retryToken]);

  const setDraftValue = (key, value) => {
    setDraftFilters((current) => ({ ...current, [key]: value }));
  };

  const handleSubmit = (event) => {
    event.preventDefault();
    setPage(0);
    setFilters(applyFilters(draftFilters));
  };

  const handleRetry = () => setRetryToken((current) => current + 1);

  const columns = useMemo(() => [
    {
      title: phrase("发生时间"),
      dataIndex: 'occurredAt',
      key: 'occurredAt',
      render: (value) => formatBeijingTime(value),
    },
    { title: phrase("操作者"), dataIndex: 'actorUsername', key: 'actorUsername', render: displayValue },
    { title: phrase("动作"), dataIndex: 'action', key: 'action', render: displayValue },
    { title: phrase("目标类型"), dataIndex: 'targetType', key: 'targetType', render: displayValue },
    { title: phrase("目标 ID"), dataIndex: 'targetId', key: 'targetId', render: displayValue },
    {
      title: phrase("结果"),
      dataIndex: 'outcome',
      key: 'outcome',
      render: (value) => <Tag>{displayValue(value)}</Tag>,
    },
    { title: phrase("请求 ID"), dataIndex: 'requestId', key: 'requestId', render: displayValue },
    { title: phrase("客户端 IP"), dataIndex: 'clientIp', key: 'clientIp', render: displayValue },
    {
      title: phrase("详情"),
      key: 'details',
      render: (_, record) => (
        <Button
          type="link"
          size="small"
          aria-label={phrase("查看详情 {0}", [displayValue(record.eventId)])}
          onClick={() => setSelectedEvent(record)}
        >
          {phrase("查看")}
        </Button>
      ),
    },
  ], [locale]);

  return (
    <div className="security-audit-page">
      <Card
        title={phrase("安全审计")}
        extra={<span className="security-audit-readonly">{phrase("只读")}</span>}
      >
        <p className="security-audit-description">
          {phrase("查询用户、角色和认证相关的安全操作留痕。详情仅展示后端返回的结构化审计字段。")}
        </p>

        <form className="security-audit-filters" onSubmit={handleSubmit}>
          <label className="security-audit-filter" htmlFor="security-audit-actor">
            <span>{phrase("操作者")}</span>
            <Input
              id="security-audit-actor"
              value={draftFilters.actorUsername}
              onChange={(event) => setDraftValue('actorUsername', event.target.value)}
              placeholder={phrase("按用户名筛选")}
            />
          </label>
          <FilterSelect
            id="security-audit-action"
            label={phrase("动作")}
            value={draftFilters.action}
            options={ACTION_OPTIONS}
            onChange={(event) => setDraftValue('action', event.target.value)}
          />
          <FilterSelect
            id="security-audit-target-type"
            label={phrase("目标类型")}
            value={draftFilters.targetType}
            options={TARGET_TYPE_OPTIONS}
            onChange={(event) => setDraftValue('targetType', event.target.value)}
          />
          <FilterSelect
            id="security-audit-outcome"
            label={phrase("结果")}
            value={draftFilters.outcome}
            options={OUTCOME_OPTIONS}
            onChange={(event) => setDraftValue('outcome', event.target.value)}
          />
          <label className="security-audit-filter" htmlFor="security-audit-from">
            <span>{phrase("开始时间")}</span>
            <Input
              id="security-audit-from"
              type="datetime-local"
              value={draftFilters.from}
              onChange={(event) => setDraftValue('from', event.target.value)}
            />
          </label>
          <label className="security-audit-filter" htmlFor="security-audit-to">
            <span>{phrase("结束时间")}</span>
            <Input
              id="security-audit-to"
              type="datetime-local"
              value={draftFilters.to}
              onChange={(event) => setDraftValue('to', event.target.value)}
            />
          </label>
          <Button type="primary" htmlType="submit" aria-label={phrase("查询审计")}>{phrase("查询审计")}</Button>
        </form>

        {loading && <div className="security-audit-state" role="status">{phrase("正在加载审计记录…")}</div>}
        {!loading && error && (
          <Alert
            role="alert"
            type="error"
            showIcon
            message={phrase("安全审计记录加载失败")}
            description={phrase("查询服务暂时不可用，请重试。")}
            action={<Button size="small" onClick={handleRetry} aria-label={phrase("重试")}>{phrase("重试")}</Button>}
          />
        )}
        {!loading && !error && result.content.length === 0 && (
          <Empty description={phrase("暂无安全审计记录")} />
        )}
        {!loading && !error && result.content.length > 0 && (
          <>
            <div role="region" aria-label={phrase("安全审计记录表")} className="security-audit-table">
              <Table
                rowKey={(record) => record.eventId}
                dataSource={result.content}
                columns={columns}
                pagination={false}
                size="middle"
                locale={{ emptyText: <Empty description={phrase("暂无安全审计记录")} /> }}
              />
            </div>
            <nav className="security-audit-pagination" aria-label={phrase("审计分页")}>
              <span aria-live="polite">
                {phrase("第 {0} / {1} 页，共 {2} 条", [currentPage + 1, Math.max(totalPages, 1), result.totalElements])}
              </span>
              <Button
                aria-label={phrase("上一页")}
                disabled={currentPage <= 0}
                onClick={() => setPage(Math.max(currentPage - 1, 0))}
              >
                {phrase("上一页")}
              </Button>
              <Button
                aria-label={phrase("下一页")}
                disabled={totalPages <= 0 || currentPage >= totalPages - 1}
                onClick={() => setPage(currentPage + 1)}
              >
                {phrase("下一页")}
              </Button>
            </nav>
          </>
        )}
      </Card>

      <Modal
        open={Boolean(selectedEvent)}
        title={selectedEvent ? phrase("审计详情 · {0}", [displayValue(selectedEvent.eventId)]) : phrase("审计详情")}
        onCancel={() => setSelectedEvent(null)}
        footer={null}
        destroyOnHidden
      >
        {selectedEvent && (
          <div className="security-audit-detail">
            <dl>
              <div><dt>{phrase("事件 ID")}</dt><dd>{displayValue(selectedEvent.eventId)}</dd></div>
              <div><dt>{phrase("发生时间")}</dt><dd>{formatBeijingTime(selectedEvent.occurredAt)}</dd></div>
              <div><dt>{phrase("操作者")}</dt><dd>{displayValue(selectedEvent.actorUsername)}</dd></div>
              <div><dt>{phrase("动作")}</dt><dd>{displayValue(selectedEvent.action)}</dd></div>
              <div><dt>{phrase("目标类型")}</dt><dd>{displayValue(selectedEvent.targetType)}</dd></div>
              <div><dt>{phrase("目标 ID")}</dt><dd>{displayValue(selectedEvent.targetId)}</dd></div>
              <div><dt>{phrase("结果")}</dt><dd>{displayValue(selectedEvent.outcome)}</dd></div>
              <div><dt>{phrase("请求 ID")}</dt><dd>{displayValue(selectedEvent.requestId)}</dd></div>
              <div><dt>{phrase("客户端 IP")}</dt><dd>{displayValue(selectedEvent.clientIp)}</dd></div>
            </dl>
            <div className="security-audit-detail-label">{phrase("结构化详情")}</div>
            <pre>{serializeDetails(selectedEvent.details)}</pre>
          </div>
        )}
      </Modal>
    </div>
  );
}

export { applyFilters, normalizePage, sanitizeAuditDetails, serializeDetails, toIso };
export default SecurityAuditPage;
