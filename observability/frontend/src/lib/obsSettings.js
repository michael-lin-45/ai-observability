/** 观测台全局「用户数据脱敏」开关（默认关）。与 include-prompt 采集开关解耦。 */

let redactUserData = false;

export function getObsRedactUserData() {
  return redactUserData;
}

export function setObsRedactUserData(value) {
  redactUserData = !!value;
  if (typeof window !== 'undefined' && typeof window.dispatchEvent === 'function') {
    window.dispatchEvent(new Event('obs-redact-changed'));
  }
}
