#!/usr/bin/env bash
# 3단계 AI agent 자유 사용 시험의 기록과 판정. 판정은 이 스크립트가 랩 트래픽과 logcat 으로만 한다(AI 판단을 쓰지 않는다).
# 앱을 쓰는 쪽(사람이나 agent, .claude/skills/cutover-explore)은 start 와 finish 사이에 앱을 쓰고 note 로 한 일을 남긴다.
#
# 사용법:
#   explore.sh start [persona] [minutes]   랩이 v2 인지, 에뮬레이터에 앱이 있는지 본 뒤 트래픽 표시(explore-<시각>)를 넣고 logcat 을 비운다.
#                                          기록 디렉터리 cutover-state/explore/<시각>/ 을 찍는다. persona 기본 rich, minutes 기본 25
#   explore.sh note <해 본 것> <본 것> [스크린샷 이름]   한 일을 actions.jsonl 에 한 줄 남긴다. 이름을 주면 지금 화면을 shots/ 에 찍어 붙인다
#   explore.sh finish                      표시 뒤 v2 트래픽(android/* 클라이언트)과 logcat 으로 판정해 result.json 을 쓴다
#   explore.sh status                      진행 중인 기록 디렉터리와 지난 시간
#   explore.sh abort                       판정하지 않고 진행 중인 시험을 접는다(랩을 reset 해 표시가 사라졌을 때 등). result.json 은 invalid
#
# 판정: 표시 뒤 android/* 요청의 5xx, 404/405, 인증 errcode(8192~8194)가 cutover/android/traffic-allowlist.tsv 밖에서 하나라도 있거나,
#       logcat 에 앱의 FATAL EXCEPTION 또는 ANR 이 있으면 FAIL. 그 밖의 4xx 는 기록만 한다.
# 종료 코드(finish): 0 = PASS, 1 = FAIL, 2 = 판정할 수 없음(랩·에뮬레이터 없음, 표시 뒤 앱 요청 0건이고 크래시도 없음).
#   2 이면 진행 중 표시를 남긴다. 원인을 고쳐 finish 를 다시 하거나 abort 한다.
source "$(cd "$(dirname "${BASH_SOURCE[0]}")/../android/scripts" && pwd)/common.sh"
load_config
require curl jq

CUT="$(cd "$AND_E2E_DIR/.." && pwd)"
BASE="$(cd "$CUT/.." && pwd)/cutover-state/explore"
CURRENT="$BASE/current"
ALLOW="$AND_E2E_DIR/traffic-allowlist.tsv"
CLIENT_PREFIX="${EXPLORE_CLIENT_PREFIX:-android/}"

get() { curl -fsS --max-time 20 "$LAB_CONTROL_URL$1"; }
post() { curl -fsS --max-time 20 -X POST "$LAB_CONTROL_URL$1"; }
urlenc() { jq -rn --arg v "$1" '$v|@uri'; }
current_dir() {
  [[ -f "$CURRENT" ]] || die "진행 중인 3단계 시험이 없다(explore.sh start)"
  cat "$CURRENT"
}
infra() { log "판정할 수 없음: $*"; exit 2; }

