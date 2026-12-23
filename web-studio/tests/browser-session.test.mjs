import assert from 'node:assert/strict'
import { once } from 'node:events'
import { createServer } from 'node:http'
import test from 'node:test'
import { BrowserSession } from '../browser-session.mjs'

test('关闭页面或退出 Chromium 后按需恢复，保持网站限制且不重复点击', async t => {
  process.env.BABATA_HEADLESS = 'true'
  const visits = []
  const site = createServer((req, res) => {
    visits.push(req.url)
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' })
    res.end(`<input aria-label="内容"><button onclick="fetch('/clicked')">提交</button>`)
  })
  site.listen(0, '127.0.0.1')
  await once(site, 'listening')
  const origin = 'http://127.0.0.1:' + site.address().port
  const blocked = createServer((req, res) => {
    visits.push('/unexpected')
    res.end('blocked')
  })
  blocked.listen(0, '127.0.0.1')
  await once(blocked, 'listening')
  const session = new BrowserSession(url => new URL(url).origin === origin, true)
  t.after(async () => {
    await session.close()
    site.close()
    blocked.close()
  })
  const pageFor = navigate => session.pageFor(navigate, Date.now() + 10000)
  await session.open()
  const original = await pageFor(true)
  await original.goto(origin + '/first')
  await original.getByRole('textbox').fill('临时内容')
  await Promise.all([
    original.waitForResponse(origin + '/clicked'),
    original.getByRole('button').click(),
  ])
  await original.close()
  const restored = await pageFor(false)
  assert.equal(restored.url(), origin + '/first')
  assert.match(await restored.locator('body').ariaSnapshot(), /提交/)
  assert.equal(await restored.getByRole('textbox').inputValue(), '')
  await restored.getByRole('textbox').fill('新内容')
  assert.equal(await pageFor(false), restored)
  assert.equal(await restored.getByRole('textbox').inputValue(), '新内容')
  const deniedUrl = 'http://127.0.0.1:' + blocked.address().port
  const reached = await restored.evaluate(url =>
    fetch(url, { mode: 'no-cors' }).then(() => true, () => false), deniedUrl)
  assert.equal(reached, false)

  // 直接导航不应额外加载旧页面。完整退出浏览器后，下一次读取也要能恢复新地址。
  await session.browser.close()
  const next = await pageFor(true)
  assert.equal(next.url(), 'about:blank')
  await next.goto(origin + '/next')
  await session.browser.close()
  assert.equal((await pageFor(false)).url(), origin + '/next')
  assert.deepEqual(visits.filter(url => url !== '/favicon.ico'), [
    '/first', '/clicked', '/first', '/next', '/next',
  ])
})
