"""检查单体应用的可执行 JAR、业务资源与部署输入。"""
from pathlib import Path
from zipfile import ZipFile
from xml.etree import ElementTree

root = Path(__file__).resolve().parents[1]
project = ElementTree.parse(root / 'pom.xml')
jar = root / 'target' / (project.findtext('./{*}artifactId') + '-' + project.findtext('./{*}version') + '.jar')
blocked = ('mockreceiptentity', 'mockreceiptrepository', 'jobsearch', 'recruitment', 'fixture', 'testconfiguration', 'securityintegrationtest',
           'test-classes/', 'src/test/', '-demo.json', '-sample.json')
markers = ('重庆后端', '求职', 'salaryK', 'JobSearch', 'RecruitmentService', '/recruit',
           '运行工作流 #', 'mock-transcript:', '模拟转写 ', 'asr.transcribe@', 'mock.write@',
           'feishu.doc.publish@', 'comfy.image@', 'video.compose@', 'video.montage@',
           'blender.model@', 'blender.hull@')


def check(jar, label):
    with ZipFile(jar) as archive:
        required = {
            'BOOT-INF/classes/cc/guyimaple/project/application/Application.class',
            'BOOT-INF/classes/cc/guyimaple/project/babata/service/impl/task/DelegationServiceImpl.class',
            'BOOT-INF/classes/application.yml',
            'BOOT-INF/classes/v1.schema.json',
        }
        resources = root / 'src/main/resources'
        required.update('BOOT-INF/classes/' + path.relative_to(resources).as_posix()
                        for path in (resources / 'db/changelog').rglob('*') if path.is_file())
        missing = required.difference(archive.namelist())
        if missing:
            raise SystemExit(f'缺少应用文件 {sorted(missing)}')
        for path in archive.namelist():
            if path.startswith('BOOT-INF/lib/'):
                if any(name in path.lower() for name in blocked):
                    raise SystemExit(f'发现专用依赖 {label}!{path}')
                continue
            if any(name in path.lower() for name in blocked):
                raise SystemExit(f'发现禁止打包的内容 {label}!{path}')
            if path.endswith(('.class', '.json', '.yaml', '.properties', '.txt', '.md', '.xml', '.sql')):
                data = archive.read(path)
                if any(name.encode() in data for name in markers):
                    raise SystemExit(f'发现专用逻辑或测试数据 {label}!{path}')


if not jar.is_file():
    raise SystemExit('缺少应用 JAR，请先执行 mvn clean verify')
check(jar, jar.name)
print(f'已检查 {jar.name} 及其打包资源')

# 明确限定默认输入，不读取本机凭据、数据库卷和选装扩展。
patterns = ('web-studio/src/**/*', 'web-studio/public/**/*', 'web-studio/index.html',
            'web-studio/browser-*.mjs', 'clients/android-worker/src/main/**/*',
            'clients/desktop-worker/*.go', 'deploy/compose/*.*', 'deploy/flowgram/*.mjs',
            'Dockerfile*', 'deploy/*/Dockerfile*', 'deploy/*/Containerfile*')
for pattern in patterns:
    for path in root.glob(pattern):
        if not path.is_file() or path.name.endswith(('_test.go', '.test.mjs')):
            continue
        content = path.read_bytes()
        if path.name == 'engineering.go' and content.startswith(b'//go:build engineering\n'):
            continue
        if any(token.encode() in content for token in (*markers, 'clients/creative', 'recruitment',
                                                       'BABATA_CREATIVE_', 'babata-acp-', 'fix-add.json')):
            raise SystemExit(f'默认安装输入含专用行为 {path}')
print('已检查 Web、通用 Worker 和部署输入')
