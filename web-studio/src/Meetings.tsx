import { useState } from 'react'
import { Button, Checkbox, Form, Input, InputNumber, Modal, Popconfirm, Select, Space, Spin, Tag } from 'antd'
import { api, refresh, useList } from './api'
import { Fail, Header, time, useAction } from './ui'
import type { Go } from './Workspace'
import './devices.css'

type Phone = { id: string; name: string; scope: string; allowed: boolean; declared: boolean; state: string }
type Meeting = {
  id: string; runId: string; publicationId: string; phase: string; live: boolean; participants: string
  retentionUntil: string; startedAt?: string; artifactId?: string; url?: string; documentId?: string
  notes?: string; folders: string[]; target?: string
  segments: { id: number; startMs: number; speaker: string; text: string }[]
}
const phases: Record<string,string> = {
  REQUESTED:'等待手机连接', USER_ACTION_REQUIRED:'请在手机确认', RECORDING:'录音中', UPLOADING:'正在上传',
  ASR:'正在转写', ASR_FAILED:'转写失败，可从当前分段重试', NOTES:'生成纪要中', NOTES_FAILED:'纪要校验或生成失败，可复用转写重试',
  REVIEW:'待核对', PENDING:'待审批', PUBLISH:'等待发布', PUBLISHING:'发布中', PUBLISHED:'已发布',
  UNKNOWN_EFFECT:'发布结果未知，请核对飞书目录，勿重复发布', EXPIRED:'请求已超时', CANCELLED:'已取消', FAILED:'手机录音失败',
}

export default function Meetings({go}:{go:Go}) {
  const phones = useList<Phone>('devices',4000)
  const meetings = useList<Meeting>('meetings',2500)
  const [open,setOpen] = useState(false)
  const {busy,run} = useAction()
  if (phones.isError) return <Fail query={phones}/>
  if (meetings.isError) return <Fail query={meetings}/>
  if (!phones.data || !meetings.data) return <Spin/>
  const available = phones.data.filter(p => p.scope === 'meeting.record@1' && p.allowed && p.declared && p.state !== 'REVOKED')
  return <>
    <Header title="会议纪要" sub="录音仅本人可见。请先取得参与者同意，手机确认后才开始录音。">
      <Button type="primary" onClick={() => available.length ? setOpen(true) : go('devices')}>
        {available.length ? '请求录音' : '配对或授权手机'}
      </Button>
    </Header>
    {!meetings.data.length && <p className="empty">录音上传完成后，可在这里核对原文、编辑纪要并送审。</p>}
    {meetings.data.map(m => <MeetingCard key={m.id} m={m} go={go}/>)}
    <Modal open={open} title="请求手机录音" footer={null} destroyOnHidden onCancel={() => setOpen(false)}>
      <Form layout="vertical" initialValues={{deviceId:available[0]?.id,days:7}} onFinish={values => run('create',async () => {
        await api('meetings',{body:values})
        setOpen(false)
        await refresh('meetings','tasks')
      })}>
        <Form.Item name="deviceId" label="手机" rules={[{required:true}]}>
          <Select options={available.map(p=>({value:p.id,label:p.name+(p.state==='ONLINE'?' · 在线':' · 离线等待')}))}/>
        </Form.Item>
        <Form.Item name="participants" label="参与者"><Input maxLength={500} placeholder="待确认"/></Form.Item>
        <Form.Item name="days" label="音频与转写保留天数"><InputNumber min={1} max={30} precision={0}/></Form.Item>
        <Form.Item name="live" valuePropName="checked"><Checkbox>启用真实转写、纪要和飞书发布（默认使用模拟结果）</Checkbox></Form.Item>
        <Form.Item noStyle shouldUpdate>{({getFieldValue})=>getFieldValue('live') &&
          <Form.Item name="consent" valuePropName="checked" rules={[{validator:(_,v)=>v?Promise.resolve():Promise.reject(new Error('需要数据授权'))}]}>
            <Checkbox>允许将音频和转写发送给已配置的服务，可能计费。发布另行审批。</Checkbox>
          </Form.Item>}</Form.Item>
        <Button type="primary" htmlType="submit" loading={!!busy}>发送请求</Button>
      </Form>
    </Modal>
  </>
}

type Notes = {
  title:string; summary:string; decisions:string[]; openQuestions:string[]; evidenceSegments:number[]
  actionItems:{text:string;owner:string|null;dueDate:string|null}[]
}

