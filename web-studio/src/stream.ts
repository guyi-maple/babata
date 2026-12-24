import { EventSourceParserStream } from 'eventsource-parser/stream'
export type Usage = { promptTokens: number; completionTokens: number; totalTokens: number }
export type Run = { runId: string; sequence: number; type: string; payload: string; usage?: Usage }

// 仅展示已知终态的说明，不把上游错误正文或凭据回显到界面。
export function runFailureMessage(code: string) {
  switch (code) {
    case 'TOOLS_UNSUPPORTED':
      return '当前模型不支持工具调用，请切换到支持工具的模型。'
    case 'UNKNOWN_EFFECT':
      return '执行结果未知，请先核对目标系统的操作记录，避免重复执行。'
    case 'ACP_FAILED':
      return '本地 ACP 工具执行失败，请检查本机工具配置和授权。'
    case 'AGENT_UNAVAILABLE':
      return '智能体未能启动，请检查此会话绑定的智能体版本和模型是否可用。'
    case 'DEADLINE_EXCEEDED':
      return '本次运行超时。若调用了设备，请先确认操作结果再重试。'
    case 'STREAM_FAILED':
    case 'SLOW_CONSUMER':
    case 'INTERRUPTED':
      return '运行已中断，请刷新会话查看结果。'
    default:
      return '智能体执行失败，请查看运行日志。'
  }
}

export async function readRun(body: ReadableStream<Uint8Array<ArrayBuffer>>, onEvent: (event: Run) => void) {
  const reader = body
    .pipeThrough(new TextDecoderStream())
    .pipeThrough(new EventSourceParserStream())
    .getReader()
  let last: Run | undefined
  try {
    for (;;) {
      const { value, done } = await reader.read()
      if (done) throw new Error('连接已中断，请检查历史消息后重试')
      const e: Run = JSON.parse(value.data)
      const terminal = ['run.completed', 'run.cancelled', 'run.failed', 'run.interrupted'].includes(e.type)
      if (
        !e.runId ||
        value.event !== e.type ||
        String(e.sequence) !== value.id ||
        (last
          ? last.runId !== e.runId || last.sequence + 1 !== e.sequence
          : !terminal && (e.sequence !== 1 || e.type !== 'run.started'))
      ) {
        throw new Error('事件顺序异常，请刷新会话')
      }
      last = e
      onEvent(e)
      if (terminal) return e
    }
  } finally {
    await reader.cancel().catch(() => {})
  }
}
