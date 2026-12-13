"""cutover/run-all.sh 한 번의 결과를 summary.md 로 모은다(표준 출력). 종료 코드 1 = 알려지지 않은 실패(NEW)가 있다.

사용법: python3 -I cutover/summarize-run.py <run 디렉터리> <known-failure-map.tsv>
- 웹: <run>/web/<stage>/**/results.json (Playwright JSON 리포터)의 실패한 테스트
- Android: <run>/android/failures.txt(실패한 플로·트래픽 판정)와 traffic/<stage>.tsv(v2 의 이상 응답 줄)
- 실패 한 줄을 known-failure-map.tsv(클라이언트, 정규식, known-failures.yml 의 id)로 맞춘다. 맞는 것이 없으면 NEW.
  트래픽 판정 실패 줄(traffic/<stage>)은 그 단계의 이상 응답 줄이 모두 알려진 것이면 알려진 것으로 본다.
"""

import json
import re
import sys
from pathlib import Path

run = Path(sys.argv[1])
rules = []
for line in Path(sys.argv[2]).read_text(encoding="utf-8").splitlines():
    if not line.strip() or line.startswith("#"):
        continue
    client, pattern, fid = line.split("\t")[:3]
    rules.append((client, re.compile(pattern), fid))

known_ids = set(re.findall(r"^- id: (\S+)", (run / "known-failures.yml").read_text(encoding="utf-8"), re.M))


def match(client: str, text: str) -> str | None:
    for c, pattern, fid in rules:
        if c in (client, "*") and pattern.search(text):
            return fid if fid in known_ids or fid.startswith("app:") else f"{fid}(목록에 없음)"
    return None


rows = []  # (client, stage, item, id or None)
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
        rows.append(("web", stage, item, match("web", item)))

# ---- Android ----
adir = run / "android"
traffic_known = {}
for tsv in sorted((adir / "traffic").glob("*.tsv")) if (adir / "traffic").exists() else []:
    stage = tsv.stem
    if not stage.startswith("post"):
        continue  # v1·down 단계는 기록만 한다
    lines = [line for line in tsv.read_text(encoding="utf-8").splitlines() if line.strip()]
    ids = []
    for line in lines:
        fid = match("android-traffic", line)
        ids.append(fid)
        rows.append(("android", f"traffic {stage}", line.replace("\t", " "), fid))
    traffic_known[stage] = all(i and "목록에 없음" not in i for i in ids)
if (adir / "failures.txt").exists():
    for line in (adir / "failures.txt").read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        if line.startswith("traffic/"):
            # 판정 줄 자체는 위의 이상 응답 줄로 갈음한다
            stage = line.split("/", 1)[1]
            rows.append(("android", f"traffic {stage}", line, "(위 줄들)" if traffic_known.get(stage) else None))
            continue
        rows.append(("android", line.split("/")[0], line, match("android", line)))
app_findings = (adir / "app-findings.txt").read_text(encoding="utf-8").splitlines() if (adir / "app-findings.txt").exists() else []

new = [r for r in rows if not r[3] or "목록에 없음" in r[3]]

# ---- 출력 ----
print(f"# 컷오버 E2E 실행 {run.name}\n")
mig = run / "migration-report.json"
if mig.exists():
    m = json.loads(mig.read_text())
    print(f"- 이관: total {m.get('totalMs')}ms, migration {m.get('migrationMs')}ms, failure {m.get('failure')}")
infra = run / "infra-errors.txt"
if infra.exists() and infra.read_text().strip():
    print("- **인프라 오류**: " + "; ".join(infra.read_text().splitlines()))
print(f"- 결과: 실패 {len(rows)}건 중 NEW {len(new)}건\n")
print("## 단계\n\n| 클라이언트 | 단계 | 종료 코드 | 시간(초) | 비고 |\n|---|---|---|---|---|")
for client, stage, rc, secs in steps:
    note = ""
    if client == "web" and stage in web_counts:
        note = f"통과 {web_counts[stage][0]}, 실패 {web_counts[stage][1]}"
    print(f"| {client} | {stage} | {rc} | {secs} | {note} |")
print("\n## 실패와 알려진 결함\n\n| 클라이언트 | 단계 | 실패 | known id |\n|---|---|---|---|")
for client, stage, item, fid in rows:
    print(f"| {client} | {stage} | {item.replace('|', '/')} | {fid or '**NEW**'} |")
if app_findings:
    print("\n## v1 기준선에서도 같은 앱 동작(컷오버와 무관)\n")
    for line in app_findings:
        print(f"- {line}")
print("\n## 자세히\n\n- 웹: `web/<stage>/<앱>/ui/html/index.html`, `traffic/html`\n- Android: `android/` (`summarize.sh` 로도 볼 수 있다), "
      "`android/traffic/<stage>.evidence.jsonl`\n- 단계 로그: `<client>-<stage>.log`")
sys.exit(1 if new else 0)
