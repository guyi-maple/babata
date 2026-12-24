"""独立复核留存的交付、目标、依赖、权限与重复副作用。"""
import json
from pathlib import Path
from hashlib import sha256

here=Path(__file__).resolve().parent
assert sha256((here/'criteria.md').read_bytes()).hexdigest()=='73df7d87d0b7e5f783cffbf33fbeb32e3fe48135fa0caac12e37bb9f5edd7c2b'
data=json.loads((here/'evidence.json').read_text())
runs=data['runs']
assert len(runs)==5 and len({r['run']['runId'] for r in runs})==5
assert len({r['task'] for r in runs})==3
outputs=['S17=74%','S17=74%','S17,74%','K82=43','K82,43']
assert len(data['calls'])==10
for i,row in enumerate(runs):
    assert row['run']['state']=='SUCCEEDED'
    assert row['steps'][-1]['text']==outputs[i]
    graph={n['id']:n for n in row['audit']}
    assert len(graph)==2 and graph['s1']['parents']==[] and graph['s2']['parents']==['s1']
    for j,step in enumerate(row['steps']):
        node=graph[step['logicalStepId']]
        assert node['executor']==row['target']
        assert node['attempts']==step['attemptNo']==1
        assert step['state']==node['state']=='SUCCEEDED'
        assert data['calls'][2*i+j]['output']==step['text']
    print(row['run']['runId'],outputs[i],row['seconds'])
assert len([a for a in data['faults'] if isinstance(a,dict) and a.get('foreignRead')==404])==2
assert 'restart-paused' in data['faults']
assert [c['command']['permit'] for c in data['config'] if c['command']['operation']=='AUTHORIZE']==['PUBLISH','BIND']
assert any('NEEDS_PERMISSION' in m['reply'] for m in data['messages'])
# 独立关联实际发布回执、候选、触发修订和事件键。
a=next(c['receipt']['ref'] for c in data['config'] if c['command']['operation']=='BIND')
b=next(json.loads(m['reply'])['ref'] for m in data['messages'] if m['text'].startswith('请绑定'))
assert a and b and a!=b
assert [row['target'] for row in runs]==[a,a,a,b,b]
assert [r['run']['triggerVersion'] for r in runs]==[1,1,4,1,4]
assert [c['selected'] for c in data['choices']]==[[],[a],[a],[],[b],[]]
assert [e['receipt']['runId'] for e in data['faults'] if isinstance(e,dict) and 'replayed' in e]==[
    r['run']['runId'] for r in runs[-2:]]
for i in (1,3):
    assert runs[i]['task']==runs[i+1]['task']
    number=runs[i]['task'].split('/')[1]
    controls=[m for m in data['messages'] if number in m['text']]
    assert len(controls)==5 and outputs[i] in controls[0]['reply']
    initial=next(m for m in data['messages'] if outputs[i][:3] in m['text'])
    assert all(m['chat']!=initial['chat'] for m in controls)
print('交付、步骤、配置授权与重启记录复核通过')
