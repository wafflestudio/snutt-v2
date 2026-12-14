"""cutover/run-all.sh 한 번의 결과를 summary.md 로 모은다(표준 출력).

사용법: python3 -I cutover/summarize-run.py <run 디렉터리>
- 웹: <run>/web/<stage>/**/results.json (Playwright JSON 리포터)의 실패한 테스트
- Android: <run>/android/failures.txt(실패한 플로, 트래픽 판정)와 traffic/<stage>.tsv(v2 의 이상 응답 줄)
- iOS: <run>/ios/failures.txt 와 traffic/post*.tsv (Android 와 같은 모양)
- 실패를 분류하지 않고 모두 적는다. 실패를 어떻게 볼지(KNOWN ISSUE, 이슈 아님)는 사람이 대시보드에서 정하고,
  run-all.sh 의 종료 코드는 대시보드의 check 모드(node cutover/dashboard/server.mjs --check <시험 회차>)가 정한다.
"""

import json
import re
import sys
from pathlib import Path

run = Path(sys.argv[1])
rows = []  # (client, stage, item)
steps = [line.split("\t") for line in (run / "steps.tsv").read_text().splitlines() if line.strip()]


# ---- 웹 ----
def failed_tests(node, path=()):
    for suite in node.get("suites", []):
        yield from failed_tests(suite, path + (suite.get("title", ""),))
    for spec in node.get("specs", []):
        for test in spec.get("tests", []):
            results = test.get("results", [])
            status = results[-1].get("status") if results else "skipped"
            if test.get("status") == "expected" or status in ("passed", "skipped"):
                continue
            err = next((r.get("error", {}).get("message", "") for r in results if r.get("error")), "")
            err = re.sub(r"\x1b\[[0-9;]*m", "", err).strip().splitlines()
            title = " › ".join([test.get("projectName", "")] + [p for p in path if p and not p.endswith(".ts")] + [spec["title"]])
            yield f"{title}: {err[0][:200] if err else status}"


web_counts = {}
for results in sorted((run / "web").glob("*/**/results.json")):
    stage = results.relative_to(run / "web").parts[0]
    data = json.loads(results.read_text(encoding="utf-8"))
    st = data.get("stats", {})
    c = web_counts.setdefault(stage, [0, 0])
    c[0] += st.get("expected", 0) + st.get("flaky", 0)
    c[1] += st.get("unexpected", 0)
    for item in failed_tests(data):
        rows.append(("web", stage, item))

# ---- Android ----
adir = run / "android"
for tsv in sorted((adir / "traffic").glob("*.tsv")) if (adir / "traffic").exists() else []:
    if not tsv.stem.startswith("post"):
        continue  # v1, down 단계는 기록만 한다
    for line in tsv.read_text(encoding="utf-8").splitlines():
        if line.strip():
            rows.append(("android", f"traffic {tsv.stem}", line.replace("\t", " ")))
if (adir / "failures.txt").exists():
    for line in (adir / "failures.txt").read_text(encoding="utf-8").splitlines():
        if line.strip():
            rows.append(("android", line.split("/")[0], line))
# ---- iOS(맥) ----
idir = run / "ios"
ifails = (idir / "failures.txt").read_text(encoding="utf-8").splitlines() if (idir / "failures.txt").exists() else []
# 트래픽 판정에 실패한 묶음만(허용 목록을 거친 판정은 failures.txt 의 traffic/<이름>). tsv 는 허용 전 원본이다.
for tsv in sorted((idir / "traffic").glob("*.tsv")) if (idir / "traffic").exists() else []:
    if f"traffic/{tsv.stem}" not in ifails:
        continue
    for line in tsv.read_text(encoding="utf-8").splitlines():
        if line.strip():
            rows.append(("ios", f"traffic {tsv.stem}", line.replace("\t", " ")))
if (idir / "failures.txt").exists():
    for line in (idir / "failures.txt").read_text(encoding="utf-8").splitlines():
        if line.strip() and not line.startswith("traffic/"):
            rows.append(("ios", line.split("/")[0], line))
app_findings = (adir / "app-findings.txt").read_text(encoding="utf-8").splitlines() if (adir / "app-findings.txt").exists() else []


# ---- 출력 ----
print(f"# 컷오버 E2E 실행 {run.name}\n")
mig = run / "migration-report.json"
if mig.exists():
    m = json.loads(mig.read_text())
    print(f"- 이관: total {m.get('totalMs')}ms, migration {m.get('migrationMs')}ms, failure {m.get('failure')}")
infra = run / "infra-errors.txt"
if infra.exists() and infra.read_text().strip():
    print("- **인프라 오류**: " + "; ".join(infra.read_text().splitlines()))
print(f"- 결과: 실패 {len(rows)}건\n")
print("## 단계\n\n| 클라이언트 | 단계 | 종료 코드 | 시간(초) | 비고 |\n|---|---|---|---|---|")
for client, stage, rc, secs in steps:
    note = ""
    if client == "web" and stage in web_counts:
        note = f"통과 {web_counts[stage][0]}, 실패 {web_counts[stage][1]}"
    print(f"| {client} | {stage} | {rc} | {secs} | {note} |")
print("\n## 실패\n\n| 클라이언트 | 단계 | 실패 |\n|---|---|---|")
for client, stage, item in rows:
    print(f"| {client} | {stage} | {item.replace('|', '/')} |")
if app_findings:
    print("\n## v1 기준선에서도 같은 앱 동작(컷오버와 무관)\n")
    for line in app_findings:
        print(f"- {line}")
print("\n## 자세히\n\n- 웹: `web/<stage>/<앱>/ui/html/index.html`, `traffic/html`\n- Android: `android/` (`summarize.sh` 로도 볼 수 있다), "
      "`android/traffic/<stage>.evidence.jsonl`\n- iOS: `ios/` (`<stage>/<페르소나>/<순번>-<플로>-junit.xml`, `traffic/<stage>.tsv`)\n- 단계 로그: `<client>-<stage>.log`")
