// 启动时固定本次生效的站点源。每个会话独立创建无登录态的浏览器。
import { BrowserError, BrowserSession } from './browser-session.mjs'
import { createInterface } from 'node:readline'

const rules = JSON.parse(process.argv[2] || '[]')
const origins = new Set()
const patterns = []
for (const rule of rules) {
  if (rule.startsWith('re:') || rule.startsWith('^')) {
    // 使用 V8 线性正则引擎，避免页面构造的长域名使匹配陷入反复回溯。
    const source = rule.startsWith('re:') ? rule.slice(3) : rule
    patterns.push(new RegExp('^(?:' + source + ')$', 'l'))
  } else {
    origins.add(new URL(rule).origin)
  }
}
const allowed = value => {
  const url = new URL(value)
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) return false
  return !rules.length || origins.has(url.origin) || patterns.some(pattern => pattern.test(url.origin))
}
const session = new BrowserSession(allowed, rules.length > 0)

async function clickByName(page, name) {
  if (typeof name !== 'string' || !name.trim()) throw new BrowserError('CLICK_TARGET_NOT_FOUND')
  const options = { name, exact: true }
  const controls = page.getByRole('button', options).or(page.getByRole('link', options)).filter({ visible: true })
  // 页面可能通过事件委托处理 span/div 上的点击。只用文本定位，不把模型输入当作选择器。
  const text = page.getByText(name, { exact: true }).filter({ visible: true })
  const title = page.getByTitle(name, { exact: true }).filter({ visible: true })
  try {
    await controls.or(text).or(title).first().waitFor({ state: 'visible' })
  } catch (error) {
    if (error.name === 'TimeoutError') throw new BrowserError('CLICK_TARGET_NOT_FOUND')
    throw error
  }
  // 只在尚未尝试点击时降级，避免第一次点击生效后因导航超时再次触发。
  for (const target of [controls, text, title]) {
    const count = await target.count()
    if (!count) continue
    if (count > 1) throw new BrowserError('CLICK_TARGET_AMBIGUOUS')
    await target.click()
    return
  }
  throw new BrowserError('CLICK_TARGET_NOT_FOUND')
}

async function fillByName(page, name, text) {
  if (typeof name !== 'string' || !name.trim()) throw new BrowserError('INPUT_TARGET_NOT_FOUND')
  const options = { name, exact: true }
  // 带联想提示的搜索框常声明为 combobox，排除只供选择的下拉菜单。
  const combo = page.getByRole('combobox', options).and(page.locator('input, textarea, [contenteditable]'))
  const target = page.getByRole('textbox', options)
    .or(page.getByRole('searchbox', options))
    .or(combo)
    .filter({ visible: true })
  try {
    await target.first().waitFor({ state: 'visible' })
  } catch (error) {
    if (error.name === 'TimeoutError') throw new BrowserError('INPUT_TARGET_NOT_FOUND')
    throw error
  }
  // 跨角色检查重名，实际填写时仍由 Playwright 严格匹配唯一目标。
  if (await target.count() > 1) throw new BrowserError('INPUT_TARGET_AMBIGUOUS')
  await target.fill(text)
}

async function execute({ capability, input, deadline }) {
  const end = Date.parse(deadline)
  if (!(end > Date.now())) throw new BrowserError('DEADLINE_EXCEEDED')
  const navigate = capability === 'browser.navigate@1'
  if (navigate && !allowed(input.url)) throw new BrowserError('ORIGIN_NOT_ALLOWED')
  const page = await session.pageFor(navigate, end)
  if (Date.now() >= end) throw new BrowserError('DEADLINE_EXCEEDED')
  if (navigate) {
    await page.goto(input.url, { waitUntil: 'domcontentloaded' })
  } else {
    if (page.url() === 'about:blank') throw new BrowserError('NAVIGATION_REQUIRED')
    if (!allowed(page.url())) throw new BrowserError('ORIGIN_NOT_ALLOWED')
    switch (capability) {
      case 'browser.tree@1': {
        const tree = await page.locator('body').ariaSnapshot()
        return { tree: tree.slice(0, 8000), truncated: tree.length > 8000 }
      }
      case 'browser.click@1':
        await clickByName(page, input.name)
        break
      case 'browser.input@1':
        await fillByName(page, input.name, input.text)
        break
      default: throw Error()
    }
  }
  if (!allowed(page.url())) throw Error()
  return { url: page.url().slice(0, 2048) }
}

await session.open()
if (process.argv[3] !== '--check-browser') console.log(true)
try {
  for await (const line of createInterface({ input: process.stdin })) {
    try {
      console.log(JSON.stringify({ status: 'SUCCEEDED', output: await execute(JSON.parse(line)) }))
    } catch (error) {
      const reason = error instanceof BrowserError ? error.message : 'BROWSER_OPERATION_FAILED'
      console.log(JSON.stringify({ status: 'FAILED', output: { error: reason } }))
    }
  }
} finally {
  await session.close()
}
