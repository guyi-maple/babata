import { useState } from 'react'
import { Alert, Button, Form, Input, InputNumber, Modal, Popconfirm, Select, Spin, Tag } from 'antd'
import { ArrowRight, Boxes, Clock, Search, FlaskConical, KeyRound, Network, Plus } from 'lucide-react'
import { api, refresh, useList, type Model, type Provider, type Tool } from './api'
import { Fail, Header, useAction } from './ui'
import type { Go } from './Workspace'

export function Models({ go }: { go: Go }) {
  const providers = useList<Provider>('model-providers')
  const models = useList<Model>('model-profiles')
  const { busy, run } = useAction()
  const [modal, show] = useState('')
  const [provider, setProvider] = useState('')
  const [editingProvider, setEditingProvider] = useState<Provider>()
  const [editingModel, setEditingModel] = useState<Model>()
  const [passed, setPassed] = useState<string[]>([])
  if (providers.isError) return <Fail query={providers} />
  if (models.isError) return <Fail query={models} />
  if (!providers.data || !models.data) return <Spin />
  const all = providers.data
  const readyProviders = new Set(all.filter((p) => p.enabled && p.apiKeyConfigured).map((p) => p.id))
  const createModel = (id: string) => {
    setEditingModel(undefined)
    setProvider(id)
    show('model')
  }
  return (
    <>
      <Header title="模型管理" sub="管理 OpenAI 兼容服务，为助手选择推理模型。">
        <Button
          type="primary"
          icon={<Plus size={17} />}
          onClick={() => {
            setEditingProvider(undefined)
            show('provider')
          }}
        >
          添加提供商
        </Button>
      </Header>
      <h3>
        提供商 <small>{all.length}</small>
      </h3>
      {!all.length ? (
        <div className="panel empty">
          <Network />
          <h3>连接第一个模型服务</h3>
          <p>先添加提供商，再创建模型配置。API Key 将加密保存。</p>
        </div>
      ) : (
        <div className="cards">
          {all.map((p) => (
            <article key={p.id} className="panel">
              <div className="row">
                <b className="tile">
                  <Network />
                </b>
                <div className="grow">
                  <strong>{p.name}</strong>
                  <p>{p.baseUrl}</p>
                  {!p.apiKeyConfigured && <Tag color="orange">请补录 API Key</Tag>}
                </div>
                <Button onClick={() => { setEditingProvider(p); show('provider') }}>编辑</Button>
              </div>
              <Button block icon={<Plus size={15} />} disabled={!readyProviders.has(p.id)} onClick={() => createModel(p.id)}>
                添加模型
              </Button>
            </article>
          ))}
        </div>
      )}
      <h3>
        模型配置 <small>{models.data.length}</small>
      </h3>
      <div className="panel list">
        {models.data.map((m) => (
          <div className="row item" key={m.id}>
            <b className="tile">
              <Boxes />
            </b>
            <div className="grow">
              <strong>{m.name}</strong>
              <p>
                {all.find((p) => p.id === m.providerId)?.name} · {m.modelName} · {m.timeoutSeconds}s
              </p>
            </div>
            {passed.includes(m.id) && <Tag color="green">连接正常</Tag>}
            <Button onClick={() => { setEditingModel(m); show('model') }}>编辑</Button>
            <Popconfirm
              disabled={!readyProviders.has(m.providerId)}
              title="向该模型发送测试请求？"
              description="将实际调用配置的模型，可能产生费用。"
              onConfirm={() =>
                run(
                  m.id,
                  async () => {
                    setPassed((prev) => prev.filter((i) => i !== m.id))
                    await api('model-profiles/' + m.id + '/test', { body: {}, key: crypto.randomUUID() })
                    setPassed((prev) => [...prev, m.id])
                  },
                  '连接测试通过',
                )
              }
            >
              <Button
                icon={<FlaskConical size={15} />}
                disabled={!readyProviders.has(m.providerId)}
                loading={busy === m.id}
              >
                测试连接
              </Button>
            </Popconfirm>
          </div>
        ))}
        {!models.data.length && <div className="empty">暂无模型配置</div>}
      </div>
      {!!models.data.length && (
        <Button type="link" onClick={() => go('agents')}>
          前往 Agent 工作室 <ArrowRight size={16} />
        </Button>
      )}
      <Modal
        title={editingProvider ? '编辑提供商' : '添加提供商'}
        open={modal === 'provider'}
        onCancel={() => show('')}
        footer={null}
        destroyOnHidden
      >
        <Form
          name="provider"
          layout="vertical"
          initialValues={editingProvider ?? { baseUrl: 'https://api.openai.com/v1' }}
          onFinish={(body) =>
            run(
              'provider',
              async () => {
                const p = editingProvider
                  ? await api<Provider>('model-providers/' + editingProvider.id, { method: 'PUT', body })
                  : await api<Provider>('model-providers', { body })
                await refresh('model-providers')
                if (editingProvider) {
                  setPassed([])
                  show('')
                } else createModel(p.id)
              },
              editingProvider ? '提供商已保存' : '提供商已创建',
            )
          }
        >
          <Form.Item name="name" label="提供商名称" rules={[{ required: true, whitespace: true }]}>
            <Input maxLength={80} placeholder="例如 DeepSeek" />
          </Form.Item>
          <Form.Item
            name="baseUrl"
            label="服务地址"
            extra="必须与后端允许的完整地址一致"
            rules={[{ required: true, type: 'url' }]}
          >
            <Input />
          </Form.Item>
          <Form.Item
            name="apiKey"
            label="API Key"
            dependencies={['baseUrl']}
            extra={editingProvider?.apiKeyConfigured ? '留空保留原密钥。更改服务地址时请重新输入。' : '密钥加密保存，保存后无法查看。'}
            rules={[({ getFieldValue }) => ({
              required: !editingProvider?.apiKeyConfigured || getFieldValue('baseUrl') !== editingProvider.baseUrl,
              whitespace: true,
              message: '请输入 API Key',
            })]}
          >
            <Input.Password prefix={<KeyRound size={15} />} autoComplete="new-password" maxLength={4096} />
          </Form.Item>
          <Button block type="primary" htmlType="submit" loading={busy === 'provider'}>
            {editingProvider ? '保存提供商' : '保存并添加模型'}
          </Button>
        </Form>
      </Modal>
      <Modal
        title={editingModel ? '编辑模型' : '添加模型'}
        open={modal === 'model'}
        footer={null}
        destroyOnHidden
        onCancel={() => show('')}
      >
        <Form
          name="model"
          layout="vertical"
          initialValues={editingModel ?? { providerId: provider, timeoutSeconds: 30 }}
          onFinish={(body) =>
            run(
              'model',
              async () => {
                if (editingModel) {
                  await api('model-profiles/' + editingModel.id, { method: 'PUT', body })
                  setPassed((prev) => prev.filter((id) => id !== editingModel.id))
                } else await api('model-profiles', { body })
                await refresh('model-profiles')
                show('')
              },
              '模型已保存',
            )
          }
        >
          <Form.Item name="providerId" label="所属提供商" rules={[{ required: true }]}>
            <Select options={all.map((p) => ({ value: p.id, label: p.name, disabled: !readyProviders.has(p.id) }))} />
          </Form.Item>
          <Form.Item name="name" label="配置名称" rules={[{ required: true, whitespace: true }]}>
            <Input placeholder="例如 日常对话" maxLength={80} />
          </Form.Item>
          <Form.Item name="modelName" label="模型 ID" rules={[{ required: true, whitespace: true }]}>
            <Input maxLength={200} placeholder="例如 deepseek-chat" />
          </Form.Item>
          <div className="numbers">
            <Form.Item name="temperature" label="温度">
              <InputNumber min={0} max={2} step={0.1} placeholder="默认" />
            </Form.Item>
            <Form.Item name="maxTokens" label="最大 Token">
              <InputNumber min={1} precision={0} placeholder="默认" />
            </Form.Item>
            <Form.Item name="timeoutSeconds" label="超时（秒）">
              <InputNumber min={1} max={300} precision={0} />
            </Form.Item>
          </div>
          <Button block type="primary" htmlType="submit" loading={busy === 'model'}>
            保存模型
          </Button>
        </Form>
      </Modal>
    </>
  )
}

