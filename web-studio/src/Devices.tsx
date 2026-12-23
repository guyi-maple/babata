import { useState } from 'react'
import { Button, Form, Input, InputNumber, Modal, Popconfirm, QRCode, Select, Spin, Tag } from 'antd'
import { useQuery } from '@tanstack/react-query'
import { Monitor, Plus, Search } from 'lucide-react'
import { api, refresh, request, useList } from './api'
import { CopyText, Fail, Header, time, useAction } from './ui'
import type { Go } from './Workspace'
import { labels } from './taskState'
import './devices.css'

type Device = {
  scope: string
  tag: string
  id: string
  name: string
  state: string
  lastSeen: string
  declared: boolean
  allowed: boolean
}
type Ticket = { ticket: string; expiresAt: string }
type Plan = {
  id: string
  deviceId: string
  options: Record<string, string>
  used: number
  stopped: boolean
  paused: boolean
  nextAt: string
  stopAt: string
}
type Item = {
  id: string
  taskId: string
  runId: string
  kind: string
  externalId: string
  thread: string
  body: string
  draft: string
  evidence: string
  status: string
}
type Command = {
  id: string
  deviceId: string
  runId: string
  state: string
  action: string
  receipt: string
  deadline: string
}
type Board = { plans: Plan[]; items: Item[]; commands: Command[] }
const board = () => api<Board>('recruitment')
const status = (value: string) => (
  <Tag
    color={
      ['SUCCEEDED', 'ONLINE'].includes(value)
        ? 'green'
        : ['FAILED', 'UNCONFIRMED', 'REVOKED'].includes(value)
          ? 'red'
          : 'default'
    }
  >
    {labels[value] || value}
  </Tag>
)

export function Devices({ go }: { go: Go }) {
  const devices = useList<Device>('devices', 2500)
  const [ticket, setTicket] = useState<Ticket>()
  const { busy, run } = useAction()
  const pair = () =>
    run('pair', async () => setTicket(await api<Ticket>('devices/pair-tickets', { body: {} })))
  const change = (id: string, action: string) =>
    run(id, async () => {
      await request('devices/' + id + '/' + action, { body: {} })
      await refresh('devices', 'recruitment')
    })
  return (
    <>
      <Header title="设备中心" sub="配对手机或电脑后，单独授权设备能力。">
        <Button type="primary" icon={<Plus size={16} />} loading={busy === 'pair'} onClick={pair}>
          配对电脑
        </Button>
        <Button onClick={pair} disabled={!!busy}>配对手机</Button>
      </Header>
      {devices.isError ? (
        <Fail query={devices} />
      ) : !devices.data ? (
        <Spin />
      ) : !devices.data.length ? (
        <div className="panel empty">
          <Monitor />
          <h3>还没有配对的电脑</h3>
          <p>启动桌面客户端，输入一次性配对码并在本机确认。</p>
        </div>
      ) : (
        <div className="cards">
          {devices.data.map((d) => (
            <article className="panel device" key={d.id}>
              <div className="row">
                <Monitor size={20} />
                <strong className="grow">{d.name}</strong>
                {status(d.state)}
              </div>
              <p>
                {d.tag} · 最近连接 · {d.lastSeen ? time(d.lastSeen) : '等待客户端连接'}
              </p>
              <p>{d.scope === 'meeting.record@1' ? '手机录音 · 每次由本机确认' : d.declared ? '受限浏览器 · 本地模拟招聘站' : '等待客户端声明浏览器能力'}</p>
              {d.state !== 'REVOKED' && (
                <div className="row">
                  {d.scope === 'meeting.record@1' ? (d.allowed ?
                    <Button onClick={() => go('meetings')}>会议纪要</Button> :
                    <Popconfirm title="允许这台手机接收录音请求？" description="授权 30 天，最多 1000 次。每次仍需在本机确认。" onConfirm={() => change(d.id, 'allow-recording')}>
                      <Button disabled={!d.declared}>授权录音请求</Button>
                    </Popconfirm>) : d.allowed ? (
                    <Button onClick={() => go('jobs')}>进入求职模拟</Button>
                  ) : (
                    <Popconfirm
                      title="允许读取本地模拟招聘站？"
                      description="仅使用合成资料，写入逐次确认。授权 30 天，最多 1000 次。"
                      okText="确认授权"
                      onConfirm={() => change(d.id, 'allow')}
                    >
                      <Button disabled={!d.declared} loading={busy === d.id}>
                        授权模拟站点
                      </Button>
                    </Popconfirm>
                  )}
                  <Popconfirm
                    title="撤销后需要重新配对"
                    okText="确认撤销"
                    onConfirm={() => change(d.id, 'revoke')}
                  >
                    <Button danger type="text">
                      撤销设备
                    </Button>
                  </Popconfirm>
                </div>
              )}
            </article>
          ))}
        </div>
      )}
      <Modal
        title="配对设备"
        open={!!ticket}
        footer={null}
        onCancel={() => setTicket(undefined)}
        destroyOnHidden
      >
        {ticket && (
          <div className="pairCode">
            <QRCode value={ticket.ticket} />
            <p>手机端输入服务地址和配对码。桌面端输入设备名、配对码并确认 YES。</p>
            <code>{ticket.ticket}</code>
            <CopyText text={ticket.ticket} />
            <p>仅限本人使用一次，{time(ticket.expiresAt)} 失效。</p>
          </div>
        )}
      </Modal>
    </>
  )
}

