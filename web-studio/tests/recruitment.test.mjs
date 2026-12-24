import test from 'node:test'
import assert from 'node:assert/strict'
import { chromium } from '@playwright/test'
import { readFile } from 'node:fs/promises'

// 恢复 P3 的隔离路由，页面与服务端使用同一组合成数据。
test('合成站跨页重复、消息重放与模拟发送目标均留在本机', async () => {
  const pages = JSON.parse(await readFile(new URL('../../task/src/main/resources/recruitment-demo.json', import.meta.url)))
  const origin = 'https://recruitment.invalid'
  const browser = await chromium.launch({ executablePath: process.env.STUDIO_CHROMIUM || undefined })
  try {
    const context = await browser.newContext({ serviceWorkers: 'block' })
    await context.route('**/*', route => {
      const url = new URL(route.request().url())
      if (url.origin !== origin || url.search) return route.abort()
      if (url.pathname === '/send') return route.fulfill({contentType:'text/html; charset=utf-8',
        body:'<h2>模拟招聘 · demo</h2><textarea></textarea><button>模拟发送</button>'})
      const rows = pages[url.pathname]
      if (!rows) return route.abort()
      const content = rows.map(r => `<article id="${r.id}" data-thread="${r.thread}">${r.body}</article>`).join('')
      return route.fulfill({contentType:'text/html; charset=utf-8',
        body: content + (url.pathname === '/jobs' ? '<a href="/page2">下一页</a>' : '')})
    })
    const page = await context.newPage()
    const snapshot = () => page.locator('article').evaluateAll(nodes =>
      nodes.map(el => ({id:el.id, thread:el.dataset.thread, body:el.textContent})))
    await page.goto(origin + '/jobs')
    const jobs = await snapshot()
    await page.getByRole('link', {name:'下一页'}).click()
    assert.equal(page.url(), origin + '/page2')
    jobs.push(...await snapshot())
    assert.equal(jobs.length, 6)
    assert.equal(new Set(jobs.map(r => r.id)).size, 5)
    await page.goto(origin + '/messages')
    const messages = await snapshot()
    assert.deepEqual(messages[0], messages[1])
    await page.goto(origin + '/send')
    await page.getByRole('textbox').fill('合成站草稿')
    await page.getByRole('button', {name:'模拟发送'}).click()
    assert.equal(page.url(), origin + '/send')
    await assert.rejects(page.goto('https://outside.invalid/'))
  } finally {
    await browser.close()
  }
})
