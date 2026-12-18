#!/usr/bin/env bash
# 단계가 끝난 뒤 랩 트래픽 요약에서 이 앱(android/<버전>)의 이상 응답을 가져와 판정한다.
#   - v2 phase: 5xx, 404/405, 인증 errcode(8192~8194) 가 하나라도 있으면 실패(허용 목록 제외)
#   - freeze/switch phase(단계적 컷오버): 같은 기준으로 실패. 앞단이 쓰기를 막은 503 은 기대한 응답이라 5xx 로 세지 않고
#     frozen 으로 기록만 한다(랩 요약의 frozenWrites)
#   - v1/down phase: 기록만 한다
# 랩 요약은 phase 단위 누적이라 v2 의 뒤 단계는 앞 단계 결과를 포함한다. 원본 요약 JSON 과 해당 요청 줄도 남긴다.
# 사용법: check-traffic.sh <phase> <stage-name>
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config

phase="${1:?phase}"; stage="${2:?stage}"
dir="$REPORTS_DIR/traffic"; mkdir -p "$dir"
out="$dir/$stage.tsv"
"$AND_E2E_DIR/scripts/lab.sh" summary "$phase" > "$dir/$stage.summary.json"
"$AND_E2E_DIR/scripts/lab.sh" findings "$phase" > "$out"

ALLOW="$AND_E2E_DIR/traffic-allowlist.tsv"
bad=0
: > "$dir/$stage.evidence.jsonl"
while IFS=$'\t' read -r kind what count; do
  [[ -n "${kind:-}" ]] || continue
  allowed=""
  while IFS=$'\t' read -r pattern reason; do
    [[ -z "$pattern" || "$pattern" == \#* ]] && continue
    if [[ "$what" =~ $pattern ]]; then allowed="$reason"; break; fi
  done < "$ALLOW"
  if [[ -n "$allowed" ]]; then
    log "[$stage] allowed $kind: $what x$count ($allowed)"
  else
    log "[$stage] FINDING $kind: $what x$count"
    bad=$((bad + 1))
    # 증거: 그 요청의 원본 줄(경로, 쿼리, 상태, 응답 본문 앞부분)
    re="$(re_escape "${what%% (*}")"
    "$AND_E2E_DIR/scripts/lab.sh" traffic-lines "$phase" "^${re%% errcode=*}" >> "$dir/$stage.evidence.jsonl" 2>/dev/null || true
  fi
done < "$out"

"$AND_E2E_DIR/scripts/lab.sh" summary "$phase" | jq -r '.groups[]? | .frozenWrites[]? | ["frozen", .what, (.count|tostring)] | @tsv' > "$dir/$stage.frozen.tsv"
[[ -s "$dir/$stage.frozen.tsv" ]] && log "[$stage] 쓰기 차단(503)된 요청: $(wc -l < "$dir/$stage.frozen.tsv") 종류 ($dir/$stage.frozen.tsv)"
if [[ "$phase" =~ ^(v2|freeze|switch)$ && "$bad" -gt 0 ]]; then
  die "[$stage] v2 이상 응답 $bad 종류 ($out, 증거 $dir/$stage.evidence.jsonl)"
fi
log "[$stage] traffic check done (phase=$phase, findings=$bad)"
