import React, { useEffect, useRef } from 'react';
import { phrase } from '../../i18n/phrases';

/** Lightweight local boundary; failed detail chunks must not replace the authorized Trace list. */
export default class TraceDrawerLoadBoundary extends React.Component {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }
  render() {
    return this.state.failed
      ? <TraceDrawerFallback visible={this.props.visible} onClose={this.props.onClose} failed />
      : this.props.children;
  }
}

export function TraceDrawerFallback({ visible, onClose, failed = false }) {
  const close = useRef(null);
  useEffect(() => {
    if (!visible) return undefined;
    close.current?.focus();
    const escape = event => { if (event.key === 'Escape') { event.preventDefault(); onClose(); } };
    window.addEventListener('keydown', escape);
    return () => window.removeEventListener('keydown', escape);
  }, [visible, onClose]);
  if (!visible) return null;
  const title = failed ? phrase('链路详情加载失败') : phrase('链路详情加载中');
  return <div role="dialog" aria-modal="true" aria-label={title}
    style={{ position: 'fixed', inset: 0, zIndex: 2000, background: '#fff', padding: 24 }}
    onKeyDown={event => {
      if (event.key !== 'Tab') return;
      const buttons = event.currentTarget.querySelectorAll('button');
      const first = buttons[0], last = buttons[buttons.length - 1];
      if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus(); }
      else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus(); }
    }}>
    <h2>{title}</h2>
    <p role={failed ? 'alert' : 'status'}>{failed ? phrase('详情资源暂不可用，列表和已有查询结果仍保留。请关闭详情或重新加载页面。') : phrase('正在加载链路详情…')}</p>
    <button ref={close} type="button" onClick={onClose}>{phrase('关闭')}</button>
    {failed && <button type="button" onClick={() => window.location.reload()} style={{ marginLeft: 12 }}>{phrase('重新加载页面')}</button>}
  </div>;
}