type SearchHit = { title: string; url: string; snippet: string }

function BuiltinTool({ tool }: { tool: Tool }) {
  const search = tool.descriptor.code === 'web.search'
  const { busy, run } = useAction()
  const [value, setValue] = useState(search ? '' : Intl.DateTimeFormat().resolvedOptions().timeZone)
  const [now, setNow] = useState('')
  const [results, setResults] = useState<SearchHit[]>()
  const label = search ? '网络搜索' : '查询当前时间'
  const test = () => run('test', async () => {
    setResults(undefined)
    setNow('')
    const path = 'capabilities/' + tool.id + '/invoke'
    const key = crypto.randomUUID()
    if (search) {
      const data = await api<{ output: { results: SearchHit[] } }>(path, { body: { query: value.trim() }, key })
      setResults(data.output.results)
    } else {
      const body = value.trim() ? { timezone: value.trim() } : {}
      const data = await api<{ output: { dateTime: string; timezone: string } }>(path, { body, key })
      setNow(data.output.dateTime + ' · ' + data.output.timezone)
    }
  })
  return (
    <article className="panel tool" style={{ marginBottom: 16 }}>
      <div className="row">
        <b className="tile">{search ? <Search /> : <Clock />}</b>
        <div className="grow"><strong>{label}</strong><p>{tool.descriptor.code}@{tool.descriptor.version}</p></div>
        <Tag color="green">默认可用</Tag>
      </div>
      <p>{search ? '关键词会发送给必应。请勿输入隐私信息或密钥。' : '使用 IANA 时区，默认填入浏览器时区。留空使用服务器时区。'}</p>
      <form className="row" onSubmit={e => { e.preventDefault(); void test() }}>
        <Input aria-label={search ? '搜索关键词' : '时区'} value={value} disabled={!!busy}
          maxLength={search ? 256 : 80} placeholder={search ? '输入公开搜索关键词' : 'Asia/Shanghai'}
          onChange={e => { setValue(e.target.value); setNow(''); setResults(undefined) }} />
        <Button htmlType="submit" type="primary" loading={!!busy} disabled={search && !value.trim()}>{label}</Button>
      </form>
      {now && <Alert type="success" title={now} />}
      {results?.length === 0 && <p>未找到相关网页</p>}
      {results?.map(hit => <div key={hit.url} style={{ overflowWrap: 'anywhere', marginTop: 14 }}>
        <a href={hit.url} target="_blank" rel="noopener noreferrer">{hit.title}</a>
        <p>{hit.snippet}</p><small>{hit.url}</small>
      </div>)}
    </article>
  )
}

export function Tools() {
  const tools = useList<Tool>('capabilities')
  const { busy, run } = useAction()
  if (tools.isError) return <Fail query={tools} />
  if (tools.isPending) return <Spin />
  return (
    <>
      <Header title="工具与授权" sub="所有 Agent 均可直接使用内置工具，无需单独授权。" />
      {tools.data.filter(t => !t.grantId).map(tool => <BuiltinTool key={tool.id} tool={tool} />)}
      <article className="panel tool" style={{ marginTop: 16 }}>
        <strong>模拟发布 · mock.write@1</strong>
        <p>开通后可在 Agent 工作室勾选此能力。每次写入仍需在审批中心确认，不连接外部平台。</p>
        {tools.data.some(t => t.descriptor.code === 'mock.write') ? <Tag color="green">已授权</Tag> :
          <Button loading={!!busy} onClick={() => run('write', async () => {
            await api('capabilities/mock-write/enable', { body: {} })
            await refresh('capabilities')
          }, '已开通模拟发布')}>开通模拟发布</Button>}
      </article>
    </>
  )
}