export function Recruitment({ go }: { go: Go }) {
  const devices = useList<Device>('devices', 4000)
  const query = useQuery({ queryKey: ['recruitment'], queryFn: board, refetchInterval: 2000, staleTime: 0 })
  const [open, setOpen] = useState(false)
  const [item, setItem] = useState<Item>()
  const [text, setText] = useState('')
  const { busy, run } = useAction()
  if (query.isError) return <Fail query={query} />
  if (devices.isError) return <Fail query={devices} />
  if (!query.data || !devices.data) return <Spin />
  const { plans, items, commands } = query.data
  const available = devices.data.filter((d) => d.allowed && d.declared && d.scope !== 'meeting.record@1')
  const action = (id: string, op: string) =>
    run(id, async () => {
      await request('recruitment/' + id + '/' + op, { body: {} })
      await refresh('recruitment', 'tasks')
    })
  const send = () =>
    item &&
    run('submit', async () => {
      const { runId } = await api<{ runId: string }>('recruitment/items/' + item.id + '/submit', {
        body: { text },
      })
      await refresh('approvals', 'recruitment')
      go('approvals', 'run-' + runId)
    })
  return (
    <>
      <Header title="求职模拟" sub="仅使用合成简历和本地模拟站点，不会联系真实招聘者。">
        {available.length ? (
          <Button type="primary" icon={<Search size={16} />} onClick={() => setOpen(true)}>
            新建搜索
          </Button>
        ) : (
          <Button onClick={() => go('devices')}>配对或授权电脑</Button>
        )}
      </Header>
      {!plans.length && (
        <div className="panel empty">
          <Search />
          <h3>还没有搜索任务</h3>
          <p>选择已授权的电脑，再设置岗位偏好和处理上限。</p>
        </div>
      )}
      <div className="cards">
        {plans.map((p) => (
          <article key={p.id} className="panel device">
            <div className="row">
              <strong className="grow">
                {p.options.region} · {p.options.keyword}
              </strong>
              <Tag>{p.stopped ? '已停止' : p.options.strategy === 'confirm' ? '逐次审批' : '仅草稿'}</Tag>
            </div>
            <p>
              {devices.data.find((d) => d.id === p.deviceId)?.name} · {p.options.resume} · 今日 {p.used}/
              {p.options.limit}
            </p>
            <p>
              {p.nextAt ? '下次 ' + time(p.nextAt) : '手动搜索'} · {time(p.stopAt)} 截止
            </p>
            <div className="row">
              {!p.stopped && (
                <>
                  <Button disabled={p.paused} loading={busy === p.id} onClick={() => action(p.id, 'search')}>
                    搜索一次
                  </Button>
                  <Button onClick={() => action(p.id, p.paused ? 'resume' : 'pause')}>
                    {p.paused ? '恢复任务' : '暂停任务'}
                  </Button>
                  <Popconfirm title="停止任务并取消未完成运行？" onConfirm={() => action(p.id, 'stop')}>
                    <Button danger>停止</Button>
                  </Popconfirm>
                </>
              )}
              <Button type="link" onClick={() => go('tasks', 'task-' + p.id)}>
                运行历史
              </Button>
            </div>
          </article>
        ))}
      </div>
      {!!commands.length && (
        <>
          <h3>设备命令</h3>
          <div className="panel list">
            {commands.map((c) => (
              <div className="item row device" key={c.id}>
                <div className="grow">
                  <strong>{c.action === 'scan' ? '搜索岗位与消息' : '模拟发送'}</strong>
                  <p>
                    {devices.data.find((d) => d.id === c.deviceId)?.name} ·{' '}
                    {c.receipt || '截止 ' + time(c.deadline)}
                  </p>
                </div>
                {status(c.state)}
                <Button onClick={() => go('tasks', 'run-' + c.runId)}>查看运行</Button>
              </div>
            ))}
          </div>
        </>
      )}
      {['MESSAGE', 'JOB'].map((kind) => (
        <section key={kind}>
          <h3>{kind === 'JOB' ? '岗位匹配' : '模拟 HR 消息'}</h3>
          <div className="panel list">
            {items
              .filter((i) => i.kind === kind)
              .map((i) => (
                <article className="item device" key={i.id}>
                  <div className="row">
                    <strong className="grow">{i.body}</strong>
                    {status(i.status)}
                  </div>
                  <p>
                    {i.thread} · {i.externalId} · {i.evidence}
                  </p>
                  {i.draft && <pre>{i.draft}</pre>}
                  {i.draft &&
                    plans.some(
                      (p) => p.id === i.taskId && !p.stopped && !p.paused && p.options.strategy === 'confirm',
                    ) &&
                    ['DRAFT', 'WAITING_USER', 'FAILED', 'CANCELLED'].includes(i.status) && (
                      <Button
                        onClick={() => {
                          setItem(i)
                          setText(i.draft)
                        }}
                      >
                        {i.runId ? '修改后重新送审' : '编辑并送审'}
                      </Button>
                    )}
                  {i.status === 'WAITING_USER' && (
                    <Button type="link" onClick={() => go('approvals', 'run-' + i.runId)}>
                      查看审批
                    </Button>
                  )}
                </article>
              ))}
          </div>
        </section>
      ))}
      <Modal
        title="核对模拟发送内容"
        open={!!item}
        onCancel={() => setItem(undefined)}
        onOk={send}
        okText="提交审批"
        okButtonProps={{ disabled: !text.trim() }}
        confirmLoading={busy === 'submit'}
      >
        <p>
          模拟账号 demo · {item?.thread} · {item?.externalId}。重新送审会作废原审批。
        </p>
        <Input.TextArea value={text} onChange={(e) => setText(e.target.value)} maxLength={1000} rows={5} />
      </Modal>
      <Modal title="新建模拟搜索" open={open} onCancel={() => setOpen(false)} destroyOnHidden footer={null}>
        <Form
          layout="vertical"
          initialValues={{
            deviceId: available[0]?.id,
            resume: 'Java-v1',
            keyword: 'Java',
            region: '上海',
            salary: 20,
            work: '混合',
            exclude: '外包',
            minutes: 0,
            days: 7,
            limit: 20,
            strategy: 'draft',
            scenario: 'normal',
          }}
          onFinish={(body) =>
            run('create', async () => {
              await api('recruitment', {
                body: Object.fromEntries(Object.entries(body).map(([k, v]) => [k, String(v ?? '')])),
              })
              setOpen(false)
              await refresh('recruitment', 'tasks')
            })
          }
        >
          <Form.Item name="deviceId" label="已授权电脑" rules={[{ required: true }]}>
            <Select
              options={available.map((d) => ({
                label: d.name + ' · ' + d.tag + ' · ' + labels[d.state],
                value: d.id,
              }))}
            />
          </Form.Item>
          <div className="jobGrid">
            <Form.Item name="resume" label="合成简历">
              <Select options={['Java-v1', 'Go-v1'].map((value) => ({ value }))} />
            </Form.Item>
            <Form.Item name="strategy" label="沟通策略">
              <Select
                options={[
                  { value: 'draft', label: '仅生成草稿' },
                  { value: 'confirm', label: '逐次审批模拟发送' },
                ]}
              />
            </Form.Item>
            {Object.entries({ region: '地区', keyword: '关键词', work: '工作方式', exclude: '排除项' }).map(
              ([name, label]) => (
                <Form.Item key={name} name={name} label={label}>
                  <Input maxLength={80} />
                </Form.Item>
              ),
            )}
            {Object.entries({
              salary: '最低月薪（K）',
              limit: '每日处理量',
              minutes: '间隔分钟（0 为手动）',
              days: '持续天数',
            }).map(([name, label], i) => (
              <Form.Item key={name} name={name} label={label} rules={[{ required: true }]}>
                <InputNumber min={i % 2} max={[999, 100, 1440, 30][i]} precision={0} />
              </Form.Item>
            ))}
          </div>
          <Form.Item name="scenario" label="模拟场景">
            <Select
              options={Object.entries({
                normal: '正常分页与去重',
                takeover: '本机接管',
                limit: '限流后恢复',
                lost: '发送后丢失回执',
                injection: '恶意网页',
                failed: '搜索失败',
              }).map(([value, label]) => ({ value, label }))}
            />
          </Form.Item>
          <Button block type="primary" htmlType="submit" loading={busy === 'create'}>
            开始模拟搜索
          </Button>
        </Form>
      </Modal>
    </>
  )
}
