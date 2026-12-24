import test from 'node:test'
import assert from 'node:assert/strict'
import { attachmentPath, expired, inputs, parseInput, safeLink, structured } from '../src/delivery.ts'

test('字段保留类型、必填项及枚举，忽略展示指令', () => {
  const schema = {
    type: 'object',
    properties: {
      n: { type: 'integer' },
      visible: { type: 'boolean' },
      flags: { type: 'array' },
      name: { type: 'string', enum: ['a'] },
    },
    required: ['n'],
  }
  assert.deepEqual(
    { ...parseInput(schema, { n: '0', visible: 'false', flags: '[2]', name: 'a', risk: 'none' }) },
    { n: 0, visible: false, flags: [2], name: 'a' },
  )
  for (const n of ['', '1.5', '1e999', 'true']) assert.throws(() => parseInput(schema, { n }))
  assert.throws(() => parseInput(schema, { n: '1', name: 'b' }))
  assert.equal(inputs(JSON.parse('{"type":"object","properties":{"__proto__":{"type":"string"}}}')), undefined)
  assert.equal(inputs({ type: 'object', properties: { x: { type: 'script' } } }), undefined)
})
test('不可信链接、下载路径、未知格式和失效时间均安全回退', () => {
  for (const v of [
    'javascript:alert(1)',
    'data:text/html,bad',
    '//example.org',
    'https://me@example.org',
    'https://a\\b',
    'file:///tmp/x',
  ])
    assert.equal(safeLink(v), undefined)
  assert.equal(safeLink('https://example.org/x'), 'https://example.org/x')
  assert.equal(attachmentPath('12', 'asset'), 'steps/12/attachments/asset')
  assert.equal(attachmentPath('../12', 'asset'), undefined)
  assert.equal(attachmentPath('12', '../../me'), undefined)
  assert.equal(structured('{broken'), '{broken')
  assert.equal(expired('bad'), true)
  assert.equal(expired(new Date(100).toISOString(), 100), true)
})
