import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Alert, Button, Checkbox, Form, Input, Modal, Popconfirm, Select, Spin, Tabs, Tag } from 'antd'
import { Bot, ChevronRight, History, MessageSquarePlus, Plus, Send } from 'lucide-react'
import {
  api,
  ref,
  refresh,
  useList,
  type Agent,
  type Config,
  type Model,
  type Tool,
  type Version,
} from './api'
import { Fail, Header, time, useAction } from './ui'
import type { Go } from './Workspace'
import type { Usage } from './stream'

export function Agents({ go }: { go: Go }) {
  const agents = useList<Agent>('agents')
  const { busy, run } = useAction()
  const [creating, create] = useState(false)
  const [active, open] = useState<Agent>()
  if (agents.isError) return <Fail query={agents} />
  return (
    <>
      <Header title="Agent 工作室" sub="选择模型和工具，编写指令，发布你的专属助手。">
        <Button type="primary" icon={<Plus size={16} />} onClick={() => create(true)}>
          创建 Agent
        </Button>
      </Header>
      {agents.isPending ? (
        <Spin />
      ) : !agents.data?.length ? (
        <div className="panel empty">
          <Bot />
          <h3>还没有 Agent</h3>
          <p>创建第一个 Agent，配置并发布后就能开始对话。</p>
        </div>
      ) : (
        <div className="cards">
          {agents.data.map((agent) => (
            <article key={agent.id} className="panel">
              <div className="row">
                <b className="tile">
                  <Bot />
                </b>
                <div className="grow">
                  <strong>{agent.name}</strong>
                  <p>{agent.description || '对话助手'}</p>
                </div>
              </div>
              <div className="tags">
                {agent.currentVersionId ? <Tag color="green">已发布</Tag> : <Tag>未发布</Tag>}
                {agent.hasDraft && <Tag color="purple">有草稿</Tag>}
              </div>
              <div className="row">
                <Button block onClick={() => open(agent)}>
                  编辑与调试
                </Button>
                {agent.currentVersionId && (
                  <Button
                    type="primary"
                    icon={<MessageSquarePlus size={16} />}
                    onClick={() => go('chat', 'new:' + agent.id)}
                  >
                    对话
                  </Button>
                )}
              </div>
            </article>
          ))}
        </div>
      )}
      <Modal open={creating} onCancel={() => create(false)} destroyOnHidden title="创建 Agent" footer={null}>
        <Form
          layout="vertical"
          onFinish={(body) =>
            run('create', async () => {
              const agent = await api<Agent>('agents', { body })
              await refresh('agents')
              create(false)
              open(agent)
            })
          }
        >
          <Form.Item name="name" label="助手名称" rules={[{ required: true, whitespace: true }]}>
            <Input maxLength={100} placeholder="例如 旅行规划师" />
          </Form.Item>
          <Form.Item name="description" label="简介">
            <Input.TextArea rows={3} maxLength={2000} />
          </Form.Item>
          <Button type="primary" block htmlType="submit" loading={!!busy}>
            创建并配置
          </Button>
        </Form>
      </Modal>
      {active && <Editor key={active.id} initial={active} close={() => open(undefined)} go={go} />}
    </>
  )
}

