"""只读取指定模型变量，在隔离数据库中验证 B1 和 B4。运行会调用真实模型并可能计费。"""
import argparse
import os
from pathlib import Path

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--b4", action="store_true", help="仅验证 B4 动态规划")
args = parser.parse_args()
tests = "SecurityIntegrationTest#b4LivePlan" if args.b4 else "LiveModelTest,SecurityIntegrationTest#liveBabataDelegation"

root = Path(__file__).resolve().parents[1]
names = ("BABATA_MODEL_URL", "BABATA_MODEL_NAME", "BABATA_MODEL_KEY")
settings = root / ".env"
if settings.exists():
    for line in settings.read_text(encoding="utf-8-sig").splitlines():
        name, separator, value = line.partition("=")
        if separator and name.strip() in names:
            value = value.strip()
            if len(value) >= 2 and value[0] == value[-1] and value[0] in ("'", '"'):
                value = value[1:-1]
            os.environ.setdefault(name.strip(), value)
missing = [name for name in names if not os.environ.get(name, "").strip()]
if missing:
    raise SystemExit("缺少模型配置 " + ", ".join(missing))

# 不执行 .env 内容，不把密钥拼进命令行，不在普通 verify 中启用真实调用。
os.chdir(root)
os.environ["BABATA_LIVE_TEST"] = "true"
os.execvp("mvn", ["mvn", "-pl", "application", "-am", "test",
                  "-Dtest=" + tests,
                  "-Dsurefire.failIfNoSpecifiedTests=false"])
