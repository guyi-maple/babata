import { useEffect, useState, type ReactNode } from 'react'
import type { renderDiagram } from './diagram'
import type { ExtraProps } from 'react-markdown'
import { toString } from 'hast-util-to-string'
import { Check, Copy } from 'lucide-react'
import 'highlight.js/styles/github.css'

async function copySource(source: string) {
  try {
    await navigator.clipboard.writeText(source)
  } catch {
    // 非 HTTPS 工作台可能没有 Clipboard API，尝试传统的用户点击复制。
    const field = document.createElement('textarea')
    const previous = document.activeElement
    field.value = source
    field.style.cssText = 'position:fixed;left:-9999px;top:0'
    document.body.append(field)
    try {
      field.select()
      if (!document.execCommand('copy')) throw new Error('复制失败')
    } finally {
      field.remove()
      if (previous instanceof HTMLElement) previous.focus({ preventScroll: true })
    }
  }
}

function CopyCode({ source }: { source: string }) {
  const [status, setStatus] = useState('复制')
  useEffect(() => {
    if (status === '复制') return
    const timer = setTimeout(() => setStatus('复制'), 2000)
    return () => clearTimeout(timer)
  }, [status])
  return (
    <button type="button" aria-label="复制代码" onClick={async () => {
      try {
        await copySource(source)
        setStatus('已复制')
      } catch {
        setStatus('请手动复制')
      }
    }}>
      {status === '已复制' ? <Check size={14} /> : <Copy size={14} />}
      <span aria-live="polite">{status}</span>
    </button>
  )
}

function Diagram({ source, fallback }: { source: string; fallback: ReactNode }) {
  const [image, setImage] = useState<Awaited<ReturnType<typeof renderDiagram>>>()
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    // 流式输出暂时停顿后再解析，过期的异步结果不能替换新图。
    let active = true
    const timer = setTimeout(async () => {
      try {
        const { renderDiagram } = await import('./diagram')
        if (!active) return
        const result = await renderDiagram(source)
        if (active) setImage(result)
      } catch {
        if (active) setFailed(true)
      }
    }, 300)
    return () => {
      active = false
      clearTimeout(timer)
    }
  }, [source])
  if (failed) return <><p role="status">图表暂时无法渲染，已显示源码。</p>{fallback}</>
  if (!image) return <p role="status">正在生成图表…</p>
  return (
    <div className="diagramViewport">
      <iframe
        title="Mermaid 图表"
        sandbox="allow-same-origin"
        tabIndex={-1}
        srcDoc={image.html}
        style={{ width: image.width, aspectRatio: image.width / image.height }}
      />
    </div>
  )
}

export function MarkdownCode({ node, children }: ExtraProps & { children?: ReactNode }) {
  const [showSource, setShowSource] = useState(false)
  const code = node?.children[0]
  if (code?.type !== 'element' || code.tagName !== 'code') return <pre>{children}</pre>
  const classes = code.properties.className
  const language = Array.isArray(classes)
    ? classes.find(c => String(c).startsWith('language-'))?.toString().slice(9)
    : undefined
  // Markdown 解析器为代码块补一个末尾换行，仅去掉这一处，保留缩进和空行。
  const source = toString(code).replace(/\n$/, '')
  const diagram = language?.toLowerCase() === 'mermaid'
  const block = <pre>{children}</pre>
  return (
    <div className="markdownCode">
      <div className="codeToolbar">
        <span>{language || '纯文本'}</span>
        {diagram && (
          <button type="button" onClick={() => setShowSource(value => !value)}>
            {showSource ? '查看图表' : '查看源码'}
          </button>
        )}
        <CopyCode source={source} />
      </div>
      {diagram && !showSource ? <Diagram key={source} source={source} fallback={block} /> : block}
    </div>
  )
}
