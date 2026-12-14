#!/usr/bin/env bash
# 컷오버 E2E 한 번에 돌리기: 랩 하나에 웹(Playwright), Android(에뮬레이터), iOS(시뮬레이터, 맥만)를 붙여
#   랩 기동 → 없는 빌드 만들기 → 웹뷰 서버 띄우기 → pre(v1) → down → 컷오버(실제 이관) → post(v2)
# 를 차례로 돌리고, 모든 리포트를 cutover/out/run-all/<시각>/ 에 모아 summary.md 를 만든다.
# 리눅스와 맥에서 돈다. 대시보드(node cutover/dashboard/server.mjs)의 "시험 실행"도 이 스크립트를 부른다.
#
# 사용법: cutover/run-all.sh
#   ANDROID_VERSION=3.13.2(기본) | 3.13.3-rc.2     Android 빌드
#   CLIENTS="web android"(기본)                    고를 수 있는 것: web android ios (ios 는 맥에서만)
#   KEEP_RUNNING=1                                 끝나도 랩·에뮬레이터·TLS 프록시를 둔다(웹뷰 서버는 끈다. 대시보드 "중지"는 에뮬레이터도 끈다)
#   FRESH_LAB=0                                    이미 떠 있는 랩을 v1 이면 다시 시드하지 않고 그대로 쓴다(기본은 항상 처음 상태로)
#   LIVE_SHOT=0                                    대시보드용 웹 실시간 화면 캡처를 끈다(node cutover/dashboard/server.mjs)
# 종료 코드: 0 = 사람이 상태를 정하지 않은 FAIL 없음, 1 = 그런 FAIL 이 있음(cutover/dashboard/test-cases.json), 2 = 인프라 오류(랩, 빌드, 에뮬레이터, 서버)
#
# 순서와 페르소나: 웹은 webrich·newbie·kakao·multi·friend·unverified·admin, Android 는 rich 와 그 밖의 페르소나,
# iOS 는 자기 묶음(iosrich·iosfriend·iosmulti·iosnewbie·iosunverified, 랩 -Dcutover.ios-personas)을 쓴다.
# 같은 사용자를 서로 바꾸는 단계가 겹치지 않게 pre 는 웹 → Android → iOS, post 는 Android → iOS → 웹 순서다
# (웹 post 는 newbie 탈퇴, multi 비밀번호 변경, unverified 이메일 인증을 한다. Android post 는 그 전에 이들의 생존을 본다).
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CUT="$ROOT/cutover"
WEB="$CUT/web"; AND="$CUT/android"; IOS="$CUT/ios"
ANDROID_VERSION="${ANDROID_VERSION:-3.13.2}"
read -r -a CLIENTS <<<"${CLIENTS:-web android}"
(( ${#CLIENTS[@]} )) || { echo "CLIENTS 가 비었다" >&2; exit 2; }
has() { [[ " ${CLIENTS[*]} " == *" $1 "* ]]; }
for c in "${CLIENTS[@]}"; do
  case "$c" in web|android|ios) ;; *) echo "모르는 클라이언트: $c (web android ios)" >&2; exit 2 ;; esac
done
IS_MAC=0; [[ "$(uname -s)" == Darwin ]] && IS_MAC=1
TS="${RUN_TS:-$(date +%Y%m%d-%H%M%S)}"  # 대시보드가 띄울 때는 회차 이름을 정해서 준다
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
log "시험 회차 $TS: CLIENTS=${CLIENTS[*]} ANDROID_VERSION=$ANDROID_VERSION ($(uname -s) $(uname -m))"
printf '%s\n' "${CLIENTS[@]}" > "$OUT/clients.txt"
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
LAB_STARTED=0  # 이 실행이 랩을 띄웠을 때만 끝에 내린다(사람이 띄워 둔 랩을 사전 검사 실패로 끄지 않게)
cleanup() {
  for p in "${PIDS[@]+"${PIDS[@]}"}"; do kill "$p" 2>/dev/null || true; done
  if [[ "${KEEP_RUNNING:-0}" != 1 ]]; then
    has android && { "$AND/scripts/emu.sh" stop >/dev/null 2>&1 || true; }
    has ios && { ios_env "$IOS/scripts/tls-proxy.sh" stop >/dev/null 2>&1 || true; }
    has ios && { ios_env "$IOS/scripts/sim.sh" shutdown-all >/dev/null 2>&1 || true; }
    (( LAB_STARTED )) && { "$AND/scripts/lab.sh" stop >/dev/null 2>&1 || true; }
  fi
}
trap cleanup EXIT
# 대시보드의 "중지"는 이 프로세스 그룹에 SIGTERM 을 보낸다. 그때도 cleanup 이 돌게 exit 로 바꾼다.
trap 'log "중지 신호를 받았다"; infra "중지됨(신호)"; exit 2' TERM INT HUP

# iOS 스크립트 환경: 실행 결과는 이 회차 디렉터리에, 빌드와 테스트 CA 는 회차와 상관없이 cutover/ios/.build 에 둔다.
# 랩에서는 iOS 전용 페르소나(PERSONA_PREFIX=ios → iosrich …)를 쓴다.
IOS_BUILD_DIR="${IOS_BUILD_DIR:-$IOS/.build}"
ios_env() { OUT_DIR="$OUT/ios" IOS_BUILD_DIR="$IOS_BUILD_DIR" LAB_CONTROL_URL="$LAB_CONTROL_URL" PERSONA_PREFIX=ios "$@"; }

sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }
web_key_sha() { curl -fsS "$LAB_CONTROL_URL/status" | jq -r '.apiKeys.web' | tr -d '\n' | sha256 | cut -c1-12; }
web_build_ok() {  # <app>
  local f="$WEB/.build/out/$1-lab.json"
  [[ -f "$f" ]] || return 1
  [[ "$(jq -r .apiUrl "$f")" == "$LAB_API_URL" ]] || return 1
  [[ "$1" == ev-web ]] || [[ "$(jq -r .apiKeySha "$f")" == "$(web_key_sha)" ]]
}
wait_http() { local i; for i in $(seq 1 60); do curl -fs -o /dev/null -m 2 "$1" && return 0; sleep 2; done; return 1; }

