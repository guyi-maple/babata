import { Button, Input, InputNumber, Select } from 'antd'
import type { WorkflowNodeJSON, WorkflowEdgeJSON } from '@flowgram.ai/free-layout-editor'
import { Bind, Field, Fields, Options, Reference, Value, type Choices } from './FlowControls'
import {
  constant,
  defaults,
  empty,
  literal,
  loopResults,
  withResults,
  rename,
  modelFields,
  scalar,
  sources,
  unique,
  type Binding,
} from './flowFields.ts'

type Props = {
  enter: () => void
  outer: Choices
  node: WorkflowNodeJSON
  nodes: WorkflowNodeJSON[]
  links: WorkflowEdgeJSON[]
  update: (node: WorkflowNodeJSON) => void
  route: (key: string, target?: string) => void
}
type Settings = { data: any; patch: (data: any) => void; choices: Choices }
function Http({ data, patch, choices }: Settings) {
  const { api, timeout, body } = data
  const type = body.bodyType
  const form = type === 'form-data' ? 'formData' : 'xWwwFormUrlencoded'
  let parsed
  if (type === 'JSON') {
    try {
      parsed = JSON.parse(body.json.content)
    } catch {
      /* 无法无损解析时保留旧模板 */
    }
  }
  return (
    <>
      <Field label="请求方法" hint="GET 和 HEAD 不发送请求体。">
        <Options
          label="请求方法"
          value={api.method}
          options={Object.fromEntries(
            ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS'].map((k) => [k, k]),
          )}
          onChange={(method) => patch({ api: { ...api, method } })}
        />
      </Field>
      <Field label="请求地址（必填）" hint="仅可访问已获准的来源。可用 {{start_0.text}} 引用变量。">
        <Input
          aria-label="请求地址"
          placeholder="https://api.example.com/search"
          value={api.url?.content}
          onChange={(e) => patch({ api: { ...api, url: literal(e.target.value) } })}
        />
      </Field>
      <Fields
        {...{ data, patch, choices }}
        section="params"
        title="查询参数"
        hint="追加到网址的键值对，例如 page 和页码。"
        mapped
      />
      <Fields
        {...{ data, patch, choices }}
        section="headers"
        title="请求头"
        hint="随请求发送的元数据，例如 Accept。请勿保存密钥。"
        mapped
      />
      {!['GET', 'HEAD'].includes(api.method) && (
        <>
          <Field label="请求体格式" hint="按目标接口要求选择发送数据的方式。">
            <Options
              label="请求体格式"
              value={type}
              options={{
                none: '无请求体',
                JSON: '结构化数据',
                'form-data': '多部分表单',
                'x-www-form-urlencoded': '网址编码表单',
                'raw-text': '纯文本',
                binary: '二进制文本',
              }}
              onChange={(bodyType) =>
                patch({
                  body: {
                    ...body,
                    bodyType,
                    ...(bodyType === 'JSON'
                      ? { json: literal('{}') }
                      : bodyType === 'raw-text'
                        ? { json: literal('') }
                        : {}),
                  },
                })
              }
            />
          </Field>
          {type === 'JSON' &&
            (parsed === undefined ? (
              <p>
                已有动态模板无法拆分，原值会保留。
                <Button onClick={() => patch({ body: { ...body, json: literal('{}') } })}>
                  改用属性表单
                </Button>
              </p>
            ) : (
              <Value
                label="请求体"
                schema={scalar(parsed)}
                value={parsed}
                onChange={(v) => patch({ body: { ...body, json: literal(JSON.stringify(v)) } })}
              />
            ))}
          {['form-data', 'x-www-form-urlencoded'].includes(type) && (
            <Fields
              data={body}
              section={form}
              title="表单字段"
              hint="每行提供字段名称和要发送的值。"
              choices={choices}
              mapped
              patch={(v) => patch({ body: { ...body, ...v } })}
            />
          )}
          {['raw-text', 'binary'].includes(type) && (
            <Field label="发送内容" hint="发送原始文本，支持变量模板。">
              <Input
                aria-label="发送内容"
                value={body[type === 'binary' ? 'binary' : 'json']?.content}
                onChange={(e) =>
                  patch({
                    body: { ...body, [type === 'binary' ? 'binary' : 'json']: literal(e.target.value) },
                  })
                }
              />
            </Field>
          )}
        </>
      )}
      <Field label="超时（毫秒）" hint="超过此时间会中止请求。">
        <InputNumber
          aria-label="超时"
          min={1}
          precision={0}
          value={timeout.timeout}
          onChange={(v) => patch({ timeout: { ...timeout, timeout: v ?? 10000 } })}
        />
      </Field>
      <Field label="重试次数" hint="网络异常后的额外尝试次数。写入操作建议设为 0，以免重复提交。">
        <InputNumber
          aria-label="重试次数"
          min={0}
          precision={0}
          value={timeout.retryTimes}
          onChange={(v) => patch({ timeout: { ...timeout, retryTimes: v ?? 0 } })}
        />
      </Field>
      <small>输出 body 为响应文本，statusCode 为状态码，headers 为响应头。</small>
    </>
  )
}
type Rule = { key: string; value: { left: Binding; operator: string; right?: Binding } }
function Conditions({ data, patch, choices, node, nodes, links, route }: Settings & Props) {
  const rules: Rule[] = data.conditions
  function target(key: string) {
    return (
      <Field
        label={key === 'else' ? '否则前往' : '满足时前往'}
        hint={key === 'else' ? '所有规则都未命中时走这条分支。' : undefined}
      >
        <Select
          aria-label={'分支 ' + key}
          allowClear
          placeholder="选择后续节点"
          value={links.find((e) => e.sourceNodeID === node.id && e.sourcePortID === key)?.targetNodeID}
          options={nodes
            .filter((n) => n.id !== node.id && n.type !== 'start' && n.type !== 'block-start')
            .map((n) => ({ value: n.id, label: n.id }))}
          onChange={(v) => route(key, v)}
        />
      </Field>
    )
  }
  return (
    <Field label="条件分支" hint="从上到下判断，只执行第一条匹配的分支。每个分支请选择不同的后续节点。">
      {rules.map(({ key, value }, i) => {
        const schema = choices.find((o) => o.value === JSON.stringify(value.left?.content))?.schema ?? {
          type: 'string',
        }
        const t = schema.type
        const operators: Record<string, string> = { is_empty: '为空', is_not_empty: '不为空' }
        if (!['array', 'object'].includes(t))
          Object.assign(operators, { eq: '等于', neq: '不等于', in: '属于列表', nin: '不属于列表' })
        if (t === 'string') Object.assign(operators, { contains: '包含', not_contains: '不包含' })
        if (t === 'boolean') Object.assign(operators, { is_true: '为真', is_false: '为假' })
        if (['number', 'integer'].includes(t))
          Object.assign(operators, { gt: '大于', gte: '大于等于', lt: '小于', lte: '小于等于' })
        const set = (v: object) =>
          patch({ conditions: rules.map((r) => (r.key === key ? { ...r, value: { ...value, ...v } } : r)) })
        return (
          <div key={key} className="wfBox">
            <strong>规则 {i + 1}</strong>
            <Reference
              label="判断字段"
              choices={choices}
              value={value.left}
              update={(left) => set({ left, operator: 'is_not_empty', right: undefined })}
            />
            <Options
              label="比较方式"
              value={value.operator}
              options={operators}
              onChange={(operator) =>
                set({
                  operator,
                  right: operator.startsWith('is_')
                    ? undefined
                    : constant(['in', 'nin'].includes(operator) ? [] : empty(t)),
                })
              }
            />
            {!value.operator.startsWith('is_') && (
              <Field label="比较值">
                <Bind
                  label="比较值"
                  choices={choices}
                  value={value.right}
                  schema={['in', 'nin'].includes(value.operator) ? { type: 'array', items: schema } : schema}
                  update={(right) => set({ right })}
                />
              </Field>
            )}
            {target(key)}
            <Button
              danger
              disabled={links.some((e) => e.sourceNodeID === node.id && e.sourcePortID === key)}
              onClick={() => patch({ conditions: rules.filter((r) => r.key !== key) })}
            >
              删除规则（需先断开）
            </Button>
          </div>
        )
      })}
      <Button
        onClick={() =>
          patch({
            conditions: [
              ...rules,
              {
                key: unique(Object.fromEntries(rules.map((r) => [r.key, true])), 'if_'),
                value: { left: { type: 'ref', content: [] }, operator: 'is_not_empty' },
              },
            ],
          })
        }
      >
        添加规则
      </Button>
      {target('else')}
    </Field>
  )
}
function Loop({ node, update, data, choices, enter }: Settings & Props) {
  const arrays = choices.filter((c) => c.schema.type === 'array')
  const outputs: Record<string, Binding> = data.loopOutputs ?? {}
  const results = loopResults(node, choices)
  function setOutputs(next: Record<string, Binding>) {
    update(withResults(node, choices, next))
  }
  return (
    <>
      <Field label="遍历列表（必填）" hint="每一项执行一次循环体。请先在上游定义列表输出。">
        <Reference
          label="遍历列表"
          choices={arrays}
          value={data.loopFor}
          update={(loopFor) => update(withResults({ ...node, data: { ...data, loopFor } }, choices, outputs))}
        />
      </Field>
      <Button type="primary" onClick={enter}>
        编辑循环体
      </Button>
      <small>在循环体内添加节点并连线。参数可以引用当前项、当前序号和外层输出。</small>
      <Field
        label="汇总结果"
        hint="每轮收集一次指定的值，按顺序组成列表供后续节点使用。跳过或中止的轮次不会计入。"
      >
        {Object.entries(outputs).map(([key, value]) => (
          <div key={key} className="wfBox">
            <div className="wfRow">
              <Input
                aria-label={'汇总字段名 ' + key}
                defaultValue={key}
                onBlur={(e) => {
                  const name = e.target.value.trim()
                  if (name && !Object.hasOwn(outputs, name)) setOutputs(rename(outputs, key, name))
                  else e.target.value = key
                }}
              />
              <Button danger onClick={() => setOutputs(rename(outputs, key, ''))}>
                移除
              </Button>
            </div>
            <Reference
              label={'汇总来源 ' + key}
              value={value}
              choices={results}
              update={(ref) => setOutputs({ ...outputs, [key]: ref })}
            />
          </div>
        ))}
        <Button
          type="dashed"
          onClick={() =>
            setOutputs({
              ...outputs,
              [unique(outputs, 'result')]: { type: 'ref', content: [node.id + '_locals', 'item'] },
            })
          }
        >
          添加汇总字段
        </Button>
      </Field>
    </>
  )
}
export function NodeParameters(props: Props) {
  const { node, update, nodes } = props
  const type = String(node.type)
  const data = { ...defaults(type), ...node.data }
  const choices = [...props.outer, ...sources(nodes, node.id)]
  const patch = (v: object) => update({ ...node, data: { ...data, ...v } })
  const settings = { data, choices, patch }
  switch (type) {
    case 'block-start':
      return <p>每轮从这里开始。连接要执行的第一个节点，在参数中选择当前项或当前序号。</p>
    case 'block-end':
      return <p>本轮完成，汇总所选字段后进入下一轮。</p>
    case 'break':
      return <p>立即结束整个循环，保留之前轮次的结果。</p>
    case 'continue':
      return <p>不收集本轮的结果，直接处理下一项。</p>
    case 'start':
      return (
        <Fields
          {...settings}
          section="outputs"
          title="运行参数"
          hint="定义启动工作流时填写的字段名、类型和用途。下游节点可引用这些值。"
          start
        />
      )
    case 'end':
      return (
        <Fields
          {...settings}
          section="inputs"
          title="返回字段"
          hint="字段名将出现在运行结果中。选择上游输出或填写固定值。"
          mapped
        />
      )
    case 'code':
      return (
        <>
          <Fields
            {...settings}
            section="inputs"
            title="输入参数"
            hint="通过 params.字段名 读取值。引用来源应先于当前节点执行。"
            mapped
          />
          <Field
            label="JavaScript 脚本"
            hint="使用 async function main({ params })，返回对象的字段名应与输出一致。"
          >
            <Input.TextArea
              aria-label="节点脚本"
              spellCheck={false}
              rows={7}
              value={data.script?.content}
              onChange={(e) =>
                patch({ script: { language: 'javascript', ...data.script, content: e.target.value } })
              }
            />
          </Field>
          <Fields
            {...settings}
            section="outputs"
            title="输出字段"
            hint="声明脚本返回的字段和类型，供下游选择。"
          />
        </>
      )
    case 'http':
      return <Http {...settings} />
    case 'condition':
      return <Conditions {...props} {...settings} />
    case 'loop':
      return <Loop {...props} {...settings} />
    case 'llm':
      return (
        <>
          {Object.entries(modelFields).map(([k, [label, hint]]) => (
            <Field key={k} label={label + (k === 'systemPrompt' ? '' : '（必填）')} hint={hint}>
              <Bind
                label={label}
                schema={{ type: k === 'temperature' ? 'number' : 'string' }}
                choices={choices}
                value={data.inputsValues?.[k]}
                multi={k === 'prompt' || k === 'systemPrompt'}
                update={(v) =>
                  patch({
                    inputs: {
                      ...data.inputs,
                      properties: {
                        ...data.inputs?.properties,
                        [k]: { type: k === 'temperature' ? 'number' : 'string' },
                      },
                    },
                    inputsValues: { ...data.inputsValues, [k]: v },
                  })
                }
              />
            </Field>
          ))}
          <small>输出 result 为模型回答。</small>
        </>
      )
    default:
      return <p>此节点暂无可配置表单，原有参数将保留。</p>
  }
}
