import { useQuery } from '@tanstack/react-query'
import { Button, Tag } from 'antd'
import { api, cache, refresh } from './api'
import { useAction } from './ui'
import { labels, terminal } from './taskState'
import { useUpdates } from './useUpdates'
import type { Go } from './Workspace'
import { AgentMarkdown } from './AgentMarkdown'

type Card = {
  id: string; digest: string; revision: number; objective: string; input: string; executorName: string
  scope?: string; conflict?: string; schedule?: string; executorRef: string; state: 'PENDING' | 'SUBMITTED' | 'REJECTED'; taskId?: string; runId?: string
}
type Outcome = { state: string; text?: string; taskId: string; usedTokens: number }

function OutcomeView({ card, go }: { card: Card; go: Go }) {
  const id = card.runId!
  const q = useQuery({
    queryKey: ['run', id, 'chat'],
    queryFn: ({ signal }) => api<Outcome>('runs/' + id, { signal }),
    refetchInterval: query => terminal(query.state.data?.state) ? false : 3000,
    staleTime: 0,
  })
  const result = q.data?.taskId === card.taskId ? q.data : undefined
  const offline = useUpdates(id, terminal(result?.state))
  // 事件连接异常时按任务 ID 补查历史，只展示本次确认的运行，不能串到后续重试。
  const history = useQuery({
    queryKey: ['card-history', card.taskId],
    enabled: (offline || q.isError) && !terminal(result?.state),
    queryFn: ({ signal }) => api<{ runId: string; state: string }[]>('tasks/' + card.taskId + '/runs', { signal }),
    refetchInterval: 3000,
  })
  const state = (offline || q.isError) && !terminal(result?.state)
    ? history.data?.find(run => run.runId === id)?.state ?? result?.state : result?.state
  return <>
    <div className="row">
      <Tag>{state ? labels[state] || state : '正在同步'}</Tag>
      <Button type="link" onClick={() => go('tasks', 'task-' + card.taskId)}>任务 {card.taskId}</Button>
      <Button type="link" onClick={() => go('tasks', 'run-' + id)}>查看运行与成果</Button>
    </div>
    {(offline || q.isError) && <small>事件连接中断，正在重新查询任务。</small>}
    {result?.state === 'SUCCEEDED' && result.text &&
      (card.scope === 'ACP' ? <pre>{result.text}</pre> : <AgentMarkdown text={result.text} />)}
    {card.scope === 'ACP' && result?.state === 'WAITING_EVENT' &&
      <p>设备执行结果待核实，请在原电脑核对回执和工作区，勿重复提交。</p>}
    {result?.state === 'FAILED' && <p>执行失败，请查看运行详情。</p>}
  </>
}

export function DelegationCard({ id, go }: { id: string; go: Go }) {
  const path = 'delegations/' + id
  const q = useQuery({ queryKey: [path], queryFn: ({ signal }) => api<Card>(path, { signal }), staleTime: 0 })
  const { busy, run } = useAction()
  const card = q.data
  if (!card) return <Button type="link" onClick={() => q.refetch()}>{q.isError ? '重新读取提案' : '读取提案中…'}</Button>
  const decide = (approved: boolean) => run('decision', async () => {
    try {
      const result = await api<Card>(path + '/decision', {
        body: { approved, revision: card.revision, digest: card.digest },
      })
      cache.setQueryData([path], result)
      await refresh('tasks')
    } finally {
      // 响应丢失时先按提案恢复任务及首轮运行号，避免另建任务。
      await q.refetch()
    }
  })
  return <article className="delegation" aria-label="任务提案">
    <strong>{card.objective}</strong>
    <small title={card.executorRef}>{card.scope === 'CONTROL' ? '变更任务' :
      <>{card.executorName} · {card.schedule || '一次执行'}{card.scope !== 'PUBLISHED' && card.scope !== 'RECRUIT' && card.scope !== 'ACP' && ' · 仅文本，不调用设备或外部工具'}</>}</small>
    <details open={card.state === 'PENDING'}><summary>查看委派输入</summary><pre>{card.input}</pre></details>
    {card.state === 'PENDING' && <>
      <div className="row">
        {card.conflict && <span role="alert">{card.conflict}</span>}
        <Button type="primary" disabled={!!busy || !!card.conflict} onClick={() => decide(true)}>确认执行</Button>
        <Button disabled={!!busy} onClick={() => decide(false)}>拒绝执行</Button>
      </div>
      {q.isError && <small>提交状态未知，请重新读取提案。</small>}
    </>}
    {card.state === 'REJECTED' && <span>{card.scope === 'CONTROL' ? '已拒绝，任务未变更。' : '已拒绝，未创建任务。'}</span>}
    {card.state === 'SUBMITTED' && !card.runId &&
      <Button type="link" onClick={() => go('tasks', 'task-' + card.taskId)}>任务 {card.taskId} · 查看状态与历史</Button>}
    {card.state === 'SUBMITTED' && card.runId && <OutcomeView card={card} go={go} />}
  </article>
}
