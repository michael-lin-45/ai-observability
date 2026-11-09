/**
 * M16 / M17 的页面面用例骨架。
 *
 * 维护/恢复相关页面与过程到期清理视图尚未实现（无 SUT），因此这里只用 it.todo 登记用例，
 * 不写“永远通过”的空断言，也不冒充 PASS。实现落地后必须把 todo 改为真实断言，
 * 并按下述判据保留分层：M16 页面只读/拒绝/跳转与 404 语义、M17 秘密 canary 在页面为 0。
 */
import { describe, it } from 'vitest';

describe('M16 页面面（NOT_RUN：维护/恢复 UI 未实现）', () => {
  it.todo('M16-P1 页面只读查询恢复副本时显示普通事实，不出现到期过程正文');
  it.todo('M16-P2 now >= expires_at 的过程在页面上呈现为不可读（不是“已删除”）');
  it.todo('M16-P3 不接受路径穿越/符号链接/膨胀 zip 的恢复副本路径');
  it.todo('M16-P4 拒绝/失败/404 分支文案可读且不泄露服务端路径与凭据');
});

describe('M17 页面面（NOT_RUN：canary 页面判据无 SUT）', () => {
  it.todo('M17-P1 页面渲染数据中 PROC_PRIVATE_REASONING_CANARY_V1 出现次数为 0');
  it.todo('M17-P2 同一 canary 检测器先在故意注入的页面夹具上判红（正控）');
  it.todo('M17-P3 公开 marker 的逻辑移除不得表述为磁盘擦除');
});
