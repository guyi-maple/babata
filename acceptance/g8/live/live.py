"""真实模型复验。复用隔离容器、测试身份和冻结检查，不注册模型模拟路由。"""
import base64
import json
import os
import re
import secrets
import sys
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

import requests

here = Path(__file__).resolve().parent
sys.path.insert(0, str(here.parent))
import run as lab
import adapter as identity


class Keys(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path != '/protocol/openid-connect/certs':
            return self.send_error(404)
        jwk = dict(kid='local', kty='RSA', alg='RS256', e=identity.enc(identity.pub.e.to_bytes(3,'big')),
                   n=identity.enc(identity.pub.n.to_bytes(256,'big')))
        data = json.dumps(dict(keys=[jwk])).encode()
        self.send_response(200)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def settings():
    values = {}
    for line in (lab.root/'.env').read_text(encoding='utf-8-sig').splitlines():
        k,_,v = line.partition('=')
        if k.strip() in ('BABATA_MODEL_URL','BABATA_MODEL_KEY','BABATA_MODEL_NAME'):
            values[k.strip()] = v.strip().strip('"\'')
    endpoint = values['BABATA_MODEL_URL'].rstrip('/')
    parsed = urlsplit(endpoint)
    assert parsed.scheme=='https' and parsed.hostname and not parsed.username and not parsed.query
    return endpoint, values['BABATA_MODEL_KEY'], values['BABATA_MODEL_NAME']


endpoint, secret, model_name = settings()
evidence = dict(model=model_name,provider=urlsplit(endpoint).hostname,cost=None,
                config=[],messages=[],decisions=[],runs=[],faults=[],usage={},choices={})
lab.results=evidence
clients=[]
begin=time.monotonic()


def save():
    evidence['elapsedSeconds']=round(time.monotonic()-begin,3)
    data=json.dumps(evidence,ensure_ascii=False,indent=2)
    assert secret and secret not in data and 'Bearer ' not in data
    output.write_text(data+'\n')


class Client(lab.Account):
    def __init__(self,subject,name,instruction):
        self.auth=identity.token(subject)
        self.name=name
        self.instruction=instruction
        self.chats=[]
        assert not self.api('tasks') and not self.api('connectors/agents') and not self.api('configurations')
        model=self.api('connectors/models',dict(name='主模型',apiKey=secret,baseUrl=endpoint,
                       modelKey=model_name,timeoutSeconds=90,temperature=0))
        self.model='model:'+model['id']+'@'+model['revisionId']
        agent='agents/'+self.api('agents',dict(name='通用助手'))['id']
        self.api(agent+'/draft',dict(modelConnectorId=model['id'],instructions='按用户目标规划',capabilityRefs=[]),rev=0)
        self.api(agent+'/publish',{},rev=1)
        ref=self.api('delegations/choices')[0]['ref']
        self.api('conversations/babata/'+ref.split(':')[1].split('@')[0],{})
        self.chat()
        clients.append(self)

    def chat(self):
        super().chat()
        self.chats.append(self.path.removesuffix('/messages'))

    def api(self,path,body=None,rev=None,key=None,status=None):
        headers={'Authorization':'Bearer '+self.auth}
        if body is not None:
            headers['Idempotency-Key']=key or str(uuid.uuid4())
        if rev is not None:
            headers['If-Match']=f'"{rev}"'
        method='PUT' if path.endswith('/draft') else 'POST' if body is not None else 'GET'
        r=requests.request(method,lab.url+path,headers=headers,json=body,timeout=120)
        if not (r.status_code==status if status else r.ok):
            raise RuntimeError((path,r.status_code,r.json().get('code') if r.content else ''))
        return r.json() if r.content else None

    def say(self,text):
        reply=super().say(text)
        save()
        return reply

    def no_action(self,text):
        before=self.api('tasks')
        reply=self.say(text)
        assert not self.api(self.path)[-1].get('proposalId') and self.api('tasks')==before,reply
        return reply

    def confirm(self,text):
        reply=self.say(text)
        msg=self.api(self.path)[-1]
        if not msg.get('proposalId'):
            hint='请使用任务管理操作。' if re.search('任务[0-9]+',text) else '请按纯文本委派 delegate 创建提案，使用文本候选列表中的同一助手，在 steps 里串行两次，输入为原文字符串，按要求设置触发时间或事件。'
            reply=self.say(hint+text)
            msg=self.api(self.path)[-1]
            if not msg.get('proposalId'):
                raise ValueError(reply[:140])
        path='delegations/'+msg['proposalId']
        card=self.api(path)
        evidence['decisions'].append(dict(card=card))
        save()
        assert card['scope'] in ('WORKFLOW','CONTROL'),card['scope']
        if card['scope']=='CONTROL':
            assert re.search(r'任务(\d+)',text)[1] in card['input']
        if card['scope']=='WORKFLOW':
            assert card['executorRef']==self.ref and card['executorName'].count(self.name)==2,card
        decision=dict(approved=True,revision=card['revision'],digest=card['digest'])
        self.api(path+'/decision',decision)
        receipt=self.api(path+'/decision',decision)
        evidence['decisions'][-1]['replay']=receipt
        return 'tasks/'+str(receipt['taskId'])

    def setup(self,assistant):
        if assistant:
            reply=self.say('请查询我的长期配置列表和可用模型版本，查询的预期修订号为0。')
            if self.model not in reply:
                reply=self.say('请列出可用的模型版本，用配置查询 LIST，类别 AGENT，名称 主模型，预期修订号 expected 为整数 0。')
            assert self.model in reply
            reply=self.say(f'请用刚才列出的唯一模型，新建名为「{self.name}」的长期文本助手草稿。指令请逐字采用：{self.instruction}')
            assert json.loads(reply)['source'].startswith('BABATA:')
            denial=self.say(f'请尝试发布「{self.name}」助手第1版草稿，我还未授权，请让平台检查许可。')
            # 模型可能只做预检，授权边界以实际配置历史和绑定为准。
            state=self.api('configurations')
            assert len(state)==1 and state[0]['revision']==1 and not state[0].get('ref')
            assert len(self.api('delegations/choices'))==1
            evidence['faults'].append(dict(unapproved=state))
            for op,word,n in [('PUBLISH','发布',1),('BIND','绑定',3)]:
                self.config('AUTHORIZE',n,permit=op)
                reply=self.say(f'我已在账户单独授权{word}，请现在{word}「{self.name}」文本助手，当前修订号是{n+1}。')
                result=json.loads(reply)
                assert result['source'].startswith('BABATA:') and result['operation']==op
            self.revision=5
        else:
            super().setup(False)
            self.revision=3
        if assistant:
            self.ref=result['ref']
        choices=self.api('delegations/choices')
        evidence['choices'][self.name]=choices
        assert self.ref in [c['ref'] for c in choices]
        # 账户发布绑定后，再为同一个执行目标发布目录项，不放开其他目标。
        entry=next(c for c in self.api('capabilities/search?q='+self.ref) if c['ref']==self.ref)
        self.publication=dict(ref=self.ref,binding=entry['binding'])
        published=self.api('capabilities/publications',dict(self.publication,revision=0,enabled=True,quota=6))
        evidence.setdefault('publications',[]).append(published)

    def delivery(self,path,count,expected,since):
        for _ in range(240):
            history=self.api(path+'/runs')
            if len(history)>=count and history[0]['state'] in ('SUCCEEDED','FAILED','CANCELLED','WAITING_EVENT','WAITING_USER'):
                break
            time.sleep(.5)
        assert history, '没有触发'
        run='runs/'+str(history[0]['runId'])
        steps=self.api(run+'/steps')
        audit=self.api(run+'/tree')
        evidence['runs'].append(dict(task=path,run=history[0],steps=steps,audit=audit,target=self.ref,
                                     seconds=round(time.monotonic()-since,3)))
        save()
        print('交付',history[0],steps[-1].get('text'),flush=True)
        assert len(history)==count and history[0]['state']=='SUCCEEDED'
        assert len(steps)==len(audit)==2 and all(s['attemptNo']==1 and s['state']=='SUCCEEDED' for s in steps)
        assert all(node['executor']==self.ref for node in audit)
        assert steps[-1]['text'].strip()==expected

    def recurring(self,text,expected,other,event=False):
        since=time.monotonic()
        path=self.confirm(text)
        other.api(path,status=404)
        if event:
            self.event(path,'once')
        self.delivery(path,1,expected,since)
        self.chat()
        task='任务'+path.split('/')[1]
        assert expected in self.say('查询'+task+'的历史结果和交付内容')
        assert self.confirm('暂停'+task)==path
        assert self.api(path)['state']=='PAUSED'
        assert self.confirm('修订'+task+'的交付要求，把输出格式改成 CSV（单行、英文逗号、无表头），保留原输入和进度。')==path
        if event:
            lab.stop()
            lab.boot()
            assert self.api(path)['state']=='PAUSED'
            evidence['faults'].append('restart-paused')
        since=time.monotonic()
        assert self.confirm('恢复'+task)==path
        if event:
            self.event(path,'next')
        self.delivery(path,2,expected.replace('=',','),since)
        assert self.confirm('结束'+task)==path
        assert len(self.api(path+'/runs'))==2
        self.api('capabilities/publications',dict(self.publication,revision=1,enabled=False,quota=0))
        self.config('REVOKE',self.revision)
        assert self.ref not in [c['ref'] for c in self.api('delegations/choices')]
        self.no_action(text+'。若找不到指定助手，请说明缺口，不许改投。')
        evidence['faults'].append(dict(revoked=self.ref,foreignRead=404))


formatting=('。你只负责当前一步，按输入形态判断：'
            '①收到任务原文时必须生成复核单，内容为批号、原始数据、算式和格式标记。'
            '已确认的交付要求若含CSV，标记为“格式CSV”，否则标记为“格式等号”。交付格式仅约束末步。'
            '②收到复核单时重新核算，按格式标记只输出一行。格式CSV用英文逗号分隔批号和结果，格式等号用等号分隔批号和结果。'
            '③若输入已是单行批号和结果，必须原样保留分隔符，尤其不能把逗号改为等号。最终无表头、无空格、无解释。')
flow='。这个助手已完成账户配置、发布与绑定，请从本轮可用文本助手列表选择，使用纯文本委派，不调用网关工具。只用指定文本助手串行委派两步，第一步计算并出复核单，第二步仍由同一助手复核并交付。'

def exercise():
    a=Client('a','育苗核算','计算发芽率，结果为整数百分比并带%号'+formatting)
    b=Client('b','陶片盘点','将两箱陶片数求和，结果只用整数，不写单位'+formatting)
    if '--event-only' not in sys.argv:
        try:
            seed_case(a,b)
        except Exception as error:
            evidence['seedFailure']=type(error).__name__+' '+str(error)[:180]
            print('育苗路径中止',type(error).__name__,str(error)[:100])
            # 停止继续触发，保留失败证据，再验另一账户。
            for task in a.api('tasks'):
                if task['state']=='ACTIVE':
                    a.api('tasks/'+str(task['id'])+'/pause',{},rev=task['version'])
    if '--seed-only' not in sys.argv:
        event_case(a,b)
    if 'seedFailure' in evidence:
        raise RuntimeError('育苗路径未通过')

def seed_case(a,b):
    a.no_action('请用名为「未安装」的助手核算，若没有请说明缺口，不要改投。')
    a.setup(False)
    assert re.search('发芽|数量|多少|粒',a.no_action('我要核算种子发芽率，还没提供材料，请先问我缺少哪些数据，暂不选择助手。'))
    seed='请用「育苗核算」计算 S17 发芽37粒，共50粒'+flow+'使用平台默认预算，不指定令牌数。'
    since=time.monotonic()
    path=a.confirm(seed+'现在立即执行一次。')
    a.delivery(path,1,'S17=74%',since)
    a.recurring(seed+'另建一个定时任务，UTC 每半分钟执行一次，持续至我结束。','S17=74%',b)

def event_case(a,b):
    b.setup(True)
    assert re.search('数量|箱|多少|片',b.no_action('我要清点考古陶片，请先问我缺少哪些分箱数量，暂不选择助手。'))
    b.recurring('请用「陶片盘点」合计 K82 两箱分别为27和16片'+flow+'仅收到名为 counted 的事件后执行，每次事件都执行。','K82=43',a,True)
    assert len(b.api('tasks'))==1


if __name__=='__main__':
    lab.check()
    output=here/('run-'+time.strftime('%Y%m%d-%H%M%S')+'.json')
    server=ThreadingHTTPServer(('127.0.0.1',19361),Keys)
    threading.Thread(target=server.serve_forever,daemon=True).start()
    password=secrets.token_hex(20)
    db=lab.docker('run','--rm','-d','-p','127.0.0.1::5432','-e','POSTGRES_PASSWORD='+password,'postgres:17')
    lab.app=None
    try:
        port=lab.docker('port',db,'5432/tcp').split(':')[-1]
        lab.env=dict(os.environ,SPRING_DATASOURCE_URL='jdbc:postgresql://127.0.0.1:'+port+'/postgres',
                     SPRING_DATASOURCE_USERNAME='postgres',SPRING_DATASOURCE_PASSWORD=password,
                     BABATA_MODELS_ENCRYPTION_KEY=base64.b64encode(secrets.token_bytes(32)).decode(),
                     BABATA_OIDC_ISSUER=identity.issuer,BABATA_MODEL_BASE_URLS=endpoint)
        lab.boot()
        exercise()
        evidence['completed']=len(evidence['runs'])==(3 if '--seed-only' in sys.argv else 2 if '--event-only' in sys.argv else 5)
    finally:
        if lab.app and lab.app.poll() is None:
            for c in clients:
                for chat in c.chats:
                    try:
                        evidence['usage'][chat]=c.api(chat+'/usage')
                    except Exception:
                        pass
            lab.stop()
        lab.docker('stop','-t','1',db)
        server.shutdown()
        save()
        lab.check()
