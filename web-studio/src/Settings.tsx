import { useState } from 'react'
import { Alert, Button, Form, Input, InputNumber, Modal, Popconfirm, Select, Spin, Tag } from 'antd'
import { ArrowRight, Boxes, CloudSun, FlaskConical, KeyRound, Network, Plus } from 'lucide-react'
import { api, refresh, useList, type Model, type Provider, type Tool } from './api'
import { CopyText, Fail, Header, useAction } from './ui'
import type { Go } from './Workspace'

export function Models({ owner, go }: { owner: string; go: Go }) {
  const providers = useList<Provider>('model-providers')
  const models = useList<Model>('model-profiles')
  const { busy, run } = useAction()
  const [modal, show] = useState('')
  const [provider, setProvider] = useState('')
  const [alias, setAlias] = useState('CHAT')
  const [passed, setPassed] = useState<string[]>([])
  const key = 'BABATA_SECRET_' + owner + '_' + alias
  if (providers.isError) return <Fail query={providers} />
  if (models.isError) return <Fail query={models} />
  if (!providers.data || !models.data) return <Spin />
  const all = providers.data
  const createModel = (id: string) => {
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
            setAlias('CHAT')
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
          <p>先添加提供商，再创建模型配置。密钥只需在后端设置。</p>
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
                </div>
              </div>
              <Button block icon={<Plus size={15} />} disabled={!p.enabled} onClick={() => createModel(p.id)}>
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
            <Popconfirm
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
              <Button icon={<FlaskConical size={15} />} loading={busy === m.id}>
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
        title="添加提供商"
        open={modal === 'provider'}
        onCancel={() => show('')}
        footer={null}
        destroyOnHidden
      >
        <Form
          name="provider"
          layout="vertical"
          initialValues={{ baseUrl: 'https://api.openai.com/v1', secretRef: 'CHAT' }}
          onFinish={(body) =>
            run(
              'provider',
              async () => {
                const p = await api<Provider>('model-providers', { body })
                await refresh('model-providers')
                createModel(p.id)
              },
              '提供商已创建',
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
            name="secretRef"
            label="密钥别名"
            rules={[
              {
                required: true,
                pattern: /^[A-Z][A-Z0-9_]{0,62}$/,
                message: '使用大写字母、数字和下划线，以字母开头',
              },
            ]}
          >
            <Input
              prefix={<KeyRound size={15} />}
              onChange={(e) => setAlias(e.target.value)}
              maxLength={63}
            />
          </Form.Item>
          <p className="hint">请勿在这里粘贴 API Key。将它设置为以下后端环境变量的值，再重启后端。</p>
          <div className="env">
            <code>{key}</code>
            <CopyText text={key} />
          </div>
          <Button block type="primary" htmlType="submit" loading={busy === 'provider'}>
            保存并添加模型
          </Button>
        </Form>
      </Modal>
      <Modal
        title="添加模型"
        open={modal === 'model'}
        footer={null}
        destroyOnHidden
        onCancel={() => show('')}
      >
        <Form
          name="model"
          layout="vertical"
          initialValues={{ providerId: provider, timeoutSeconds: 30 }}
          onFinish={(body) =>
            run(
              'model',
              async () => {
                await api('model-profiles', { body })
                await refresh('model-profiles')
                show('')
              },
              '模型已保存',
            )
          }
        >
          <Form.Item name="providerId" label="所属提供商" rules={[{ required: true }]}>
            <Select options={all.map((p) => ({ value: p.id, label: p.name }))} />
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

export function Tools() {
  const tools = useList<Tool>('capabilities')
  const { busy, run } = useAction()
  const [city, setCity] = useState('上海')
  const [result, setResult] = useState('')
  if (tools.isError) return <Fail query={tools} />
  if (tools.isPending) return <Spin />
  const weather = tools.data?.find((t) => t.descriptor.code === 'mock.weather')
  return (
    <>
      <Header title="工具与授权" sub="为 Agent 开启可用工具，并检查调用结果。" />
      <article className="panel tool">
        <div className="row">
          <b className="tile">
            <CloudSun />
          </b>
          <div className="grow">
            <strong>模拟天气</strong>
            <p>mock.weather@1</p>
          </div>
          <Tag color={weather ? 'green' : 'default'}>{weather ? '已授权' : '未授权'}</Tag>
        </div>
        <p>返回指定城市的模拟温度，不访问外部天气服务。每次授权有效期为 1 小时，最多调用 20 次。</p>
        {!weather ? (
          <Button
            type="primary"
            loading={!!busy || tools.isPending}
            onClick={() =>
              run(
                'grant',
                async () => {
                  await api('capabilities/mock-weather/enable', { body: {} })
                  setResult('')
                  await refresh('capabilities')
                },
                '已授权模拟天气',
              )
            }
          >
            授权使用
          </Button>
        ) : (
          <>
            <form
              className="row"
              onSubmit={(e) => {
                e.preventDefault()
                run('test', async () => {
                  setResult('')
                  try {
                    const data = await api<{ output: { city: string; temperatureC: number } }>(
                      `capabilities/${weather.id}/invoke?grantId=${weather.grantId}`,
                      { body: { city }, key: crypto.randomUUID() },
                    )
                    setResult(data.output.city + ' · ' + data.output.temperatureC + ' °C（模拟）')
                  } finally {
                    await refresh('capabilities')
                  }
                })
              }}
            >
              <Input
                aria-label="城市"
                value={city}
                maxLength={80}
                onChange={(e) => setCity(e.target.value)}
              />
              <Button htmlType="submit" type="primary" loading={!!busy} disabled={!city.trim()}>
                试运行
              </Button>
            </form>
            <details>
              <summary>输入与输出 Schema</summary>
              <pre>
                {JSON.stringify(
                  { input: weather.descriptor.inputSchema, output: weather.descriptor.outputSchema },
                  null,
                  2,
                )}
              </pre>
            </details>
          </>
        )}
        {result && <Alert type="success" title={result} />}
      </article>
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
