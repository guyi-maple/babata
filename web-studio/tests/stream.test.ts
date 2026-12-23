import test from 'node:test'
import assert from 'node:assert/strict'
import { readRun, runFailureMessage } from '../src/stream.ts'
function event(sequence: number, type: string, runId = 'one') {
  return `id: ${sequence}\r\nevent: ${type}\r\ndata: ${JSON.stringify({ sequence, type, runId, payload: '天气☀️' })}\r\n\r\n`
}
function bytes(text: string) {
  return new ReadableStream<Uint8Array<ArrayBuffer>>({
    start(controller) {
      for (const b of new TextEncoder().encode(text)) controller.enqueue(Uint8Array.of(b))
      controller.close()
    },
  })
}
const start = event(1, 'run.started')
test('中文、注释与 CRLF 跨分块，终态后停止读取', async () => {
  const seen: string[] = []
  const end = await readRun(
    bytes(': ping\r\n\r\n' + start + event(2, 'message.delta') + event(3, 'run.completed') + start),
    (e) => seen.push(e.payload),
  )
  assert.equal(end.sequence, 3)
  assert.deepEqual(seen, Array(3).fill('天气☀️'))
})
test('同键重试可只收到终态', async () => {
  for (const type of ['run.failed', 'run.completed', 'run.cancelled']) {
    const end = await readRun(bytes(event(7, type)), () => {})
    assert.equal(end.type, type)
  }
})
test('拒绝跳序、跨运行和意外断流', async () => {
  for (const tail of [event(3, 'run.completed'), event(2, 'run.failed', 'two'), start]) {
    await assert.rejects(
      readRun(bytes(start + tail), () => {}),
      /顺序异常/,
    )
  }
  await assert.rejects(
    readRun(bytes(start), () => {}),
    /连接已中断/,
  )
})

test('区分启动失败和超时，未知原因不回显上游内容', () => {
  assert.match(runFailureMessage('AGENT_UNAVAILABLE'), /未能启动/)
  assert.match(runFailureMessage('DEADLINE_EXCEEDED'), /超时/)
  assert.doesNotMatch(runFailureMessage('private-error'), /private-error/)
})
