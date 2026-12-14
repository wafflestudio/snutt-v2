#!/usr/bin/env bash
# 컷오버 E2E 한 번에 돌리기: 랩 하나에 웹(Playwright)과 Android(에뮬레이터)를 붙여
#   랩 기동 → 없는 빌드 만들기 → 웹뷰 서버 띄우기 → pre(v1) → down → 컷오버(실제 이관) → post(v2)
# 를 차례로 돌리고, 모든 리포트를 cutover/out/run-all/<시각>/ 에 모아 summary.md 를 만든다.
# iOS 는 맥이 필요해 여기서 돌지 않는다(cutover/ios, 같은 랩 포트를 쓴다).
#
# 사용법: cutover/run-all.sh
#   ANDROID_VERSION=3.13.2(기본) | 3.13.3-rc.2     Android 빌드
#   CLIENTS="web android"(기본)                    일부만
#   KEEP_RUNNING=1                                 끝나도 랩·에뮬레이터·웹 서버를 둔다
#   LIVE_SHOT=0                                    대시보드용 웹 실시간 화면 캡처를 끈다(node cutover/dashboard/server.mjs)
# 종료 코드: 0 = 사람이 상태를 정하지 않은 FAIL 없음, 1 = 그런 FAIL 이 있음(cutover/dashboard/test-cases.json), 2 = 인프라 오류(랩, 빌드, 에뮬레이터, 서버)
#
# 순서와 페르소나: 웹은 webrich·newbie·kakao·multi·friend·unverified·admin, Android 는 rich 와 그 밖의 페르소나를 쓴다.
# 같은 사용자를 서로 바꾸는 단계가 겹치지 않게 pre 는 웹 → Android, post 는 Android → 웹 순서다
# (웹 post 는 newbie 탈퇴, multi 비밀번호 변경, unverified 이메일 인증을 한다. Android post 는 그 전에 이들의 생존을 본다).
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CUT="$ROOT/cutover"
WEB="$CUT/web"; AND="$CUT/android"
ANDROID_VERSION="${ANDROID_VERSION:-3.13.2}"
read -r -a CLIENTS <<<"${CLIENTS:-web android}"
has() { [[ " ${CLIENTS[*]} " == *" $1 "* ]]; }
TS="$(date +%Y%m%d-%H%M%S)"
OUT="$CUT/out/run-all/$TS"
mkdir -p "$OUT"
LOG="$OUT/run.log"
export LAB_CONTROL_URL="${LAB_CONTROL_URL:-http://127.0.0.1:18081}"
export LAB_API_URL="${LAB_API_URL:-http://localhost:18080}"
export REPORTS_DIR="$OUT/android" APP_VERSION="$ANDROID_VERSION"
# 대시보드(cutover/dashboard)의 실시간 화면: 웹 테스트가 지금 보는 페이지를 여기에 1초마다 남긴다. LIVE_SHOT=0 이면 끈다.
export LIVE_SHOT_DIR="${LIVE_SHOT_DIR:-$CUT/out/live}"
rm -f "$LIVE_SHOT_DIR"/web-* 2>/dev/null || true

log() { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" | tee -a "$LOG" >&2; }
STEPS="$OUT/steps.tsv"; : > "$STEPS"
# step <client> <stage> <command...>: 결과를 steps.tsv 에 "client\tstage\texit\t초" 로 남긴다.
step() {
  local client="$1" stage="$2"; shift 2
  local t0=$SECONDS rc=0
  log "== $client $stage: $*"
  "$@" >> "$OUT/$client-$stage.log" 2>&1 || rc=$?
  printf '%s\t%s\t%s\t%s\n' "$client" "$stage" "$rc" "$((SECONDS - t0))" >> "$STEPS"
  log "== $client $stage exit=$rc ($((SECONDS - t0))s)"
  return 0
}
infra() { log "INFRA: $*"; echo "$*" >> "$OUT/infra-errors.txt"; }

PIDS=()
cleanup() {
  for p in "${PIDS[@]}"; do kill "$p" 2>/dev/null || true; done
  if [[ "${KEEP_RUNNING:-0}" != 1 ]]; then
    "$AND/scripts/emu.sh" stop >/dev/null 2>&1 || true
    "$AND/scripts/lab.sh" stop >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

web_key_sha() { curl -fsS "$LAB_CONTROL_URL/status" | jq -r '.apiKeys.web' | tr -d '\n' | sha256sum | cut -c1-12; }
web_build_ok() {  # <app>
  local f="$WEB/.build/out/$1-lab.json"
  [[ -f "$f" ]] || return 1
  [[ "$(jq -r .apiUrl "$f")" == "$LAB_API_URL" ]] || return 1
  [[ "$1" == ev-web ]] || [[ "$(jq -r .apiKeySha "$f")" == "$(web_key_sha)" ]]
}
wait_http() { local i; for i in $(seq 1 60); do curl -fs -o /dev/null -m 2 "$1" && return 0; sleep 2; done; return 1; }

# ---- 1. 랩 ----------------------------------------------------------------
"$AND/scripts/lab.sh" start >> "$LOG" 2>&1 || { infra "랩 기동 실패($AND/reports/lab.log)"; exit 2; }
if [[ "$(curl -fsS "$LAB_CONTROL_URL/status" | jq -r .phase)" != v1 ]]; then
  log "랩이 v1 이 아니라 다시 시드한다"; "$AND/scripts/lab.sh" reset >> "$LOG" 2>&1 || { infra "랩 reset 실패"; exit 2; }
fi
curl -fsS "$LAB_CONTROL_URL/status" | jq '{runId, trafficLog, seedWarnings}' > "$OUT/lab-status.json"

# ---- 2. 빌드 ----------------------------------------------------------------
if has web; then
  for app in webclient ev-web theme-market; do
    web_build_ok "$app" && continue
    log "웹 빌드: $app"
    (cd "$WEB" && LAB_API_URL="$LAB_API_URL" bash build/build.sh "$app" lab) >> "$OUT/build-web-$app.log" 2>&1 || { infra "웹 빌드 실패: $app"; exit 2; }
  done
fi
if has android; then
  apk="$AND/.build/apk/snutt-$ANDROID_VERSION.apk"; info="${apk%.apk}.build-info.txt"
  if [[ ! -f "$apk" ]] || ! grep -q "^api_server=http://10.0.2.2:18080/$" "$info" 2>/dev/null; then
    ref="$(grep -E "^APP_REF_${ANDROID_VERSION//[.-]/_}=" "$AND/config.env" 2>/dev/null | cut -d= -f2)"
    case "$ANDROID_VERSION" in 3.13.2) ref="${ref:-d81abb79}" ;; 3.13.3-rc.2) ref="${ref:-577ae610}" ;; esac
    log "Android 빌드: $ANDROID_VERSION ($ref)"
    "$AND/scripts/build-app.sh" "$ref" >> "$OUT/build-android.log" 2>&1 || { infra "Android 빌드 실패"; exit 2; }
  fi
fi

# ---- 3. 웹뷰 서버(강의평 15174, 테마 마켓 15175): 데스크톱 Playwright 와 에뮬레이터 웹뷰가 같이 쓴다 ----
for app in ev-web theme-market; do
  port=15174; [[ "$app" == theme-market ]] && port=15175
  (cd "$WEB" && exec node build/serve.mjs "$app" lab) >> "$OUT/serve-$app.log" 2>&1 &
  PIDS+=($!)
  path=/api/health-check
  wait_http "http://localhost:$port$path" 2>/dev/null || { infra "웹 서버 $app 가 뜨지 않는다"; exit 2; }
done
export REUSE_SERVERS=1 WEB_BAKED_API_PORT=18080

if has android; then "$AND/scripts/emu.sh" boot >> "$LOG" 2>&1 || { infra "에뮬레이터 기동 실패"; exit 2; }; fi

web_stage() {  # <stage>: 앱별로 나눠 돈다(메모리). 리포트를 OUT/web 으로 복사한다.
  local stage="$1" rc=0 first=1 apps
  for apps in webclient ev-web theme-market; do
    (cd "$WEB" && KEEP_STATE=$((1 - first)) APPS="$apps" node scripts/stage.mjs "$stage") || rc=1
    first=0
  done
  mkdir -p "$OUT/web/$stage"; cp -r "$WEB/reports/$stage/." "$OUT/web/$stage/" 2>/dev/null || true
  return $rc
}

# ---- 4. pre(v1) ----------------------------------------------------------------
has web && step web pre web_stage pre
has android && step android pre "$AND/scripts/run-cutover.sh" pre

# ---- 5. down ----------------------------------------------------------------
curl -fsS -X POST "$LAB_CONTROL_URL/phase/down?mode=503" >/dev/null || infra "down 전환 실패"
has web && step web down web_stage down
# Android down 은 모드마다 v1 ↔ down 을 오가고 down(503) 으로 끝난다.
has android && step android down "$AND/scripts/run-cutover.sh" down

# ---- 6. 컷오버 ----------------------------------------------------------------
curl -fsS -X POST "$LAB_CONTROL_URL/phase/down?mode=503" >/dev/null || true
report="$(curl -fsS -m 900 -X POST "$LAB_CONTROL_URL/phase/v2?mode=503")" || { infra "컷오버 호출 실패"; exit 2; }
printf '%s\n' "$report" > "$OUT/migration-report.json"
[[ -z "$(jq -r '.failure // empty' <<<"$report")" ]] || { infra "이관 실패: $(jq -r .failure <<<"$report")"; exit 2; }
log "컷오버 완료: $(jq -c '{totalMs, migrationMs}' <<<"$report")"

# ---- 7. post(v2) ----------------------------------------------------------------
has android && step android post "$AND/scripts/run-cutover.sh" post
has web && step web post web_stage post

# ---- 8. 요약 ----------------------------------------------------------------
python3 -I "$CUT/summarize-run.py" "$OUT" > "$OUT/summary.md"
# 실패를 어떻게 볼지는 사람이 대시보드에서 정한다. 상태를 정하지 않은 FAIL 이 있으면 1.
node "$CUT/dashboard/server.mjs" --check "$TS" >> "$OUT/summary.md"
code=$?
log "요약: $OUT/summary.md (exit $code)"
[[ -s "$OUT/infra-errors.txt" ]] && exit 2
exit "$code"
