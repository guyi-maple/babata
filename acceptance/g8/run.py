"""用冻结 JAR、临时数据库和合成身份执行，失败时仅输出已脱敏的测试数据。"""
import json
import os
import secrets
import socket
import subprocess as sp
import sys
import threading
import time
import uuid
from http.server import ThreadingHTTPServer
from pathlib import Path
import requests
import adapter

here=Path(__file__).resolve().parent
root=here.parents[1]
log=Path('/tmp/babata-g8/app.log')
results=dict(model='scripted',cost=None,config=[],messages=[],runs=[],faults=[],choices=adapter.catalogs,calls=adapter.calls)
start=time.monotonic()

def check():
    sp.run([sys.executable,here/'freeze.py'],check=True)

def docker(*args):
    return sp.check_output(['docker',*args],text=True).strip()

def boot():
    global app
    app=sp.Popen([os.environ['JAVA_HOME']+'/bin/java','-jar',root/'application/target/application-1.0-SNAPSHOT.jar',
                  '--server.address=127.0.0.1','--server.port=19362','--babata.tasks.poll-ms=300'],
                 env=env,stdout=log.open('a'),stderr=sp.STDOUT)
    for _ in range(100):
        if app.poll() is not None:
            raise RuntimeError('启动失败，检查本地日志')
        try:
            if requests.get(url+'tasks',timeout=2).status_code==401:
                return
        except requests.RequestException:
            pass
        time.sleep(.4)
    raise TimeoutError()

def stop():
    app.terminate()
    app.wait(30)

url='http://127.0.0.1:19362/api/v1/'

class Account:
    def __init__(self,subject,name,instruction):
        self.auth=adapter.token(subject)
        self.name=name
        self.instruction=instruction
        assert not self.api('tasks') and not self.api('connectors/agents') and not self.api('configurations')
        model=self.api('connectors/models',dict(name='local',apiKey=secrets.token_hex(20),baseUrl=adapter.issuer+'/v1',modelKey='local'))
        self.model='model:'+model['id']+'@'+model['revisionId']
        agent='agents/'+self.api('agents',dict(name='通用助手'))['id']
        self.api(agent+'/draft',dict(modelConnectorId=model['id'],instructions='按用户目标规划',capabilityRefs=[]),rev=0)
        self.api(agent+'/publish',{},rev=1)
        ref=self.api('delegations/choices')[0]['ref']
        self.api('conversations/babata/'+ref.split(':')[1].split('@')[0],{})
        self.chat()

    def api(self,path,body=None,rev=None,key=None,status=None):
        headers={'Authorization':'Bearer '+self.auth}
        if body is not None:
            headers['Idempotency-Key']=key or str(uuid.uuid4())
        if rev is not None:
            headers['If-Match']=f'"{rev}"'
        method='PUT' if path.endswith('/draft') else 'POST' if body is not None else 'GET'
        r=requests.request(method,url+path,headers=headers,json=body,timeout=45)
        assert (r.status_code==status if status else r.ok),(path,r.status_code,r.text[:300])
        return r.json() if r.content else None

    def chat(self):
        self.path='conversations/'+self.api('conversations',{})['id']+'/messages'

    def say(self,text):
        reply=self.api(self.path,dict(text=text))['payload']
        print(self.name,text,reply[:100],flush=True)
        results['messages'].append(dict(chat=self.path.split('/')[1],text=text,reply=reply))
        return reply

    def confirm(self,text):
        reply=self.say(text)
        assert '确认' in reply or '提案' in reply,reply
        path='delegations/'+self.api(self.path)[-1]['proposalId']
        card=self.api(path)
        decision=dict(approved=True,revision=card['revision'],digest=card['digest'])
        # 模拟提交成功后丢失响应，只从第二次提交恢复任务编号。
        self.api(path+'/decision',decision)
        receipt=self.api(path+'/decision',decision)
        return 'tasks/'+str(receipt['taskId'])

    def config(self,op,n,**kw):
        request=dict(kind='AGENT',name=self.name,operation=op,expected=n,**kw)
        result=self.api('configurations',request)
        results['config'].append(dict(command=request,receipt=result))
        return result

    def setup(self,assistant):
        if assistant:
            assert self.model in self.say("列出可用的模型版本")
            reply=self.say(f'请为我建立「{self.name}」助手，要求是「{self.instruction}」')
            assert json.loads(reply)['source'].startswith('BABATA:')
            assert json.loads(self.say(f'请发布「{self.name}」第1版'))['status']=='NEEDS_PERMISSION'
            for op,word,n in [('PUBLISH','发布',1),('BIND','绑定',3)]:
                self.config('AUTHORIZE',n,permit=op)
                result=json.loads(self.say(f'请{word}「{self.name}」第{n+1}版'))
                assert result['source'].startswith('BABATA:')
            self.revision=5
        else:
            self.config('DRAFT',0,body=dict(model=self.model,instructions=self.instruction))
            self.config('PUBLISH',1)
            result=self.config('BIND',2)
            self.revision=3
        self.ref=result['ref']
        print(self.api('delegations/choices'),flush=True)

    def delivery(self,path,count,expected,begin):
        # 不使用会话客户端推动执行，仅读取后台运行和最终证据。
        for _ in range(100):
            history=self.api(path+'/runs')
            if len(history)>=count and history[0]['state'] in ('SUCCEEDED','FAILED','CANCELLED'):
                break
            time.sleep(.5)
        assert len(history)==count and history[0]['state']=='SUCCEEDED',history
        run='runs/'+str(history[0]['runId'])
        steps=self.api(run+'/steps')
        audit=self.api(run+'/tree')
        print('delivery',steps,str(audit)[:400],flush=True)
        assert len(steps)==2 and all(s['attemptNo']==1 and s['state']=='SUCCEEDED' for s in steps)
        assert steps[-1]['text']==expected and audit
        results['runs'].append(dict(task=path,run=history[0],steps=steps,audit=audit,target=self.ref,
                                    seconds=round(time.monotonic()-begin,3)))

    def event(self,path,key):
        body=dict(event='counted')
        first=self.api(path+'/events',body,key=key)
        assert first==self.api(path+'/events',body,key=key)
        results['faults'].append(dict(replayed=key,receipt=first))

    def recurring(self,text,expected,other,event=False):
        begin=time.monotonic()
        path=self.confirm(text)
        assert adapter.catalogs[-1]['selected']==[self.ref],adapter.catalogs
        other.api(path,status=404)
        if event:
            self.event(path,'once')
        self.delivery(path,1,expected,begin)
        self.chat()
        task='任务'+path.split('/')[1]
        assert expected in self.say('查一下'+task+'的历史结果')
        assert self.confirm('暂停'+task)==path
        assert self.api(path)['state']=='PAUSED'
        assert self.confirm('把'+task+'的格式改为CSV')==path
        if event:
            stop()
            boot()
            assert self.api(path)['state']=='PAUSED'
            results['faults'].append('restart-paused')
        begin=time.monotonic()
        assert self.confirm('恢复'+task)==path
        if event:
            self.event(path,'next')
        self.delivery(path,2,expected.replace('=',','),begin)
        assert self.confirm('结束'+task)==path
        assert len(self.api(path+'/runs'))==2
        self.config('REVOKE',self.revision)
        assert self.ref not in [c['ref'] for c in self.api('delegations/choices')]
        assert '缺少' in self.say(text)
        results['faults'].append(dict(revoked=self.ref,foreignRead=404))

