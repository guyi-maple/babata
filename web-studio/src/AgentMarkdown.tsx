import { memo } from 'react'
import 'katex/dist/katex.min.css'
import { MarkdownCode } from './MarkdownCode'
import Markdown, { type Components } from 'react-markdown'
import { markdownOptions, prepareMarkdown } from './markdown.ts'

const components: Components = {
  img: () => null,
  pre: MarkdownCode,
  a: ({ href, children }) => (
    <a href={href} target="_blank" rel="noopener noreferrer">
      {children}
    </a>
  ),
  table: ({ children }) => (
    <div className="markdownTable" role="region" aria-label="表格" tabIndex={0}>
      <table>{children}</table>
    </div>
  ),
}

// 避免流式追加内容时重新解析所有历史回复。
export const AgentMarkdown = memo(function AgentMarkdown({ text }: { text: string }) {
  return (
    <div className="markdown">
      <Markdown {...markdownOptions} components={components}>
        {prepareMarkdown(text)}
      </Markdown>
    </div>
  )
})
