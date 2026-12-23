import test from 'node:test'
import assert from 'node:assert/strict'
import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import Markdown from 'react-markdown'
import { markdownOptions, prepareMarkdown } from '../src/markdown.ts'

const render = (text: string) =>
  renderToStaticMarkup(createElement(Markdown, markdownOptions, prepareMarkdown(text)))

const rows = [
  '| 操作 | 结果 |',
  '|:---|---:|',
  '| 点击「换一换」 | ❌ BROWSER_OPERATION_FAILED |',
  '| 读取 **页面** | ✅ 成功 |',
]

test('流式追加、完整回复和压成一行的历史表格均可解析', () => {
  const text = rows.join('\n')
  const html = render(text)
  assert.match(html, /<table>/)
  assert.equal(html.match(/<tr>/g)?.length, 3)
  assert.match(html, /text-align:right/)
  assert.match(html, /<strong>页面<\/strong>/)
  assert.equal(render(rows.join(' ')), html)
  assert.match(render('实际发生的操作\n' + text + '\n\n说明'), /<table>/)
  assert.match(render(rows.slice(0, 3).join('\r\n') + '\r\n| 读'), /<tbody>/)
  assert.match(render(text + '\n| a\\|b | c |'), /a\|b/)
})

test('不改写代码示例、普通竖线文本、空单元格或列数不符的内容', () => {
  for (const sample of [
    '~~~md\n' + rows.join(' ') + '\n~~~',
    '```markdown\n' + rows.join(' ') + '\n```',
    '    ' + rows.join(' '),
    '| 条件 | | 说明 | | 文本 |',
    '| A | B |\n|---|---|\n| | |',
    '| A | B | |---|---| | 只有一列 |',
  ]) assert.equal(prepareMarkdown(sample), sample)
  assert.doesNotMatch(render('~~~\n' + rows.join(' ') + '\n~~~'), /<table>/)
})

test('支持常用 Markdown 和 GFM 扩展，保留 HTML 与链接过滤', () => {
  const html = render('# 标题\n\n> 引用\n\n- [x] 完成\n- [ ] 待办\n\n~~旧~~ `代码` https://example.org\n\n<script>bad()</script>\n\n[危险](javascript:bad)')
  for (const tag of ['h1', 'blockquote', 'del', 'code']) assert.ok(html.includes('<' + tag + '>'))
  assert.match(html, /type="checkbox"/)
  assert.match(html, /href="https:\/\/example.org/)
  assert.doesNotMatch(html, /<script|javascript:/)
})

test('行内和独立公式支持美元符号和 LaTeX 定界符，代码保持原样', () => {
  const html = render('行内 $x^2$ 和 \\(a+b\\)\n\n$$\\frac{a}{b}$$\n\n\\[\n\\sqrt{x}\n\\]')
  assert.equal(html.match(/class="katex"/g)?.length, 4)
  assert.equal(html.match(/class="katex-display"/g)?.length, 2)
  assert.match(html, /<mfrac>/)
  assert.match(html, /<msqrt>/)
  const literal = '`\\(x\\)`\n\n~~~tex\n\\[x\\]\n$$a$$\n~~~'
  assert.equal(prepareMarkdown(literal), literal)
  assert.doesNotMatch(render(literal), /class="katex"/)
  assert.doesNotMatch(render('$\\includegraphics{https://example.org/test.png}$'), /<img/)
  assert.doesNotThrow(() => render('$$\n\\frac{1}{'))
})

test('代码块按语言高亮，Mermaid 和未知语言保留纯文本源码', () => {
  assert.match(render('~~~ts\nconst answer: number = 42\n~~~'), /hljs-keyword">const/)
  assert.match(render('~~~python\ndef add(x, y):\n    return x + y\n~~~'), /hljs-keyword">def/)
  assert.match(render('~~~mermaid\ngraph LR\nA-->B\n~~~'), /class="language-mermaid">graph LR\nA--&gt;B/)
  assert.match(render('~~~custom\n<example>\n~~~'), /&lt;example&gt;/)
})