function Editor({ initial, go, close }: { initial: Agent; go: Go; close: () => void }) {
  const path = 'agents/' + initial.id
  const models = useList<Model>('model-profiles')
  const tools = useList<Tool>('capabilities')
  const versions = useList<Version>(path + '/versions')
  const [rev, bump] = useState(0)
  const state = useQuery({
    queryKey: [path, initial.version, rev],
    gcTime: 0,
    refetchOnWindowFocus: false,
    queryFn: async () => {
      const agent = await api<Agent>(path)
      const draft = agent.hasDraft ? await api<Config>(path + '/draft') : null
      return { agent, draft }
    },
  })
  const { run, busy } = useAction()
  const [tab, select] = useState('draft')
  const [dirty, mark] = useState(false)
  const [form] = Form.useForm<Config>()
  const [question, ask] = useState('')
  const [debugVersion, choose] = useState<string>()
  const [answer, setAnswer] = useState<{ output: string; usage: Usage }>()
  const agent = state.data?.agent || initial
  const current = versions.data?.find((v) => v.id === agent.currentVersionId)
  const config = state.data?.draft || current?.configuration
  const error = [models, tools, versions, state].find((q) => q.isError)
  const reload = async () => {
    mark(false)
    setAnswer(undefined)
    choose(undefined)
    await refresh('agents', path + '/versions')
    bump((n) => n + 1)
  }
  const save = async () => {
    const data = await form.validateFields()
    return api<Agent>(path + '/draft', { revision: agent.version, body: data })
  }
  const [dialog, holder] = Modal.useModal()
  const leave = () => (dirty ? dialog.confirm({ title: '放弃尚未保存的修改？', onOk: close }) : close())
  const available = tools.data?.filter(t => t.grantId).map(ref) || []
  const [extra, setExtra] = useState<string[]>([])
  const refs = Array.from(new Set([...available, ...(config?.capabilityRefs || []), ...extra]))
  return (
    <Modal open title={agent.name} width={730} onCancel={leave} footer={null} mask={{ closable: false }}>
      {holder}
      {error ? (
        <Fail query={error} />
      ) : !state.data || !models.data || !versions.data || !tools.data ? (
        <Spin />
      ) : (
        <>
          <Tabs
            activeKey={tab}
            onChange={select}
            items={[
              { key: 'draft', label: '模型与指令' },
              { key: 'versions', label: '版本历史' },
              { key: 'debug', label: '调试' },
            ]}
          />
          <div hidden={tab !== 'draft'}>
            {!models.data.length ? (
              <Alert
                title="需要先创建模型配置"
                action={<Button onClick={() => go('models')}>模型管理</Button>}
              />
            ) : (
              <Form
                form={form}
                key={rev}
                preserve={false}
                layout="vertical"
                initialValues={config || { modelProfileId: models.data[0]?.id, capabilityRefs: [] }}
                onValuesChange={() => mark(true)}
              >
                <Form.Item label="模型配置" name="modelProfileId" rules={[{ required: true }]}>
                  <Select
                    options={models.data.map((m) => ({
                      value: m.id,
                      label: m.name + ' · ' + m.modelName,
                      disabled: !m.enabled,
                    }))}
                  />
                </Form.Item>
                <Form.Item
                  label="系统指令"
                  name="instructions"
                  rules={[{ required: true, whitespace: true, message: '请填写系统指令' }]}
                >
                  <Input.TextArea maxLength={32000} rows={6} placeholder="描述助手的角色、目标和工作方式…" />
                </Form.Item>
                <Form.Item
                  label="额外授权"
                  name="capabilityRefs"
                  extra={
                    !refs.length
                      ? '所有 Agent 均可查询当前时间和搜索网络。其他工具可在「工具与授权」中启用。'
                      : '查询当前时间和网络搜索默认可用。不可用的额外工具需要重新授权或移除。'
                  }
                >
                  <Checkbox.Group
                    options={refs.map((value) => ({
                      value,
                      label: value + (available.includes(value) ? '' : '（不可用）'),
                    }))}
                  />
                </Form.Item>
                <div className="row end">
                  <Button
                    disabled={!!busy}
                    onClick={() =>
                      run(
                        'save',
                        async () => {
                          await save()
                          await reload()
                        },
                        '草稿已保存',
                      )
                    }
                  >
                    保存草稿
                  </Button>
                  <Button
                    type="primary"
                    disabled={!!busy || (!dirty && !agent.hasDraft)}
                    onClick={() =>
                      run(
                        'publish',
                        async () => {
                          const latest = dirty ? await save() : agent
                          try {
                            await api(path + '/publish', { body: {}, revision: latest.version })
                          } finally {
                            if (dirty || latest.hasDraft) await reload()
                          }
                          select('versions')
                        },
                        '版本已发布',
                      )
                    }
                  >
                    发布版本
                  </Button>
                </div>
              </Form>
            )}
          </div>
          {tab === 'versions' && (
            <div className="list">
              {!versions.data.length && (
                <div className="empty">
                  <History />
                  尚无已发布版本
                </div>
              )}
              {versions.data.map((v) => (
                <div key={v.id} className="item row">
                  <div className="grow">
                    <strong>V{v.versionNo} </strong>
                    {v.id === agent.currentVersionId && <Tag color="green">当前版本</Tag>}
                    <p>
                      {time(v.publishedAt)} ·{' '}
                      {models.data?.find((m) => m.id === v.configuration.modelProfileId)?.name}
                    </p>
                    <details>
                      <summary>查看指令与工具</summary>
                      <pre>{v.configuration.instructions}</pre>
                      {v.configuration.capabilityRefs.join(', ')}
                    </details>
                  </div>
                  <Button
                    disabled={dirty}
                    onClick={() => {
                      setExtra(v.configuration.capabilityRefs)
                      form.setFieldsValue(v.configuration)
                      mark(true)
                      select('draft')
                    }}
                  >
                    复制到编辑器
                  </Button>
                  {v.id !== agent.currentVersionId && (
                    <Popconfirm
                      title={'切换到 V' + v.versionNo + '？已有会话保持原版本。'}
                      onConfirm={() =>
                        run(
                          'activate',
                          async () => {
                            await api(path + '/versions/' + v.id + '/activate', {
                              body: {},
                              revision: agent.version,
                            })
                            await reload()
                          },
                          '当前版本已切换',
                        )
                      }
                    >
                      <Button disabled={dirty || !!busy}>切换</Button>
                    </Popconfirm>
                  )}
                </div>
              ))}
            </div>
          )}
          {tab === 'debug' &&
            (!current ? (
              <div className="empty">发布版本后即可调试</div>
            ) : (
              <div className="stack">
                <Alert
                  showIcon
                  type="warning"
                  title="实际调用已配置模型，可能产生费用。网络搜索会将关键词发送给必应。"
                />
                <Select
                  aria-label="调试版本"
                  value={debugVersion || current.id}
                  onChange={(v) => {
                    choose(v)
                    setAnswer(undefined)
                  }}
                  options={versions.data.map((v) => ({
                    label: 'V' + v.versionNo + (v.id === current.id ? ' · 当前版本' : ''),
                    value: v.id,
                  }))}
                />
                <Input.TextArea
                  placeholder="输入调试消息"
                  rows={3}
                  maxLength={16000}
                  value={question}
                  onChange={(e) => ask(e.target.value)}
                />
                <div className="row end">
                  <Button
                    type="primary"
                    icon={<Send size={15} />}
                    disabled={!question.trim()}
                    loading={!!busy}
                    onClick={() =>
                      run('debug', async () => {
                        setAnswer(undefined)
                        setAnswer(
                          await api(path + '/test-runs', {
                            key: crypto.randomUUID(),
                            body: { versionId: debugVersion || current.id, text: question },
                          }),
                        )
                      })
                    }
                  >
                    发送测试
                  </Button>
                </div>
                {answer && (
                  <div className="answer">
                    <pre>{answer.output}</pre>
                    <small>用量 {answer.usage?.totalTokens} Token</small>
                  </div>
                )}
                <Button type="link" onClick={() => go('chat', 'new:' + agent.id)}>
                  使用当前版本开始对话 <ChevronRight size={16} />
                </Button>
              </div>
            ))}
        </>
      )}
    </Modal>
  )
}