def exercise():
    a=Account('a','育苗核算','计算发芽百分比并复核，按批号输出')
    b=Account('b','陶片盘点','将两箱数量求和并复核，按批号输出')
    assert '缺少' in a.say('请使用「未安装」核算')
    a.setup(False)
    b.setup(True)
    assert '数量' in a.say('帮我统计种子发芽率')
    seed='请用「育苗核算」计算并复核 S17 发芽37粒，共50粒'
    begin=time.monotonic()
    path=a.confirm(seed+'，立即试算一次')
    assert adapter.catalogs[-1]['selected']==[a.ref]
    a.delivery(path,1,'S17=74%',begin)
    a.recurring(seed+'，UTC 每半分钟执行', 'S17=74%',b)
    assert '数量' in b.say('帮我清点考古陶片')
    b.recurring('请用「陶片盘点」合计并复核 K82 两箱分别为27和16片，收到 counted 事件执行','K82=43',a,True)
    assert len(adapter.calls)==10 and len(results['runs'])==5
    assert len(a.api('tasks'))==2 and len(b.api('tasks'))==1

if __name__=='__main__':
    check()
    server=ThreadingHTTPServer(('127.0.0.1',19361),adapter.Handler)
    threading.Thread(target=server.serve_forever,daemon=True).start()
    secret=secrets.token_hex(20)
    db=docker('run','--rm','-d','-p','127.0.0.1::5432','-e','POSTGRES_PASSWORD='+secret,'postgres:17')
    app=None
    try:
        port=docker('port',db,'5432/tcp').split(':')[-1]
        env=dict(os.environ,SPRING_DATASOURCE_URL='jdbc:postgresql://127.0.0.1:'+port+'/postgres',
                 SPRING_DATASOURCE_USERNAME='postgres',SPRING_DATASOURCE_PASSWORD=secret,
                 BABATA_OIDC_ISSUER=adapter.issuer,BABATA_MODEL_BASE_URLS=adapter.issuer+'/v1')
        boot()
        exercise()
        check()
        results['elapsedSeconds']=round(time.monotonic()-start,3)
        (here/'evidence.json').write_text(json.dumps(results,ensure_ascii=False,indent=2)+'\n')
    finally:
        if app and app.poll() is None:
            stop()
        docker('stop','-t','1',db)
        server.shutdown()