cmd="${1:-}"; shift || true
case "$cmd" in
  start)
    persona="${1:-rich}"; minutes="${2:-25}"
    [[ "$minutes" =~ ^[0-9]+$ ]] || die "minutes 는 숫자(분)다: $minutes"
    [[ ! -f "$CURRENT" ]] || die "이미 진행 중이다: $(cat "$CURRENT") (explore.sh finish 먼저)"
    phase="$(get /status 2>/dev/null | jq -r .phase)" || infra "랩이 없다($LAB_CONTROL_URL)"
    [[ "$phase" == v2 ]] || die "랩이 v2 가 아니다(phase=$phase). 3단계는 컷오버 뒤에 한다(KEEP_RUNNING=1 cutover/run-all.sh 또는 lab.sh set-phase v2)"
    adbs get-state >/dev/null 2>&1 || infra "에뮬레이터가 없다($SERIAL, cutover/android/scripts/emu.sh boot)"
    version="$(adbs shell dumpsys package "$APP_ID" 2>/dev/null | tr -d '\r' | sed -n 's/^ *versionName=//p' | head -1)"
    [[ -n "$version" ]] || infra "에뮬레이터에 $APP_ID 가 없다"
    id="$(date +%Y%m%d-%H%M%S)"; dir="$BASE/$id"; mark="explore-$id"
    mkdir -p "$dir/shots"
    post "/traffic/mark?label=$(urlenc "$mark")" >/dev/null || infra "트래픽 표시 실패"
    adbs logcat -G 16M >/dev/null 2>&1 || true
    adbs logcat -c 2>/dev/null || true
    jq -n --arg id "$id" --arg client android --arg appVersion "$version" --arg persona "$persona" \
      --argjson minutes "$minutes" --arg mark "$mark" --arg startedAt "$(date '+%Y-%m-%dT%H:%M:%S%z')" --argjson startedEpoch "$(date +%s)" \
      --arg labRunId "$(get /status | jq -r .runId)" \
      '{id: $id, client: $client, appVersion: $appVersion, persona: $persona, minutes: $minutes, mark: $mark, startedAt: $startedAt, startedEpoch: $startedEpoch, labRunId: $labRunId}' \
      > "$dir/session.json"
    : > "$dir/actions.jsonl"
    echo "$dir" > "$CURRENT"
    log "3단계 시작: $dir (앱 $version, $persona, ${minutes}분, 표시 $mark)"
    echo "$dir"
    ;;
  note)
    did="${1:?해 본 것}"; saw="${2:?본 것}"; shot="${3:-}"
    dir="$(current_dir)"; file=""
    if [[ -n "$shot" ]]; then
      n="$(( $(wc -l < "$dir/actions.jsonl") + 1 ))"
      file="shots/$(printf '%02d' "$n")-${shot//[^A-Za-z0-9_-]/_}.png"
      adbs exec-out screencap -p > "$dir/$file" || { log "스크린샷 실패"; rm -f "$dir/$file"; file=""; }
    fi
    jq -cn --arg at "$(date '+%Y-%m-%dT%H:%M:%S%z')" --arg did "$did" --arg saw "$saw" --arg shot "$file" \
      '{at: $at, did: $did, saw: $saw} + (if $shot == "" then {} else {shot: $shot} end)' >> "$dir/actions.jsonl"
    ;;
  status)
    dir="$(current_dir)"
    started="$(jq -r .startedEpoch "$dir/session.json")"
    echo "$dir  지난 $(( ($(date +%s) - started) / 60 ))분 / $(jq -r .minutes "$dir/session.json")분  기록 $(wc -l < "$dir/actions.jsonl" | tr -d ' ')줄"
    ;;
  abort)
    dir="$(current_dir)"
    jq -n --slurpfile s "$dir/session.json" --slurpfile actions "$dir/actions.jsonl" --arg at "$(date '+%Y-%m-%dT%H:%M:%S%z')" \
      '$s[0] + {finishedAt: $at, status: "invalid", reason: "abort", actions: $actions}' > "$dir/result.json"
    rm -f "$CURRENT"
    log "3단계 시험을 판정하지 않고 접었다: $dir"
    ;;
  finish)
    dir="$(current_dir)"
    mark="$(jq -r .mark "$dir/session.json")"
    get "/traffic/summary?phase=v2&since=$(urlenc "$mark")" > "$dir/traffic-summary.json" || infra "트래픽 요약을 읽지 못했다"
    groups="$(jq --arg p "$CLIENT_PREFIX" '[.groups[]? | select(.client | startswith($p))]' "$dir/traffic-summary.json")"
    requests="$(jq '[.[].requests] | add // 0' <<<"$groups")"
    # 이상 응답: kind, what, count, 허용 이유
    findings="[]"
    while IFS=$'\t' read -r kind what count; do
      [[ -n "${kind:-}" ]] || continue
      reason=""
      while IFS=$'\t' read -r pattern why; do
        [[ -z "$pattern" || "$pattern" == \#* ]] && continue
        if [[ "$what" =~ $pattern ]]; then reason="$why"; break; fi
      done < "$ALLOW"
      findings="$(jq -c --arg k "$kind" --arg w "$what" --argjson c "$count" --arg r "$reason" \
        '. + [{kind: $k, what: $w, count: $c} + (if $r == "" then {} else {allowed: $r} end)]' <<<"$findings")"
    done < <(jq -r '.[] | (
        (.serverErrors[]? | ["5xx", .what, (.count|tostring)]),
        (.notServed[]?    | ["404/405", .what, (.count|tostring)]),
        (.authErrors[]?   | ["auth", .what, (.count|tostring)])
      ) | @tsv' <<<"$groups")
    other="$(jq -c '[.[].otherClientErrors[]?]' <<<"$groups")"
    # 크래시: FATAL EXCEPTION 다음 줄의 Process 가 이 앱이거나, 이 앱의 ANR
    adbs logcat -d -b main,system,crash -v threadtime > "$dir/logcat.txt" 2>/dev/null || infra "logcat 을 읽지 못했다"
    crashes="$(awk -v app="$APP_ID" '
      /FATAL EXCEPTION/ { fatal = $0; next }
      fatal != "" { if (index($0, "Process: " app)) print fatal; fatal = "" }
      /ANR in / && index($0, app) { print }' "$dir/logcat.txt" | jq -R . | jq -sc .)"
    nbad="$(jq '[.[] | select(.allowed == null)] | length' <<<"$findings")"; ncrash="$(jq length <<<"$crashes")"
    # 크래시가 있으면 앱 요청이 0건이어도 FAIL 이다(앱이 랩에 닿기 전에 죽은 경우). 둘 다 없으면 판정할 수 없다.
    if (( nbad > 0 || ncrash > 0 )); then status=failed; elif (( requests == 0 )); then status=invalid; else status=passed; fi
    jq -n --slurpfile s "$dir/session.json" --arg status "$status" --arg finishedAt "$(date -Iseconds)" \
      --argjson requests "$requests" --argjson findings "$findings" --argjson other "$other" --argjson crashes "$crashes" \
      --slurpfile actions "$dir/actions.jsonl" \
      '$s[0] + {finishedAt: $finishedAt, status: $status, requests: $requests, findings: $findings, otherClientErrors: $other, crashes: $crashes, actions: $actions}' \
      > "$dir/result.json"
    [[ "$status" != invalid ]] || infra "표시 뒤 ${CLIENT_PREFIX}* 요청이 0건이고 크래시도 없다($dir/traffic-summary.json). 고쳐서 finish 를 다시 하거나 abort"
    rm -f "$CURRENT"
    log "3단계 판정: $status (요청 $requests, 이상 응답 ${nbad}종류, 크래시 ${ncrash}건, 기록 $(wc -l < "$dir/actions.jsonl" | tr -d ' ')줄) → $dir/result.json"
    [[ "$status" == passed ]]
    ;;
  *) sed -n '2,16p' "$0"; exit 2 ;;
esac
