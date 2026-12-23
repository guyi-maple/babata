import type { Options } from 'react-markdown'
import remarkGfm from 'remark-gfm'
import remarkMath from 'remark-math'
import rehypeKatex from 'rehype-katex'
import rehypeHighlight from 'rehype-highlight'

// 共用已注册的语言，避免每个流式片段都重新构建高亮器。
const highlight = rehypeHighlight({
  detect: true,
  subset: ['javascript', 'typescript', 'python', 'java', 'go', 'json', 'bash', 'sql', 'xml', 'css'],
  plainText: ['mermaid', 'text', 'plaintext', 'txt'],
})

export const markdownOptions: Options = {
  remarkPlugins: [remarkGfm, remarkMath],
  rehypePlugins: [[rehypeKatex, { trust: false, maxSize: 20, maxExpand: 1000 }], () => highlight],
  skipHtml: true,
}

// 兼容模型输出的 LaTeX 定界符和压成一行的表格。代码示例保留原文。
export function prepareMarkdown(text: string) {
  if (!/\\[([]|\$\$|\|[ \t]+\|/.test(text)) return text
  let fence = ''
  return text.split('\n').map(line => {
    const marker = /^ {0,3}(`{3,}|~{3,})(.*)$/.exec(line)
    if (marker) {
      if (!fence) fence = marker[1]
      else if (marker[1].startsWith(fence) && !marker[2].trim()) fence = ''
      return line
    }
    if (fence || /^(?: {4}|\t)/.test(line)) return line

    const trimmed = line.trim()
    if (trimmed === '\\[' || trimmed === '\\]') return '$$'
    // 单行的双美元公式在 remark-math 中默认按行内公式显示。
    const display = /^\\\[(.+)\\\]$/.exec(trimmed) ?? /^\$\$(.+)\$\$$/.exec(trimmed)
    if (display && !display[1].includes('$$')) return '$$\n' + display[1] + '\n$$'
    const inline = line.replace(/(`+).*?\1|(?<!\\)\\\((.+?)\\\)/g,
      (match, ticks, formula) => ticks ? match : '$' + formula + '$')
    return restoreTableRows(inline)
  }).join('\n')
}

function restoreTableRows(line: string) {
  if (!/^ {0,3}\|/.test(line) || !line.trimEnd().endsWith('|')) return line
  const rows = line.trim().split(/(?<=\|)[ \t]+(?=\|)/)
  if (rows.length < 3 || !/^\|(?:[ \t]*:?-{3,}:?[ \t]*\|){2,}$/.test(rows[1])) return line
  const width = rows[1].split('|').length
  if (rows.some(row => row.split(/(?<!\\)\|/).length !== width)) return line
  return rows.join('\n')
}
