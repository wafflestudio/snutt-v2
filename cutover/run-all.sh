#!/usr/bin/env bash
# 컷오버 E2E 한 번에 돌리기: 랩 하나에 웹(Playwright), Android(에뮬레이터), iOS(시뮬레이터, 맥만)를 붙여
#   랩 기동 → 없는 빌드 만들기 → 웹뷰 서버 띄우기 → pre(v1) → down → 컷오버(실제 이관) → post(v2)
# 를 차례로 돌리고, 모든 리포트를 cutover-state/run-all/<시각>-<머신>/ 에 모아 summary.md 를 만든다(git 에 올리는 범위는 cutover-state/.gitignore).
# 운영 덤프 모드 회차는 회차 디렉터리에 .gitignore(*)를 둬 git 에 올라가지 않는다.
# 리눅스와 맥에서 돈다. 대시보드(node cutover/dashboard/server.mjs)의 "시험 실행"도 이 스크립트를 부른다.
#
# 사용법: cutover/run-all.sh
#   ANDROID_VERSION=3.13.2(기본) | 3.13.3-rc.2     Android 빌드
#   CLIENTS="web android"(기본)                    고를 수 있는 것: web android ios (ios 는 맥에서만)
#   KEEP_RUNNING=1                                 끝나도 랩·에뮬레이터·TLS 프록시를 둔다(웹뷰 서버는 끈다. 대시보드 "중지"는 에뮬레이터도 끈다)
#   FRESH_LAB=0                                    이미 떠 있는 랩을 v1 이면 다시 시드하지 않고 그대로 쓴다(기본은 항상 처음 상태로)
#   LIVE_SHOT=0                                    대시보드용 웹 실시간 화면 캡처를 끈다(node cutover/dashboard/server.mjs)
#   DUMP_DIR=<dir>                                 운영 덤프 모드: <dir>/snutt.archive.gz, <dir>/snutt-ev.sql.gz 로 랩을 띄운다(docs/cutover-e2e.md "외부 덤프").
#                                                  웹·iOS 는 시드 페르소나 로그인에 묶여 SKIP, Android 는 dump-* 페르소나 토큰 주입 생존 확인만(pre → 컷오버 → post-survival)
#   DUMP_PERSONAS="dump-local-android …"           덤프 모드에서 Android 가 돌 페르소나(기본은 아래 DUMP_PERSONAS_DEFAULT)
#   CUTOVER_FLOW=staged                            운영 PR #109 의 단계적 컷오버로 돈다: pre → freeze(v1 조회만, 쓰기 503) → 이관(v1 은 계속 조회)
#                                                  → verify(내부 v2) → switch(조회 v2, 쓰기 503) → open(v2). 이관 결과와 기존 사용자 생존만 본다
#                                                  (API 확인 cutover/staged/check-api.sh, Android freeze·post-survival, 웹 post-survival). iOS·덤프 모드는 안 된다
#   CUTOVER_MACHINE=<이름>                         회차 이름 뒤에 붙는 머신 이름(기본 hostname). 여러 사람의 회차가 겹치지 않게 한다
#   ONLY=<test case id 줄들> | ONLY_FILE=<파일>    선택 실행: 대시보드 test case id(한 줄에 하나. 웹 테스트 이름에 쉼표가 있어 줄로 나눈다)만 다시 돈다.
#                                                  고른 것이 기대는 준비만 돈다(웹은 그 앱의 pre 스펙 전체, Android 는 필요한 페르소나 로그인·보관과
#                                                  앞 플로). 고른 down 이 없으면 down 구간을 건너뛴다. 못 도는 것(iOS, 운영 덤프 전용, 단계적 컷오버 전용)은
#                                                  이유와 함께 only-skipped.tsv 에 남긴다. 고른 목록은 회차의 only.txt 와 run.log 에 남는다. 시드 랩·기본 흐름(down)에서만
# 종료 코드: 0 = 사람이 상태를 정하지 않은 FAIL 없음, 1 = 그런 FAIL 이 있음(cutover-state/test-cases/), 2 = 인프라 오류(랩, 빌드, 에뮬레이터, 서버)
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
for c in "${CLIENTS[@]}"; do
  case "$c" in web|android|ios) ;; *) echo "모르는 클라이언트: $c (web android ios)" >&2; exit 2 ;; esac
