import { EventSourceParserStream } from 'eventsource-parser/stream'

export const terminal = (state?: string) => ['FAILED', 'SUCCEEDED', 'CANCELLED'].includes(state || '')
export const labels: Record<string, string> = {
  REVIEW: '待人工复核', DEVICE: '等待设备', SENT: '已投递', ACKED: '设备已接收', TAKEOVER: '请在电脑上接管', UNKNOWN_EFFECT: '等待核对回执',
  UNCONFIRMED: '结果未确认', DRAFT: '草稿', SKIPPED: '已跳过', ONLINE: '在线', OFFLINE: '离线', REVOKED: '已撤销',
  ACTIVE: '已启用', PAUSED: '已暂停', QUEUED: '排队中', RUNNING: '运行中', FAILED: '失败',
  SUCCEEDED: '已完成', WAITING_USER: '等待审批', WAITING_EVENT: '等待事件', RETRY_WAIT: '等待重试',
  CANCEL_REQUESTED: '取消中', CANCELLED: '已取消', BLOCKED: '等待前序步骤', NOT_SELECTED: '未选分支',
  PENDING: '待审批', APPROVED: '已批准', REJECTED: '已拒绝', CONFIRMED: '已确认', DENIED: '授权失效',
  EXPIRED: '已过期', ACCEPTED: '已受理', RECONCILE: '等待对账', SUBSCRIBED: '已订阅事件',
  BUDGET_EXHAUSTED: 'Token 预算不足', DEADLINE_EXCEEDED: '超过截止时间', PLAN_STOPPED: '计划已停止',
  APPROVAL_REQUIRED: '需要审批', NETWORK: '网络异常', TIMEOUT: '请求超时', THROTTLED: '请求受限',
  AGENT: 'Agent', TOOL: '工具', APPROVAL: '审批', WAIT_EVENT: '等待事件', CONDITION: '条件',
  PARALLEL: '并行', JOIN: '汇合', AGENT_FAILED: 'Agent 执行失败', EXECUTION_FAILED: '执行失败',
}
export type Update = { sequence: number; state: string; snapshot: boolean }

// SSE 只用来通知重新取数。服务器快照可以重置已过期的游标。
export async function readUpdates(body: ReadableStream<Uint8Array<ArrayBuffer>>, after: number, emit: (e: Update) => void) {
  const reader = body.pipeThrough(new TextDecoderStream()).pipeThrough(new EventSourceParserStream()).getReader()
  try {
    for (;;) {
      const { value, done } = await reader.read()
      if (done) return
      const e: Update = JSON.parse(value.data)
      if (!Number.isSafeInteger(e.sequence) || e.sequence < 0 || value.id !== String(e.sequence) ||
          typeof e.state !== 'string' || typeof e.snapshot !== 'boolean' ||
          value.event !== (e.snapshot ? 'snapshot' : 'state')) throw Error('无效运行事件')
      if (!e.snapshot && e.sequence <= after) continue
      if (!e.snapshot && e.sequence !== after + 1) throw Error('运行事件缺失')
      after = e.sequence
      emit(e)
      if (terminal(e.state)) return
    }
  } finally {
    await reader.cancel().catch(() => {})
  }
}
