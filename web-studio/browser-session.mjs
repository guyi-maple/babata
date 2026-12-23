import { chromium } from '@playwright/test'

export class BrowserError extends Error {}

// 每条设备连接独享一个浏览器。只在收到下一条命令时恢复被关闭的窗口。
export class BrowserSession {
  constructor(allowed, restricted) {
    this.allowed = allowed
    this.restricted = restricted
  }

  async close() {
    this.page = undefined
    await this.browser?.close().catch(() => {})
  }

  async open() {
    await this.close()
    const browser = await chromium.launch({ headless: process.env.BABATA_HEADLESS === 'true' })
    this.browser = browser
    try {
      const context = await browser.newContext({ serviceWorkers: 'block', acceptDownloads: false })
      await context.route('**/*', route => this.allowed(route.request().url()) ? route.continue() : route.abort())
      await context.routeWebSocket('**/*', socket => socket.close())
      const page = await context.newPage()
      context.on('page', popup => popup.close().catch(() => {}))
      page.setDefaultTimeout(8000)

      // Playwright 的路由只拦截重定向链的首个请求，额外逐跳核对 Chromium 发出的请求。
      if (this.restricted) {
        const session = await context.newCDPSession(page)
        session.on('Fetch.requestPaused', ({ requestId, request }) => {
          const action = this.allowed(request.url)
            ? session.send('Fetch.continueRequest', { requestId })
            : session.send('Fetch.failRequest', { requestId, errorReason: 'BlockedByClient' })
          action.catch(() => page.close().catch(() => {}))
        })
        await session.send('Fetch.enable')
      }

      // 回调只处理本代页面，不让旧窗口的延迟事件影响新窗口。
      this.page = page
      page.on('crash', () => {
        if (this.page === page) this.page = undefined
      })
      page.on('framenavigated', frame => {
        if (this.page === page && frame === page.mainFrame() && this.allowed(frame.url())) {
          this.lastUrl = frame.url()
        }
      })
    } catch (error) {
      await this.close()
      throw error
    }
  }

  async pageFor(navigate, deadline) {
    if (this.browser?.isConnected() && this.page && !this.page.isClosed()) return this.page
    await this.open()
    const page = this.page
    // 导航直接前往用户指定的地址。其他操作仅恢复网址，不回放表单、点击或输入。
    if (!navigate && this.lastUrl && this.allowed(this.lastUrl)) {
      const remaining = deadline - Date.now()
      if (remaining <= 0) throw new BrowserError('DEADLINE_EXCEEDED')
      await page.goto(this.lastUrl, { waitUntil: 'domcontentloaded', timeout: Math.min(8000, remaining) })
    }
    return page
  }
}
