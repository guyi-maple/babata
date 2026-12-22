import test from 'node:test'
import assert from 'node:assert/strict'
import { readUpdates, terminal } from '../src/taskState.ts'

function updates(...events: [number, string, boolean?][]) {
  const data = events.map(([sequence, state, snapshot = false]) =>
    'id: ' + sequence + '\nevent: ' + (snapshot ? 'snapshot' : 'state') + '\ndata: ' +
    JSON.stringify({sequence, state, snapshot}) + '\n\n').join('')
  return new ReadableStream<Uint8Array<ArrayBuffer>>({
    start(controller) {
      for (const byte of new TextEncoder().encode(data)) controller.enqueue(Uint8Array.of(byte))
      controller.close()
    },
  })
}

test('运行事件断线后跳过重复序号，终态只处理一次', async () => {
  const seen: number[] = []
  await readUpdates(updates([3,'RUNNING'],[4,'WAITING_EVENT'],[5,'CANCELLED'],[6,'SUCCEEDED']), 3,
    e => seen.push(e.sequence))
  assert.deepEqual(seen,[4,5])
  assert.equal(terminal('CANCEL_REQUESTED'),false)
})

test('历史已清理时从快照继续，普通事件不可跳号', async () => {
  const seen: number[] = []
  await readUpdates(updates([10,'QUEUED',true],[11,'RUNNING']),1,e=>seen.push(e.sequence))
  assert.deepEqual(seen,[10,11])
  await assert.rejects(readUpdates(updates([13,'SUCCEEDED']),11,()=>{}), /缺失/)
})
