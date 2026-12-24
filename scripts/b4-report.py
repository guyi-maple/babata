"""汇总本地 Surefire 代表场景。只读取用例状态和计时，避免泄露环境或请求。"""
import argparse
from pathlib import Path
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("report", nargs="?", type=Path, default=Path("application/target/surefire-reports/"
                    "TEST-cc.guyimaple.project.application.SecurityIntegrationTest.xml"))
cases = {case.attrib["name"].split("(")[0]: case for case in ET.parse(parser.parse_args().report).iter("testcase")}
selected = ("babataDelegatesOnlyAfterConfirmation", "b2RecurringConversation", "b3Recruitment", "b3CodexWorkers")
passed = total = 0
for name in selected:
    case = cases.get(name)
    if case is None or case.find("skipped") is not None:
        print(name, "未执行")
        continue
    total += 1
    failure = next((item for item in case if item.tag in ("failure", "error")), None)
    if failure is None:
        passed += 1
    print(name, case.attrib["time"], "s", "通过" if failure is None else failure.get("type", "失败"))
print(f"场景通过 {passed}/{total}，未执行 {len(selected)-total}")
if passed != len(selected):
    raise SystemExit(1)