done
# 운영 덤프 모드. 덤프에는 시드 페르소나(rich, webrich, iosrich …)와 그 비밀번호가 없어 웹·iOS 는 돌 수 없다(iOS 는 토큰 주입 경로도 없다).
# Android 는 기기를 가진 전형과 경계 사용자를 토큰 주입으로 띄워 생존만 본다. dump-guest 는 이관 규칙상 v2 에서 토큰이 통하지 않는 것이 기대값이다.
DUMP_PERSONAS_DEFAULT="dump-local-android dump-kakao-android dump-google-android dump-heavy dump-extreme dump-multi-auth dump-unverified dump-guest"
FLOW="${CUTOVER_FLOW:-down}"
[[ "$FLOW" == down || "$FLOW" == staged ]] || { echo "CUTOVER_FLOW 는 down 또는 staged" >&2; exit 2; }
DUMP=0; SKIPPED=()
if [[ -n "${DUMP_DIR:-}" ]]; then
  DUMP=1
  [[ "$DUMP_DIR" != *[[:space:]]* ]] || { echo "DUMP_DIR 에 공백이 있으면 안 된다(Gradle -D 인자로 넘긴다)" >&2; exit 2; }
  [[ -f "$DUMP_DIR/snutt.archive.gz" && -f "$DUMP_DIR/snutt-ev.sql.gz" ]] || { echo "DUMP_DIR 에 snutt.archive.gz 와 snutt-ev.sql.gz 가 있어야 한다" >&2; exit 2; }
  DUMP_DIR="$(cd "$DUMP_DIR" && pwd)"
  export LAB_ARGS="${LAB_ARGS:-} -Dcutover.source.mongo-archive=$DUMP_DIR/snutt.archive.gz -Dcutover.source.ev-dump=$DUMP_DIR/snutt-ev.sql.gz"
  # 운영 덤프는 복원과 선정에 약 2분, 이관에 약 4분 30초가 걸린다(이 PC). 느린 머신을 생각해 넉넉히 기다린다.
  export LAB_START_TIMEOUT="${LAB_START_TIMEOUT:-1800}" LAB_CUTOVER_TIMEOUT="${LAB_CUTOVER_TIMEOUT:-3600}"
  read -r -a DUMP_PERSONAS <<<"${DUMP_PERSONAS:-$DUMP_PERSONAS_DEFAULT}"
  kept=()
  for c in "${CLIENTS[@]}"; do
    if [[ "$c" == android ]]; then kept+=("$c"); else SKIPPED+=("$c"); fi
  done
  CLIENTS=("${kept[@]+"${kept[@]}"}")
fi
if [[ "$FLOW" == staged ]]; then
  [[ -z "${DUMP_DIR:-}" ]] || { echo "CUTOVER_FLOW=staged 는 시드 랩에서만 돈다(DUMP_DIR 없이)" >&2; exit 2; }
  kept=()
  for c in "${CLIENTS[@]}"; do
    if [[ "$c" == ios ]]; then SKIPPED+=("$c"); else kept+=("$c"); fi
  done
  CLIENTS=("${kept[@]+"${kept[@]}"}")
fi
# 선택 실행(ONLY, ONLY_FILE): 대시보드 test case id 를 한 줄에 하나씩
ONLY_IDS=()
if [[ -n "${ONLY_FILE:-}" ]]; then
  [[ -f "$ONLY_FILE" ]] || { echo "ONLY_FILE 이 없다: $ONLY_FILE" >&2; exit 2; }
  while IFS= read -r x || [[ -n "$x" ]]; do x="${x%$'\r'}"; [[ -n "$x" ]] && ONLY_IDS+=("$x"); done < "$ONLY_FILE"
