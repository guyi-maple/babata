import { EventSourceParserStream } from 'eventsource-parser/stream'
export type Usage = { promptTokens: number; completionTokens: number; totalTokens: number }
export type Run = { runId: string; sequence: number; type: string; payload: string; usage?: Usage }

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
      const terminal = ['run.completed', 'run.cancelled', 'run.failed'].includes(e.type)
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
