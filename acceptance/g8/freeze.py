"""记录平台内容和实际构建产物，排除本目录验收数据。"""
import hashlib
import json
import subprocess
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[2]
base = Path(__file__).with_name("freeze.json")
def run(*args):
    return subprocess.check_output(args, cwd=root, text=True).strip()

def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()

def group(files):
    rows = {str(p.relative_to(root)): digest(p) for p in sorted(files) if p.is_file()}
    assert rows
    return dict(count=len(rows), sha256=hashlib.sha256(json.dumps(rows,sort_keys=True).encode()).hexdigest())

def manifest(commit):
    paths = run('git','ls-tree','-r','--name-only',commit).splitlines()
    files = [root/p for p in paths if p != 'tasks.md' and not p.startswith('acceptance/')]
    assert all(p.is_file() for p in files)
    return dict(commit=commit, platform=group(files),
        jar=digest(root/'application/target/application-1.0-SNAPSHOT.jar'),
        web=group((root/'web-studio/dist').rglob('*')),
        worker=digest(Path('/tmp/babata-g8/worker')),
        images={i:run('docker','image','inspect','--format','{{.Id}}',i)
                for i in ['postgres:17']+[line.split()[1] for line in
                (root/'deploy/compose/compose.yaml').read_text().splitlines() if line.strip().startswith('image:')]},
        prompts=group(p for p in files if 'src/main/java/' in str(p) and p.suffix=='.java'),
        resources=group(p for p in files if 'src/main/resources/' in str(p)),
        api=group(p for p in files if 'openapi' in p.name or 'controller/' in str(p)),
        schema=group(p for p in files if '/db/changelog/' in str(p)))

if sys.argv[1:] == ['--freeze']:
    assert not run('git','diff','HEAD','--name-only')
    with base.open('x') as f:
        print(json.dumps(manifest(run('git','rev-parse','HEAD')),indent=2),file=f)
else:
    original=json.loads(base.read_text())
    actual=manifest(original['commit'])
    changed=[k for k in actual if actual[k]!=original[k]]
    extra=run('git','ls-files','--others','--exclude-standard','--','*/src/main/*','web-studio/src','clients/desktop-worker/*.go','deploy/flowgram/*.mjs')
    additions=run('git','diff','--name-only','--diff-filter=A',original['commit'],'--','.',':!acceptance/**')
    if additions:
        sys.exit('新增平台文件 '+additions)
    if changed or extra:
        sys.exit(f'冻结差异 {changed} {extra}')
    print('冻结清单一致', actual['commit'])