fi
while IFS= read -r x; do [[ -n "$x" ]] && ONLY_IDS+=("$x"); done <<<"${ONLY:-}"
ONLY_MODE=0; (( ${#ONLY_IDS[@]} )) && ONLY_MODE=1
if (( ONLY_MODE )); then
  [[ -z "${DUMP_DIR:-}" ]] || { echo "선택 실행(ONLY)은 시드 랩에서만 돈다(DUMP_DIR 없이)" >&2; exit 2; }
  [[ "$FLOW" == down ]] || { echo "선택 실행(ONLY)은 기본 흐름(CUTOVER_FLOW=down)에서만 돈다" >&2; exit 2; }
fi
has() { [[ " ${CLIENTS[*]+"${CLIENTS[*]}"} " == *" $1 "* ]]; }
IS_MAC=0; [[ "$(uname -s)" == Darwin ]] && IS_MAC=1
STATE="$ROOT/cutover-state"
# 회차 이름 <시각>-<머신>: 대시보드 stamp() 와 같은 규칙. 대시보드가 띄울 때는 회차 이름을 정해서 준다
MACHINE="$(printf '%s' "${CUTOVER_MACHINE:-$(hostname -s 2>/dev/null || hostname)}" | tr '[:upper:]' '[:lower:]' | tr -cs 'a-z0-9-' '-' | sed 's/^-*//; s/-*$//')"
TS="${RUN_TS:-$(date +%Y%m%d-%H%M%S)-${MACHINE:-local}}"
OUT="$STATE/run-all/$TS"
mkdir -p "$OUT"
# 운영 덤프 회차는 실제 사용자 한 사람의 수치(페르소나 설명, 화면, 로그)가 남으므로 git 에 올리지 않는다.
(( DUMP )) && printf '%s\n' '# 운영 덤프 모드 회차: 실제 사용자 정보가 남으므로 git 에 올리지 않는다(cutover/run-all.sh).' '*' > "$OUT/.gitignore"
LOG="$OUT/run.log"
export LAB_CONTROL_URL="${LAB_CONTROL_URL:-http://127.0.0.1:18081}"
export LAB_API_URL="${LAB_API_URL:-http://localhost:18080}"
export REPORTS_DIR="$OUT/android" APP_VERSION="$ANDROID_VERSION"
# 대시보드(cutover/dashboard)의 실시간 화면: 웹 테스트가 지금 보는 페이지를 여기에 1초마다 남긴다. LIVE_SHOT=0 이면 끈다.
export LIVE_SHOT_DIR="${LIVE_SHOT_DIR:-$STATE/live}"
rm -f "$LIVE_SHOT_DIR"/web-* 2>/dev/null || true

log() { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" | tee -a "$LOG" >&2; }
log "시험 회차 $TS: CUTOVER_FLOW=$FLOW CLIENTS=${CLIENTS[*]+"${CLIENTS[*]}"} ANDROID_VERSION=$ANDROID_VERSION ($(uname -s) $(uname -m))$( (( DUMP )) && echo " 운영 덤프 모드")"
printf '%s\n' "${CLIENTS[@]+"${CLIENTS[@]}"}" > "$OUT/clients.txt"
STEPS="$OUT/steps.tsv"; : > "$STEPS"
# 돌리지 않은 클라이언트·단계: "client\tstage\t이유". 실패가 아니다(summary.md 단계 표에 SKIP 으로, 대시보드에 안내로 보인다).
SKIPS="$OUT/skipped.tsv"; : > "$SKIPS"
skip() { printf '%s\t%s\t%s\n' "$1" "$2" "$3" >> "$SKIPS"; log "== $1 $2 SKIP: $3"; }
for c in "${SKIPPED[@]+"${SKIPPED[@]}"}"; do
  if [[ "$FLOW" == staged ]]; then skip "$c" all "단계적 컷오버(CUTOVER_FLOW=staged)는 웹·Android 만 붙였다"
  else skip "$c" all "운영 덤프 모드: 시드 페르소나 로그인에 묶여 있어 돌 수 없다"; fi
done

# ---- 선택 실행: 고른 test case 를 클라이언트·구간으로 나눈다 ----------------------------------------
# WEB_SEL: "<단계>\t<앱>\t<테스트 이름 | *(그 단계 전체: 트래픽 판정은 그 구간 화면 스펙이 다 돌아야 뜻이 있다)>"
# ANDROID_ONLY: id 의 "android:" 뒤(run-cutover.sh 가 앞 플로·페르소나를 정한다)
WEB_SEL=(); ANDROID_ONLY=""; ONLY_SKIPS="$OUT/only-skipped.tsv"
only_skip() { printf '%s\t%s\n' "$1" "$2" >> "$ONLY_SKIPS"; log "선택 실행 SKIP: $1 ($2)"; }
if (( ONLY_MODE )); then
  printf '%s\n' "${ONLY_IDS[@]}" > "$OUT/only.txt"; : > "$ONLY_SKIPS"
  log "선택 실행(ONLY) ${#ONLY_IDS[@]}개:"; printf '  %s\n' "${ONLY_IDS[@]}" | tee -a "$LOG" >&2
  want_clients=()
  for id in "${ONLY_IDS[@]}"; do
    if [[ "$id" =~ ^web:traffic:(webclient|ev-web|theme-market):(pre|down|post-survival|post-features|post-fresh)$ ]]; then
      c=web; sel="${BASH_REMATCH[2]}"$'\t'"${BASH_REMATCH[1]}"$'\t*'
    elif [[ "$id" =~ ^web:(tests/(webclient|ev-web|theme-market)/[^/:]+\.(pre|down|post-survival|post-features|post-fresh)\.spec\.ts):(.+)$ ]]; then
      [[ -f "$WEB/${BASH_REMATCH[1]}" ]] || { only_skip "$id" "웹 스펙 파일이 없다"; continue; }
      c=web; sel="${BASH_REMATCH[3]}"$'\t'"${BASH_REMATCH[2]}"$'\t'"${BASH_REMATCH[4]}"
    elif [[ "$id" == android:post:post_expect_logout ]]; then
      only_skip "$id" "운영 덤프 전용: 이관 규칙상 v2 로 토큰을 옮기지 않는 덤프 페르소나(dump-guest)에만 돈다. 시드 랩에는 그런 사용자가 없다"; continue
    elif [[ "$id" == android:freeze:* ]]; then
      only_skip "$id" "단계적 컷오버(CUTOVER_FLOW=staged) 전용 구간이다. 선택 실행은 기본 흐름에서만 돈다"; continue
    elif [[ "$id" =~ ^android:(pre|down|post):.+$ ]]; then
      c=android; sel="${id#android:}"
    elif [[ "$id" == ios:* ]]; then
      only_skip "$id" "선택 실행은 웹·Android 만 한다(iOS 는 맥에서 CLIENTS=ios 전체 실행으로)"; continue
    elif [[ "$id" =~ ^l[13]: ]]; then
      only_skip "$id" "2단계 test case 가 아니다(1·3단계는 대시보드 단계별 실행으로 돌린다)"; continue
    else
      only_skip "$id" "모르는 test case id"; continue
    fi
    has "$c" || { only_skip "$id" "CLIENTS 에 $c 가 없다"; continue; }
    if [[ "$c" == web ]]; then WEB_SEL+=("$sel"); else ANDROID_ONLY+="$sel"$'\n'; fi
    [[ " ${want_clients[*]-} " == *" $c "* ]] || want_clients+=("$c")
  done
  # 고른 것이 없는 클라이언트는 붙이지 않는다(빌드 검사, 에뮬레이터 기동, 단계 모두 건너뛴다)
  CLIENTS=(); for c in web android; do [[ " ${want_clients[*]-} " == *" $c "* ]] && CLIENTS+=("$c"); done
  printf '%s\n' "${CLIENTS[@]+"${CLIENTS[@]}"}" > "$OUT/clients.txt"
  export ANDROID_ONLY
  if (( ${#CLIENTS[@]} == 0 )); then
    log "선택 실행: 돌 수 있는 test case 가 없다"
    python3 -I "$CUT/summarize-run.py" "$OUT" > "$OUT/summary.md"
    node "$CUT/dashboard/server.mjs" --check "$TS" >> "$OUT/summary.md"
    exit $?
  fi
  log "선택 실행: CLIENTS=${CLIENTS[*]}"
fi
# web_only <단계> <앱>: 선택 실행에서 이 앱의 이 단계를 어떻게 돌지. "*" = 전체, 정규식 = 그 테스트만(--grep), 빈 값 = 돌지 않는다.
# pre 는 고른 것이 하나라도 있는 앱의 pre 스펙 전체다(post·down 스펙이 그 상태·기준 화면을 읽는다).
web_only() {
  local s="$1" app="$2" line st a t re=""
  for line in "${WEB_SEL[@]+"${WEB_SEL[@]}"}"; do
    IFS=$'\t' read -r st a t <<<"$line"
    [[ "$a" == "$app" ]] || continue
    [[ "$s" == pre || ( "$st" == "$s" && "$t" == '*' ) ]] && { echo '*'; return; }
    [[ "$st" == "$s" ]] || continue
    re+="${re:+|}$(printf '%s' "$t" | sed -e 's/[][\.^$|?*+(){}/]/\\&/g')"
  done
  printf '%s' "$re"
}
web_has() {  # web_has <단계>...: 이 단계들에서 돌 웹 테스트가 있는가(전체 실행이면 늘 참)
  (( ONLY_MODE )) || return 0
  local s a; for s; do for a in webclient ev-web theme-market; do [[ -n "$(web_only "$s" "$a")" ]] && return 0; done; done; return 1
}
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
[[ "$(curl -fsS -m 3 "$LAB_CONTROL_URL/status" 2>/dev/null | jq -r .phase 2>/dev/null)" =~ ^(v1|down|v2|freeze|verify|switch)$ ]] && lab_was_up=1
# 떠 있는 랩의 종류(시드 랩에는 rich 가 있다)가 이번 모드와 다르면 다시 시드해도 소용없으므로 내리고 다시 띄운다.
if (( lab_was_up )); then
  lab_dump=1; curl -fsS "$LAB_CONTROL_URL/status" | jq -e 'any(.personas[]?; .name == "rich")' >/dev/null && lab_dump=0
  if (( lab_dump != DUMP )); then
    log "떠 있는 랩이 $( (( lab_dump )) && echo 덤프 || echo 시드) 랩이라 내리고 다시 띄운다"
    "$AND/scripts/lab.sh" stop >> "$LOG" 2>&1 || true
    lab_was_up=0
  fi
fi
(( lab_was_up )) || LAB_STARTED=1
# 덤프 랩은 컨테이너 안에 덤프 전체가 있으므로 이 실행이 쓴 랩이면(다시 시드했어도) 끝에 내린다(KEEP_RUNNING=1 이면 둔다).
(( DUMP )) && LAB_STARTED=1
"$AND/scripts/lab.sh" start >> "$LOG" 2>&1 || { infra "랩 기동 실패($OUT/android/lab.log)"; exit 2; }
if [[ "$(curl -fsS "$LAB_CONTROL_URL/status" | jq -r .phase)" != v1 ]]; then
  log "랩이 v1 이 아니라 다시 시드한다"; "$AND/scripts/lab.sh" reset >> "$LOG" 2>&1 || { infra "랩 reset 실패"; exit 2; }
elif (( lab_was_up )) && [[ "${FRESH_LAB:-1}" == 1 ]]; then
  # 앞 실행이 pre 에서 멈췄으면 v1 이어도 사용자 데이터가 바뀌어 있다. 시험 1회는 처음 상태에서 시작한다.
  log "이미 떠 있던 랩을 처음 상태로 다시 시드한다(FRESH_LAB=0 이면 건너뛴다)"
  "$AND/scripts/lab.sh" reset >> "$LOG" 2>&1 || { infra "랩 reset 실패"; exit 2; }
fi
curl -fsS "$LAB_CONTROL_URL/status" | jq '{runId, trafficLog, seedWarnings}' > "$OUT/lab-status.json"
if (( DUMP )); then
  # 고른 페르소나 중 랩에 있는 것만 돈다. 이름과 선정 설명, 기대(토큰이 v2 로 옮겨지는지)만 남긴다(토큰·이메일·닉네임·시간표는 남기지 않는다).
  # 분포 리포트는 집계값만 있는 파일이라 회차 디렉터리에 복사한다(덤프 회차라 git 에 올리지 않는다).
  curl -fsS "$LAB_CONTROL_URL/status" | jq --arg want "${DUMP_PERSONAS[*]}" '
    ($want | split(" ") | map(select(. != ""))) as $w
    | [$w[] as $n | .personas[] | select(.name == $n)
       | {name, description, expect: (if .ids.legacyTokenMigrated == false then "logout" else "survive" end)}]' > "$OUT/dump-personas.json"
  read -r -a present <<<"$(jq -r 'map(.name) | join(" ")' "$OUT/dump-personas.json")"
  for n in "${DUMP_PERSONAS[@]}"; do
    [[ " ${present[*]+"${present[*]}"} " == *" $n "* ]] || log "덤프 랩에 $n 가 없다(그 셀에 맞는 사용자가 없었다). 건너뛴다"
  done
  profile="$(curl -fsS "$LAB_CONTROL_URL/status" | jq -r '.dumpProfile // empty')"
  [[ -n "$profile" && -f "$profile" ]] && cp "$profile" "$OUT/dump-profile.md"
  if has android && (( ${#present[@]} == 0 )); then infra "덤프 랩에 고른 페르소나(${DUMP_PERSONAS[*]})가 하나도 없다"; exit 2; fi
  # run-cutover.sh: 로그인 페르소나 없이 토큰 주입 페르소나만
  export PERSONAS="" SOCIAL_PERSONAS="${present[*]+"${present[*]}"}"
fi
if has ios && [[ -z "$(curl -fsS "$LAB_CONTROL_URL/status" | jq -r '.personas[] | select(.name == "iosrich") | .name')" ]]; then
  infra "랩에 iOS 페르소나(iosrich …)가 없다. 랩을 끄고 다시 띄운다(:parity:cutoverLab 은 기본으로 -Dcutover.ios-personas=true)"; exit 2
fi

# ---- 2. 빌드 ----------------------------------------------------------------
# 강의평·테마 마켓 웹뷰는 웹 E2E 와 Android 앱(에뮬레이터 웹뷰)이 같이 쓴다.
web_apps=()
has web && web_apps=(webclient ev-web theme-market)
# 덤프 모드의 Android 는 생존 확인만 해 웹뷰를 열지 않는다
has android && ! has web && (( ! DUMP )) && web_apps=(ev-web theme-market)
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
for app in $( (has web || has android) && (( ! DUMP )) && echo ev-web theme-market); do
  port=15174; [[ "$app" == theme-market ]] && port=15175
  (cd "$WEB" && exec node build/serve.mjs "$app" lab) >> "$OUT/serve-$app.log" 2>&1 &
  PIDS+=($!)
  path=/api/health-check
  wait_http "http://localhost:$port$path" 2>/dev/null || { infra "웹 서버 $app 가 뜨지 않는다"; exit 2; }
done
export REUSE_SERVERS=1 WEB_BAKED_API_PORT=18080

if has android; then "$AND/scripts/emu.sh" boot >> "$LOG" 2>&1 || { infra "에뮬레이터 기동 실패"; exit 2; }; fi

web_stage() {  # <stage>: 앱별로 나눠 돈다(메모리). 리포트를 OUT/web 으로 복사한다.
  # post 는 Android·iOS 와 같은 하위 단계(post-survival → post-features → post-links → post-fresh)를 차례로 돈다.
  # 웹에는 post-links 스펙이 없어 stage.mjs 가 건너뛴다(skipped.tsv 에 남긴다).
  # 선택 실행이면 고른 테스트가 있는 앱만, 고른 테스트만(--grep) 돈다(web_only).
  local stage="$1" rc=0 first=1 apps s sel args subs=("$1")
  [[ "$stage" == post ]] && subs=(post-survival post-features post-links post-fresh)
  for s in "${subs[@]}"; do
    rm -rf "$WEB/reports/$s"  # 손으로 돌린 이전 실행의 리포트(예: 앱 묶음 하나로 돈 것)가 이 회차에 섞이지 않게 한다
    for apps in webclient ev-web theme-market; do
      args=()
      if (( ONLY_MODE )); then
        sel="$(web_only "$s" "$apps")"
        [[ -n "$sel" ]] || continue
        [[ "$sel" == '*' ]] || args=("--grep=$sel")
        log "선택 실행: 웹 $s $apps ${args[*]:-(스펙 전체)}"
      fi
      (cd "$WEB" && KEEP_STATE=$((1 - first)) APPS="$apps" node scripts/stage.mjs "$s" ${args[@]+"${args[@]}"}) || rc=1
      first=0
    done
    [[ -d "$WEB/reports/$s" ]] || continue
    mkdir -p "$OUT/web/$s"; cp -r "$WEB/reports/$s/." "$OUT/web/$s/" 2>/dev/null || true
  done
  return $rc
}

ios_stage() { ios_env "$IOS/scripts/run-cutover.sh" "$1"; }

# ---- 4. pre(v1) ----------------------------------------------------------------
has web && step web pre web_stage pre
has android && step android pre "$AND/scripts/run-cutover.sh" pre
(( DUMP )) && ! has android && log "Android 를 고르지 않아 랩 기동과 컷오버(이관)만 잰다"
has ios && step ios pre ios_stage pre

# ---- 5~7. 단계적 컷오버(CUTOVER_FLOW=staged) ------------------------------------------
# 운영 런북(PR #109) 순서. 랩 앞단이 Istio VirtualService 대신 쓰기 차단(freeze.yaml)과 목적지 전환(route-v2.yaml)을 한다.
if [[ "$FLOW" == staged ]]; then
  API_CHECK="$CUT/staged/check-api.sh"
  phase_to() { curl -fsS -m "${2:-60}" -X POST "$LAB_CONTROL_URL/phase/$1"; }
  # freeze: v1 은 조회만, 쓰기는 앞단이 503 JSON
  phase_to freeze >/dev/null || { infra "freeze 전환 실패"; exit 2; }
  log "랩 freeze: v1 조회만, 쓰기 503"
  step api freeze "$API_CHECK" freeze "$OUT/staged"
  has android && step android freeze "$AND/scripts/run-cutover.sh" freeze
  # 이관: v1 은 freeze 로 계속 조회를 받는다. 끝나면 v2 를 내부로만 띄운다(verify)
  report="$(phase_to migrate "${LAB_CUTOVER_TIMEOUT:-900}")" || { infra "이관 호출 실패"; exit 2; }
  printf '%s\n' "$report" > "$OUT/migration-report.json"
  [[ -z "$(jq -r '.failure // empty' <<<"$report")" ]] || { infra "이관 실패: $(jq -r .failure <<<"$report")"; exit 2; }
  log "이관 완료(v1 조회 유지): $(jq -c '{totalMs, migrationMs, v2StartMs}' <<<"$report")"
  step api verify "$API_CHECK" verify "$OUT/staged"
  # switch: 공개 조회를 v2 로, 쓰기는 여전히 503
  phase_to switch >/dev/null || { infra "switch 전환 실패"; exit 2; }
  log "랩 switch: 조회 v2, 쓰기 503"
  step api switch "$API_CHECK" switch "$OUT/staged"
  has android && step android post-survival "$AND/scripts/run-cutover.sh" post-survival
  # open: v2 에 쓰기를 연다
  phase_to open >/dev/null || { infra "open 전환 실패"; exit 2; }
  log "랩 open: v2"
  step api open "$API_CHECK" open "$OUT/staged"
  has web && step web post-survival web_stage post-survival
  python3 -I "$CUT/summarize-run.py" "$OUT" > "$OUT/summary.md"
  node "$CUT/dashboard/server.mjs" --check "$TS" >> "$OUT/summary.md"
  code=$?
  # API 확인 실패는 대시보드 test case 가 아니라서 --check 가 모른다. 따로 실패로 본다.
  grep -q $'\tFAIL\t' "$OUT"/staged/*.tsv 2>/dev/null && code=1
  log "요약: $OUT/summary.md (exit $code)"
  [[ -s "$OUT/infra-errors.txt" ]] && exit 2
  exit "$code"
fi

# ---- 5. down ----------------------------------------------------------------
curl -fsS -X POST "$LAB_CONTROL_URL/phase/down?mode=503" >/dev/null || infra "down 전환 실패"
# 선택 실행: 고른 down test case 가 없으면 그 클라이언트의 down 을 건너뛴다(Android 는 생존 확인 post_resume 이 쓸 인스턴스가 필요하면 그것만 넘긴다)
android_needs() { (( ! ONLY_MODE )) || "$AND/scripts/run-cutover.sh" only-needs "$1" 2>/dev/null; }
if has web && web_has down; then step web down web_stage down
elif has web; then log "선택 실행: 웹 down 은 고른 것이 없어 건너뛴다"; fi
# Android down 은 모드마다 v1 ↔ down 을 오가고 down(503) 으로 끝난다. rich 로 하므로 덤프 모드에서는 돌지 않는다.
if has android && (( DUMP )); then skip android down "rich 전용 단계(덤프 랩에는 rich 가 없다)"
elif has android && android_needs down; then step android down "$AND/scripts/run-cutover.sh" down
elif has android; then log "선택 실행: Android down 은 고른 것이 없어 건너뛴다"; fi
has ios && step ios down ios_stage down

# ---- 6. 컷오버 ----------------------------------------------------------------
curl -fsS -X POST "$LAB_CONTROL_URL/phase/down?mode=503" >/dev/null || true
report="$(curl -fsS -m "${LAB_CUTOVER_TIMEOUT:-900}" -X POST "$LAB_CONTROL_URL/phase/v2?mode=503")" || { infra "컷오버 호출 실패"; exit 2; }
printf '%s\n' "$report" > "$OUT/migration-report.json"
[[ -z "$(jq -r '.failure // empty' <<<"$report")" ]] || { infra "이관 실패: $(jq -r .failure <<<"$report")"; exit 2; }
log "컷오버 완료: $(jq -c '{totalMs, migrationMs}' <<<"$report")"

# ---- 7. post(v2) ----------------------------------------------------------------
# 덤프 모드는 생존 확인만 한다(기능 워크, 링크, 새 흐름은 시드 페르소나의 데이터를 전제한다).
if has android && (( DUMP )); then step android post "$AND/scripts/run-cutover.sh" post-survival
elif has android; then step android post "$AND/scripts/run-cutover.sh" post; fi
has ios && step ios post ios_stage post
if has web && web_has post-survival post-features post-fresh; then
  skip web post-links "웹에는 링크·푸시 단계가 없다(딥링크와 푸시는 앱 기능)"
  step web post web_stage post
fi

# ---- 8. 요약 ----------------------------------------------------------------
python3 -I "$CUT/summarize-run.py" "$OUT" > "$OUT/summary.md"
# 실패를 어떻게 볼지는 사람이 대시보드에서 정한다. 상태를 정하지 않은 FAIL 이 있으면 1.
node "$CUT/dashboard/server.mjs" --check "$TS" >> "$OUT/summary.md"
code=$?
log "요약: $OUT/summary.md (exit $code)"
[[ -s "$OUT/infra-errors.txt" ]] && exit 2
exit "$code"