function Minutes({value, change, readOnly, segments}:{
  value:string; change:(text:string)=>void; readOnly:boolean; segments:Meeting['segments']
}) {
  const n:Notes=JSON.parse(value)
  const update=(patch:Partial<Notes>)=>change(JSON.stringify({...n,...patch}))
  return <div style={{display:'grid',gap:10,minWidth:0}}>
    <label>标题<Input readOnly={readOnly} value={n.title} onChange={e=>update({title:e.target.value})}/></label>
    <label>摘要<Input.TextArea readOnly={readOnly} autoSize value={n.summary} onChange={e=>update({summary:e.target.value})}/></label>
    <label>决议（每行一条）<Input.TextArea readOnly={readOnly} autoSize value={n.decisions.join('\n')}
      onChange={e=>update({decisions:e.target.value.split('\n')})}/></label>
    {n.actionItems.map((item,i)=><div key={i}>
      <label>待办 {i+1}<Input readOnly={readOnly} value={item.text}
        onChange={e=>update({actionItems:n.actionItems.map((v,j)=>j===i?{...v,text:e.target.value}:v)})}/></label>
      <small>{item.owner || '负责人待定'} · {item.dueDate || '日期待定'}</small>
    </div>)}
    <label>待确认问题<Input.TextArea readOnly={readOnly} autoSize value={n.openQuestions.join('\n')}
      onChange={e=>update({openQuestions:e.target.value.split('\n')})}/></label>
    <Select mode="multiple" aria-label="原文依据" disabled={readOnly} value={n.evidenceSegments}
      options={segments.map(s=>({value:s.id,label:'依据 #'+s.id+' · '+s.startMs/1000+' 秒'}))}
      onChange={evidenceSegments=>update({evidenceSegments})}/>
  </div>
}

function MeetingCard({m,go}:{m:Meeting;go:Go}) {
  const {busy,run} = useAction()
  const [notes,edit] = useState<string>()
  const [target,choose] = useState<string>()
  const [doc,setDoc] = useState('')
  const folder = target || m.target || m.folders[0]
  const act = (action:string,body:unknown={}) => run(action,async () => {
    const result = await api<{runId?:string;url?:string}>('meetings/'+m.id+'/'+action,{body})
    if (result.url) window.location.assign(result.url)
    await refresh('meetings','tasks','approvals')
    if (result.runId) go('approvals','run-'+result.runId)
  })
  return <article className="panel device" style={{marginBottom:16,overflowWrap:'anywhere'}}>
    <Space wrap><strong>{m.participants || '待确认'}</strong><Tag color={m.live?'orange':'blue'}>{m.live?'真实':'模拟'}</Tag>
      <span role="status">{phases[m.phase] || m.phase}</span></Space>
    <p>{m.startedAt && time(m.startedAt)+' · '}保留至 {time(m.retentionUntil)}</p>
    {!!m.segments.length && <details><summary>转写原文与证据（{m.segments.length} 段）</summary>
      {m.segments.map(s=><p key={s.id}>#{s.id} · {s.startMs/1000} 秒 · {s.speaker}　{s.text}</p>)}</details>}
    {m.notes && <><h3>纪要预览</h3>
      <Minutes readOnly={!['REVIEW','PENDING'].includes(m.phase)} segments={m.segments}
        value={notes ?? m.notes} change={edit}/>
      {['REVIEW','PENDING'].includes(m.phase) && <Space wrap style={{marginBlock:12}}>
        <Select aria-label="目标目录" value={folder} placeholder="请选择飞书目录" style={{minWidth:180}}
          onChange={choose} options={m.folders.map(value=>({value,label:value}))}/>
        <Button type="primary" disabled={!folder || !!busy} onClick={()=>act('submit',{notes:notes ?? m.notes,target:folder})}>
          {m.phase==='PENDING'?'重新送审并作废旧审批':'提交审批'}</Button>
        {m.phase==='PENDING' && <Button onClick={()=>go('approvals','run-'+m.publicationId)}>查看审批</Button>}
      </Space>}</>}
    {m.phase==='UNKNOWN_EFFECT' && <Space wrap>
      <Input placeholder="核对目录后输入文档 ID" value={doc} onChange={e=>setDoc(e.target.value)}/>
      <Button disabled={!doc} onClick={()=>act('confirm',{documentId:doc})}>核验正文</Button>
    </Space>}
    <Space wrap style={{marginTop:12}}>
      <Button onClick={()=>go('tasks','run-'+m.runId)}>运行详情</Button>
      {m.artifactId && <Button onClick={()=>act('download')}>下载音频</Button>}
      {m.phase.endsWith('_FAILED') && <Button onClick={()=>act('retry')}>重试当前步骤</Button>}
      {m.url && (m.live?<a href={m.url} target="_blank" rel="noreferrer">打开飞书文档</a>:<span>模拟回执 {m.documentId}</span>)}
      {['REQUESTED','USER_ACTION_REQUIRED','RECORDING','UPLOADING','ASR','NOTES','PENDING'].includes(m.phase) &&
        <Popconfirm title="确认取消任务？离线手机需本机停止。" onConfirm={()=>act('cancel')}><Button>取消任务</Button></Popconfirm>}
      {!['PUBLISHING','UNKNOWN_EFFECT'].includes(m.phase) && <Popconfirm title="删除平台录音和会议记录？审批审计和外部文档保留。" onConfirm={()=>act('delete')}>
        <Button danger>删除</Button></Popconfirm>}
    </Space>
  </article>
}
