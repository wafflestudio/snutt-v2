"""cutover/run-all.sh 한 번의 결과를 summary.md 로 모은다(표준 출력).

사용법: python3 -I cutover/summarize-run.py <run 디렉터리>
- 웹: <run>/web/<stage>/**/results.json (Playwright JSON 리포터)의 실패한 테스트
- Android: <run>/android/failures.txt(실패한 플로, 트래픽 판정)와 traffic/<stage>.tsv(v2 의 이상 응답 줄)
- iOS: <run>/ios/failures.txt 와 traffic/post*.tsv (Android 와 같은 모양)
- 단계적 컷오버(run-all.sh CUTOVER_FLOW=staged): <run>/staged/<단계>.tsv 의 FAIL 줄, Android traffic/freeze.tsv
- 운영 덤프 모드(run-all.sh DUMP_DIR): dump-personas.json(이름, 선정 설명, 기대), skipped.tsv(돌리지 않은 클라이언트·단계),
  dump-profile.md(분포 리포트, 집계값)를 읽어 페르소나별 pre/post 결과와 이관 해소 건수를 적는다. 선정 설명은 적지 않는다.
- 선택 실행(run-all.sh ONLY): only.txt(고른 test case id), only-skipped.tsv(id, 돌지 못한 이유)를 "선택 실행" 절로 적는다.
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
skips = [line.split("\t") for line in (run / "skipped.tsv").read_text().splitlines() if line.strip()] if (run / "skipped.tsv").exists() else []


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

# ---- 단계적 컷오버 API 확인(CUTOVER_FLOW=staged, cutover/staged/check-api.sh) ----
for tsv in sorted((run / "staged").glob("*.tsv")) if (run / "staged").exists() else []:
    for line in tsv.read_text(encoding="utf-8").splitlines():
        parts = line.split("\t")
        if len(parts) == 4 and parts[2] == "FAIL":
            rows.append(("api", tsv.stem, f"{parts[0]} {parts[1]}: {parts[3][:300]}"))

# ---- Android ----
adir = run / "android"
for tsv in sorted((adir / "traffic").glob("*.tsv")) if (adir / "traffic").exists() else []:
    if tsv.name.endswith(".frozen.tsv") or not (tsv.stem.startswith("post") or tsv.stem == "freeze"):
        continue  # v1, down 단계는 기록만 한다. 쓰기 차단(503) 목록은 기대한 응답이다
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
    print(f"- 이관: total {m.get('totalMs')}ms (v1 내리기 {m.get('stopV1Ms')}ms, migration {m.get('migrationMs')}ms, v2 기동 {m.get('v2StartMs')}ms), failure {m.get('failure')}")
    res = m.get("resolutions") or {}
    reasons = {k: v for k, v in res.items() if k not in ("users", "timetables")}
    if res:
        print(f"- 이관 대상: 사용자 {res.get('users')}, 시간표 {res.get('timetables')}. 해소(resolutions) {len(reasons)}종 {sum(v for v in reasons.values() if isinstance(v, int))}건"
              + (": " + ", ".join(f"{k} {v}" for k, v in reasons.items()) if reasons else ""))
infra = run / "infra-errors.txt"
if infra.exists() and infra.read_text().strip():
    print("- **인프라 오류**: " + "; ".join(infra.read_text().splitlines()))
print(f"- 결과: 실패 {len(rows)}건\n")
only = run / "only.txt"
if only.exists():
    ids = [line for line in only.read_text(encoding="utf-8").splitlines() if line.strip()]
    only_skips = dict(line.split("\t", 1) for line in (run / "only-skipped.tsv").read_text(encoding="utf-8").splitlines() if "\t" in line) if (run / "only-skipped.tsv").exists() else {}
    print(f"## 선택 실행 ({len(ids)}개)\n")
    print("고른 test case 와 그것이 기대는 준비(pre, 앞 플로)만 돌았다. 아래 실패 표에는 준비로 같이 돈 것의 실패도 있지만,"
          " 판정(상태를 정하지 않은 FAIL, 종료 코드)은 고른 test case 만 본다.\n")
    for i in ids:
        print(f"- {i}" + (f" — SKIP: {only_skips[i]}" if i in only_skips else ""))
    print()
dump = json.loads((run / "dump-personas.json").read_text(encoding="utf-8")) if (run / "dump-personas.json").exists() else None
if dump is not None:
    print("## 운영 덤프\n")
    print("운영 덤프로 띄운 lab이다. 실제 사용자의 토큰과 개인정보가 lab·트래픽 기록·스크린샷·logcat에 있으므로 이 회차 디렉터리를 밖에 공유하지 않는다.\n")
    if (run / "dump-profile.md").exists():
        print("- 분포 리포트(집계값): `dump-profile.md`")
    # 페르소나별 결과: android/<단계>/<페르소나> 에 흐름 결과가 있으면 돈 것이고, failures.txt 에 그 페르소나가 들어간 줄이 있으면 FAIL
    afails = (adir / "failures.txt").read_text(encoding="utf-8").splitlines() if (adir / "failures.txt").exists() else []

    def result(stage_dirs, stage_prefix, name):
        if not any((adir / d / name).is_dir() for d in stage_dirs):
            return "미실행"
        bad = [f for f in afails if f.startswith(stage_prefix) and name in f.split("/")]
        return "FAIL" if bad else "PASS"

    print("\n| 페르소나 | 기대 | pre(v1) | post(v2) |\n|---|---|---|---|")
    for p in dump:
        expect = "로그아웃(토큰을 옮기지 않는 이관 규칙)" if p.get("expect") == "logout" else "로그인 유지"
        print(f"| {p['name']} | {expect} | {result(['pre', 'pre/shots'], 'pre', p['name'])} | {result(['post/survival', 'post/shots'], 'post', p['name'])} |")
    print()
print("## 단계\n\n| 클라이언트 | 단계 | 종료 코드 | 시간(초) | 비고 |\n|---|---|---|---|---|")
for client, stage, rc, secs in steps:
    note = ""
    # 웹 post 는 하위 단계(post-survival 등) 디렉터리로 남는다. 단계 표에는 합쳐서 적는다.
    counts = [v for k, v in web_counts.items() if k == stage or k.startswith(stage + "-")] if client == "web" else []
    if counts:
        note = f"통과 {sum(c[0] for c in counts)}, 실패 {sum(c[1] for c in counts)}"
    print(f"| {client} | {stage} | {rc} | {secs} | {note} |")
for client, stage, why in skips:
    print(f"| {client} | {stage} | SKIP | | {why} |")
print("\n## 실패\n\n| 클라이언트 | 단계 | 실패 |\n|---|---|---|")
for client, stage, item in rows:
    print(f"| {client} | {stage} | {item.replace('|', '/')} |")
if app_findings:
    print("\n## v1 기준선에서도 같은 앱 동작(컷오버와 무관)\n")
    for line in app_findings:
        print(f"- {line}")
print("\n## 자세히\n\n- 웹: `web/<stage>/<앱>/ui/html/index.html`, `traffic/html`\n- Android: `android/` (`summarize.sh` 로도 볼 수 있다), "
      "`android/traffic/<stage>.evidence.jsonl`\n- iOS: `ios/` (`<stage>/<페르소나>/<순번>-<플로>-junit.xml`, `traffic/<stage>.tsv`)\n- 단계 로그: `<client>-<stage>.log`")
