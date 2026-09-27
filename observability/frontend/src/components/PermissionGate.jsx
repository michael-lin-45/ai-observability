import React from 'react';
import Tooltip from 'antd/es/tooltip';

/**
 * PermissionGate — 无权写操作的呈现层（设计 42 §8「写按钮使用相应 WRITE/PUBLISH 权限」、
 * 设计 41 §7.4「不渲染或禁用并说明原因」）。
 *
 * 口径是**禁用而不是隐藏**：操作员要能看到控件在场、并知道为什么点不动。
 * 有权限时不注入任何禁用属性（给了 `title` 就只保留原有的悬浮提示）；无权限时才注入
 * `disabled` / `aria-disabled` 并挂统一文案的 Tooltip。
 *
 * ★ 为什么要包一层 span 并给控件 `pointerEvents: 'none'`：浏览器不会在 disabled
 * 控件上派发鼠标事件，Tooltip 直接挂在控件上就永远弹不出来（禁用原因等于没写）。
 * 悬停由外层 span 承接，控件本身对指针事件透明。
 */
export function permissionDeniedText(code) {
  return `无权限：需要 ${code}`;
}

export default function PermissionGate({ allowed, code, title, children, style }) {
  if (allowed) {
    return title ? <Tooltip title={title}>{children}</Tooltip> : children;
  }
  if (!React.isValidElement(children)) return children;
  return (
    <Tooltip title={permissionDeniedText(code)}>
      <span
        className="permission-gate"
        style={{ display: 'inline-block', cursor: 'not-allowed', ...style }}
      >
        {React.cloneElement(children, {
          disabled: true,
          'aria-disabled': true,
          style: { ...children.props.style, pointerEvents: 'none' },
        })}
      </span>
    </Tooltip>
  );
}
