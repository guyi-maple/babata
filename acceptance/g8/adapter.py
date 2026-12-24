"""仅用于验收的回环 OIDC 和脚本模型。按实际候选、用户原文与上一步结果计算。"""
import base64
import json
import re
import time
from http.server import BaseHTTPRequestHandler
from cryptography.hazmat.primitives.asymmetric import rsa, padding
from cryptography.hazmat.primitives import hashes

key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
pub = key.public_key().public_numbers()
issuer = 'http://127.0.0.1:19361'
catalogs = []
calls = []

def enc(value):
    return base64.urlsafe_b64encode(value).decode().rstrip('=')

def token(subject):
    claim = dict(iss=issuer, sub=subject, aud='babata-api', iat=int(time.time()), exp=int(time.time())+900)
    data = enc(b'{"alg":"RS256","kid":"local"}')+'.'+enc(json.dumps(claim).encode())
    return data+'.'+enc(key.sign(data.encode(), padding.PKCS1v15(), hashes.SHA256()))

def plan(system, text, messages):
    if text=='列出可用的模型版本':
        return dict(action='configuration',command=dict(operation='LIST',expected=0,kind='AGENT',name='local'))
    choices = json.loads(system.split('BABATA_CHOICES=')[-1])
    if text.startswith('请为我建立'):
        name, instruction = re.findall('「(.*?)」', text)
        catalog = json.loads(system.split('BABATA_CATALOG=')[1].split('BABATA_CHOICES=')[0])
        models = [c['ref'] for c in catalog if c['ref'].startswith('model:')]
        if not models:
            models = re.findall(r'model:[0-9]+@[0-9]+',json.dumps(messages[1:]))
        if not models:
            return dict(action='clarify', text='需要模型版本')
        return dict(action='configuration', command=dict(kind='AGENT', name=name, operation='DRAFT',
                    expected=0,body=dict(model=models[0],instructions=instruction)))
    m = re.fullmatch(r'请(发布|绑定)「(.+?)」第(\d+)版',text)
    if m:
        return dict(action='configuration',command=dict(kind='AGENT',name=m[2],expected=int(m[3]),
                    operation={'发布':'PUBLISH','绑定':'BIND'}[m[1]]))
    m = re.search(r'任务(\d+)',text)
    if m:
        op = next(v for k,v in [('查','HISTORY'),('暂停','PAUSE'),('改','REVISE'),('恢复','RESUME'),('结束','STOP')] if k in text)
        action = dict(action='manage',task=m[1],operation=op)
        if op == 'REVISE':
            action['patch'] = dict(delivery=dict(format='CSV'))
        return action
    if '「' not in text:
        return dict(action='clarify',text='请提供批号和数量明细。')
    name = re.search('「(.*?)」',text)[1]
    matches = [c for c in choices if name in c['name']]
    catalogs.append(dict(request=name,candidates=[c['ref'] for c in choices],selected=[c['ref'] for c in matches]))
    if len(matches)!=1:
        return dict(action='clarify',text='缺少唯一可用能力，请先检查授权。')
    ref = matches[0]['ref']
    trigger = dict(type='IMMEDIATE')
    if '半分钟' in text:
        trigger = dict(type='CRON',cron='*/30 * * * * *',timezone='UTC')
    if '事件' in text:
        trigger = dict(type='EVENT',event=re.search(r'(\w+) 事件',text)[1])
    return dict(action='delegate',ref=ref,steps=[ref,ref],input=text,objective=text,trigger=trigger,
                requirements=dict(delivery=dict(format='等号')))

def compute(system, text):
    # 第一步产生可复算的中间证据，第二步不接触测试预期值。
    if 'CHECK|' in text:
        tag,a,b,unit,sep,v = re.search(r'CHECK\|([^\s]+)',text)[1].split('|')
        assert int(v)*(int(b) if unit=='%' else 1)==(int(a)*100 if unit=='%' else int(a)+int(b))
        return tag+sep+v+unit
    tag,a,b = re.search(r'([A-Z]\d+)\D+(\d+)\D+(\d+)',text).groups()
    ratio = '百分比' in system
    result = int(a)*100//int(b) if ratio else int(a)+int(b)
    return '|'.join(['CHECK',tag,a,b,'%' if ratio else '',',' if 'CSV' in text else '=',str(result)])

class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass

    def send(self,mime,data):
        self.send_response(200)
        self.send_header('Content-Type',mime)
        self.send_header('Content-Length',str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        jwk=dict(kid='local',kty='RSA',alg='RS256',e=enc(pub.e.to_bytes(3,'big')),n=enc(pub.n.to_bytes(256,'big')))
        self.send('application/json', json.dumps(dict(keys=[jwk])).encode())

    def do_POST(self):
        req=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        system,text=[req['messages'][i]['content'] for i in (0,-1)]
        if 'BABATA_CHOICES=' in system:
            reply=json.dumps(plan(system,text,req["messages"]),ensure_ascii=False)
        else:
            reply=compute(system,text)
            calls.append(dict(instructions=system[:90],output=reply))
        part=dict(role='assistant',content=reply)
        choice=dict(index=0,finish_reason='stop')
        stream=req.get('stream')
        choice['delta' if stream else 'message']=part
        body=json.dumps(dict(id='local',object='chat.completion.chunk' if stream else 'chat.completion',
                             created=int(time.time()),model='local',choices=[choice]))
        if stream:
            self.send('text/event-stream',('data: '+body+'\n\ndata: [DONE]\n\n').encode())
        else:
            self.send('application/json',body.encode())
