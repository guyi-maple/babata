import mermaid from 'mermaid'
import fontUrl from '@fontsource-variable/noto-sans-sc/index.css?url'

mermaid.initialize({
  startOnLoad: false,
  securityLevel: 'strict',
  fontFamily: '"Noto Sans SC Variable", sans-serif',
  htmlLabels: false,
  suppressErrorRendering: true,
  maxTextSize: 50000,
  maxEdges: 500,
  secure: [
    'secure', 'securityLevel', 'startOnLoad', 'htmlLabels', 'maxTextSize', 'maxEdges',
    'suppressErrorRendering', 'dompurifyConfig', 'fontFamily', 'themeCSS',
  ],
})

let sequence = 0

export async function renderDiagram(source: string) {
  // 先按工作台字体测量中文节点，再在禁止脚本的独立文档内展示。
  await document.fonts.load('16px "Noto Sans SC Variable"', source)
  const { svg } = await mermaid.render('babata-diagram-' + ++sequence, source)
  const viewBox = /<svg\b[^>]*\bviewBox="([^"]+)"/.exec(svg)?.[1].split(/[\s,]+/).map(Number)
  if (!viewBox || !(viewBox[2] > 0 && viewBox[3] > 0)) throw new Error('图表尺寸无效')
  return {
    width: viewBox[2],
    height: viewBox[3],
    html: `<!doctype html><meta charset="utf-8">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'self' 'unsafe-inline'; font-src 'self' data:">
      <link rel="stylesheet" href="${fontUrl}">
      <style>body{margin:0}body>svg{display:block;width:100%;height:auto;max-width:none!important}</style>
      <body>${svg}</body>`,
  }
}