# ---- 0. 이 머신에서 돌 수 있는지 ----------------------------------------------
missing=()
need() { command -v "$1" >/dev/null 2>&1 || missing+=("$1($2)"); }
need curl 공통; need jq 공통; need java "랩(Gradle)"; need docker "랩 컨테이너"; need python3 요약
has web && { need node 웹; need fnm "웹 빌드"; }
has android && { need node "웹뷰 서버"; need fnm "웹뷰 빌드"; need perl Android; }
if has ios; then
  (( IS_MAC )) || { infra "iOS 는 맥에서만 돌릴 수 있다"; exit 2; }
  need xcrun iOS; need maestro iOS; need caddy iOS; need magick iOS; need mise "iOS 빌드"; need mint "iOS 빌드"
  [[ "$(bash -c 'echo ${BASH_VERSINFO[0]}')" -ge 4 ]] || missing+=("bash 4 이상(iOS 스크립트, brew install bash)")
fi
if (( ${#missing[@]} )); then infra "필요한 명령이 없다: ${missing[*]}"; exit 2; fi

# ---- 1. 랩 ----------------------------------------------------------------
lab_was_up=0
[[ "$(curl -fsS -m 3 "$LAB_CONTROL_URL/status" 2>/dev/null | jq -r .phase 2>/dev/null)" =~ ^(v1|down|v2)$ ]] && lab_was_up=1
(( lab_was_up )) || LAB_STARTED=1
"$AND/scripts/lab.sh" start >> "$LOG" 2>&1 || { infra "랩 기동 실패($OUT/android/lab.log)"; exit 2; }
if [[ "$(curl -fsS "$LAB_CONTROL_URL/status" | jq -r .phase)" != v1 ]]; then
  log "랩이 v1 이 아니라 다시 시드한다"; "$AND/scripts/lab.sh" reset >> "$LOG" 2>&1 || { infra "랩 reset 실패"; exit 2; }
elif (( lab_was_up )) && [[ "${FRESH_LAB:-1}" == 1 ]]; then
  # 앞 실행이 pre 에서 멈췄으면 v1 이어도 사용자 데이터가 바뀌어 있다. 시험 1회는 처음 상태에서 시작한다.
  log "이미 떠 있던 랩을 처음 상태로 다시 시드한다(FRESH_LAB=0 이면 건너뛴다)"
  "$AND/scripts/lab.sh" reset >> "$LOG" 2>&1 || { infra "랩 reset 실패"; exit 2; }
fi
curl -fsS "$LAB_CONTROL_URL/status" | jq '{runId, trafficLog, seedWarnings}' > "$OUT/lab-status.json"
if has ios && [[ -z "$(curl -fsS "$LAB_CONTROL_URL/status" | jq -r '.personas[] | select(.name == "iosrich") | .name')" ]]; then
  infra "랩에 iOS 페르소나(iosrich …)가 없다. 랩을 끄고 다시 띄운다(:parity:cutoverLab 은 기본으로 -Dcutover.ios-personas=true)"; exit 2
fi

# ---- 2. 빌드 ----------------------------------------------------------------
# 강의평·테마 마켓 웹뷰는 웹 E2E 와 Android 앱(에뮬레이터 웹뷰)이 같이 쓴다.
web_apps=()
has web && web_apps=(webclient ev-web theme-market)
has android && ! has web && web_apps=(ev-web theme-market)
if (( ${#web_apps[@]} )); then
  for app in "${web_apps[@]}"; do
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
if has ios; then
  # 같은 태그, 같은 랩 API 키로 만든 빌드가 있으면 다시 빌드하지 않는다(처음에는 30분 이상 걸린다).
  ios_tag="${IOS_TAG:-$(sed -n 's/^IOS_TAG=//p' "$IOS/config.env" 2>/dev/null | tail -1 | tr -d '"')}"
  ios_tag="${ios_tag:-appstore/v4.3.3-fix-kakao-login}"
  ios_info="$IOS_BUILD_DIR/build-info.txt"
  ios_key_sha="$(curl -fsS "$LAB_CONTROL_URL/status" | jq -r '.apiKeys.ios' | tr -d '\n' | sha256 | cut -c1-12)"
  ios_cfg() { local v; v="$(eval "echo \${$1:-}")"; [[ -n "$v" ]] || v="$(sed -n "s/^$1=//p" "$IOS/config.env" 2>/dev/null | tail -1 | tr -d '"')"; echo "${v:-$2}"; }
  ios_api="https://$(ios_cfg TLS_HOST localhost):$(ios_cfg API_TLS_PORT 18443)"
  ios_conf="$(ios_cfg BUILD_CONFIGURATION Prod)"
  if [[ ! -d "$IOS_BUILD_DIR/SNUTT.app" ]] || ! grep -qx "tag=$ios_tag" "$ios_info" 2>/dev/null \
     || ! grep -qx "api_key_sha256_12=$ios_key_sha" "$ios_info" 2>/dev/null \
     || ! grep -qx "api_server_url=$ios_api" "$ios_info" 2>/dev/null \
     || ! grep -qx "configuration=$ios_conf" "$ios_info" 2>/dev/null; then
    log "iOS 빌드: $ios_tag ($ios_conf, $ios_api)"
    ios_env "$IOS/scripts/build-app.sh" >> "$OUT/build-ios.log" 2>&1 || { infra "iOS 빌드 실패($OUT/build-ios.log)"; exit 2; }
  fi
  mkdir -p "$OUT/ios"; cp "$ios_info" "$OUT/ios/build-info.txt"  # 이 회차가 쓴 빌드(대시보드가 버전을 읽는다)
fi

# ---- 3. 웹뷰 서버(강의평 15174, 테마 마켓 15175): 데스크톱 Playwright 와 에뮬레이터 웹뷰가 같이 쓴다 ----
# iOS 시뮬레이터 웹뷰는 쓰지 않는다: 앱이 https 로 여는 페이지가 http 랩 API 를 부르면 WKWebView 가 막는다(cutover/ios/README.md).
for app in $( (has web || has android) && echo ev-web theme-market); do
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

ios_stage() { ios_env "$IOS/scripts/run-cutover.sh" "$1"; }

# ---- 4. pre(v1) ----------------------------------------------------------------
has web && step web pre web_stage pre
has android && step android pre "$AND/scripts/run-cutover.sh" pre
has ios && step ios pre ios_stage pre

# ---- 5. down ----------------------------------------------------------------
curl -fsS -X POST "$LAB_CONTROL_URL/phase/down?mode=503" >/dev/null || infra "down 전환 실패"
has web && step web down web_stage down
# Android down 은 모드마다 v1 ↔ down 을 오가고 down(503) 으로 끝난다.
has android && step android down "$AND/scripts/run-cutover.sh" down
has ios && step ios down ios_stage down

# ---- 6. 컷오버 ----------------------------------------------------------------
curl -fsS -X POST "$LAB_CONTROL_URL/phase/down?mode=503" >/dev/null || true
report="$(curl -fsS -m 900 -X POST "$LAB_CONTROL_URL/phase/v2?mode=503")" || { infra "컷오버 호출 실패"; exit 2; }
printf '%s\n' "$report" > "$OUT/migration-report.json"
[[ -z "$(jq -r '.failure // empty' <<<"$report")" ]] || { infra "이관 실패: $(jq -r .failure <<<"$report")"; exit 2; }
log "컷오버 완료: $(jq -c '{totalMs, migrationMs}' <<<"$report")"

# ---- 7. post(v2) ----------------------------------------------------------------
has android && step android post "$AND/scripts/run-cutover.sh" post
has ios && step ios post ios_stage post
has web && step web post web_stage post

# ---- 8. 요약 ----------------------------------------------------------------
python3 -I "$CUT/summarize-run.py" "$OUT" > "$OUT/summary.md"
# 실패를 어떻게 볼지는 사람이 대시보드에서 정한다. 상태를 정하지 않은 FAIL 이 있으면 1.
node "$CUT/dashboard/server.mjs" --check "$TS" >> "$OUT/summary.md"
code=$?
log "요약: $OUT/summary.md (exit $code)"
[[ -s "$OUT/infra-errors.txt" ]] && exit 2
exit "$code"
