import test from 'node:test'
import assert from 'node:assert/strict'
import { emptyCapabilityMessage } from '../src/deviceState.ts'

test('区分在线空能力、已离线和从未连接的设备', () => {
  const seen = '2026-12-24T09:00:00Z'
  assert.match(emptyCapabilityMessage('ONLINE', seen), /已连接，当前没有/)
  assert.match(emptyCapabilityMessage('OFFLINE', seen), /已离线/)
  assert.match(emptyCapabilityMessage('OFFLINE', ''), /首次连接/)
})
