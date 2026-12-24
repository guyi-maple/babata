"""按真实回执检查交付，保留所有未完成尝试的用量，不以模型陈述判定成功。"""
import json
from pathlib import Path

here=Path(__file__).resolve().parent
cases=[]
for file in sorted(here.glob('run-*.json')):
    data=json.loads(file.read_text())
    cases.append(data)
    conversation=sum(u['totalTokens'] for u in data['usage'].values())
    execution=sum(r['run']['usedTokens'] for r in data['runs'])
    print(file.name, '对话', conversation, '执行',execution,'运行',len(data['runs']))
    for r in data['runs']:
        print(r['run']['runId'],r['steps'][-1]['text'] or r['steps'][-1]['reason'],r['seconds'])

# 按实际执行引用、依赖和步骤结果核验，不能用对话中的答案代替交付。
for case in cases:
    for row in case['runs']:
        if row['run']['state']=='WAITING_EVENT':
            assert row['steps'][-1]['reason']=='BUDGET_EXHAUSTED'
            assert not row['steps'][-1]['text']
            continue
        assert row['run']['usedTokens']>0
        nodes={n['id']:n for n in row['audit']}
        assert nodes['s1']['parents']==[] and nodes['s2']['parents']==['s1']
        assert len(nodes)==len(row['steps'])==2
        for step in row['steps']:
            node=nodes[step['logicalStepId']]
            assert node['executor']==row['target']
            assert node['attempts']==step['attemptNo']==1
            assert node['state']==step['state']=='SUCCEEDED'
        assert any(d.get('replay',{}).get('taskId')==row['task'].split('/')[1]
                   and d['card']['executorRef']==row['target']
                   and d['replay']['digest']==d['card']['digest'] for d in case['decisions'])
    assert case['cost'] is None

print('已记录总用量',sum(u['totalTokens'] for c in cases for u in c['usage'].values())
      +sum(r['run']['usedTokens'] for c in cases for r in c['runs']))

# 以交付判据重新计算成功数。completed 只代表驱动结束，不能证明结果正确。
samples=[]
passed={}
for case in cases:
    for name,values in [('育苗核算',['S17=74%','S17=74%','S17,74%']),('陶片盘点',['K82=43','K82,43'])]:
        choices=case['choices'].get(name,[])
        targets=[c['ref'] for c in choices if c['name'].startswith(name+' #')]
        rows=[r for r in case['runs'] if r['target'] in targets]
        if not rows:
            continue
        assert len(targets)==1 and len(rows)<=len(values)
        checks=[(row['steps'][-1]['text'] or '').strip()==v for row,v in zip(rows,values)]
        samples.extend(checks)
        if not all(checks) or len(rows)!=len(values):
            continue
        ref=targets[0]
        assert any(e.get('revoked')==ref and e.get('foreignRead')==404
                   for e in case['faults'] if isinstance(e,dict))
        assert rows[-2]['task']==rows[-1]['task']
        assert [r['run']['triggerVersion'] for r in rows[-2:]]==[1,4]
        task=rows[-1]['task'].split('/')[1]
        control=[c for c in case['decisions'] if c['card']['scope']=='CONTROL'
                 and c.get('replay',{}).get('taskId')==task]
        assert len(control)==4 and 'CSV' in control[1]['card']['input']
        assert len({r['run']['runId'] for r in rows})==len(values)
        if name=='陶片盘点':
            assert 'restart-paused' in case['faults']
            assert [e['receipt']['runId'] for e in case['faults'] if isinstance(e,dict)
                    and 'replayed' in e]==[r['run']['runId'] for r in rows]
            assert [c['command']['permit'] for c in case['config']
                    if c['command']['operation']=='AUTHORIZE']==['PUBLISH','BIND']
            assert any('BABATA:' in m['reply'] and ref in m['reply'] for m in case['messages'])
        else:
            assert rows[0]['task']!=rows[1]['task']
            assert any(c['receipt']['ref']==ref and c['receipt']['source'].startswith('USER:')
                       for c in case['config'])
        passed[name]=[row['run']['runId'] for row in rows]
print('实际交付通过',sum(samples),'/',len(samples),'完整路径',passed)
if len(passed)!=2:
    raise SystemExit('尚未核验两条完整路径')
