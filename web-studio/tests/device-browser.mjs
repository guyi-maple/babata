import { test } from 'node:test'
import assert from 'node:assert/strict'
import { execute } from '../device-browser.mjs'
import { tmpdir } from 'node:os'
import { readFile } from 'node:fs/promises'
process.env.BABATA_HEADLESS = 'true'
process.env.BABATA_MOCK_DIR = tmpdir()
const { payload } = JSON.parse(
  await readFile(new URL('../../docs/device/command.json', import.meta.url), 'utf8'),
)
const scan = async (scenario, receive, options) =>
  execute(
    { ...payload, deadline: new Date(Date.now() + 60000).toISOString(), input: { scenario } },
    receive,
    options,
  )

test('模拟站点限流后读取跨页重复数据', async () => {
  const start = Date.now()
  let result
  await scan('limit', (value) => {
    result = value
  })
  assert.ok(Date.now() - start >= 1000)
  assert.equal(result.records.length, 4)
  assert.equal(result.messages.length, 3)
})

test('越域链接在发出请求前被拒绝', async () => {
  let result
  await scan('injection', (value) => {
    result = value
  })
  assert.equal(result.status, 'FAILED')
  assert.equal(result.receipt, 'BLOCKED_ORIGIN')
})

test('本机确认之前不自动继续，模拟用户点击后恢复', async () => {
  const events = []
  await scan(
    'takeover',
    async (value, page) => {
      events.push(value.type)
      if (value.type === 'TAKEOVER') {
        assert.equal(page.url(), 'https://recruitment.invalid/confirm')
        await page.getByRole('button', { name: '完成模拟登录' }).click()
      }
    },
    { simulateTakeover: true },
  )
  assert.deepEqual(events, ['TAKEOVER', 'RESULT'])
})

test('无图形会话时自动使用无头浏览器，接管任务立即停止', async (t) => {
  if (process.platform !== 'linux') return t.skip()
  const saved = { ...process.env }
  try {
    delete process.env.DISPLAY
    delete process.env.WAYLAND_DISPLAY
    process.env.BABATA_HEADLESS = 'false'
    const results = []
    await scan('normal', (msg) => results.push(msg.status))
    await scan('takeover', (msg) => results.push(msg.status))
    assert.deepEqual(results, ['SUCCEEDED', 'FAILED'])
  } finally {
    Object.assign(process.env, saved)
  }
})
