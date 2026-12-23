// 画布允许暂时断开连线，发布时才强制要求唯一入口。
export function workflowEntry(
  graph: { nodes: { id: string }[]; edges: { to: string }[]; entry: string },
  publish = false,
) {
  const targets = new Set(graph.edges.map(edge => edge.to))
  const roots = graph.nodes.filter(node => !targets.has(node.id))
  if (roots.length === 1) return roots[0].id
  if (publish) {
    if (!roots.length) throw Error('工作流没有入口，请检查是否存在循环连线')
    throw Error('工作流存在多个入口，请检查未连接的节点：' + roots.map(n => n.id).join('、'))
  }
  return roots.some(node => node.id === graph.entry) ? graph.entry : ''
}
