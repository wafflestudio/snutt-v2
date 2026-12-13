#!/usr/bin/env bash
# 단계가 끝난 뒤 랩 트래픽 요약에서 이 클라이언트(ios/<버전>)의 이상 응답을 가져와 판정한다.
#   - v2 phase: 5xx, 404/405, 인증 errcode(8192~8194) 가 하나라도 있으면 실패(허용 목록 제외)
#   - v1/down phase: 기록만 한다(기준선)
# 랩 요약은 phase 단위 누적이라 v2 의 뒤 단계는 앞 단계 결과를 포함한다.
# 사용법: check-traffic.sh <phase> <stage-name>
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config

phase="${1:?phase}"; stage="${2:?stage}"
out="$OUT_DIR/traffic/$stage.tsv"
mkdir -p "$(dirname "$out")"
"$IOS_E2E_DIR/scripts/lab.sh" findings "$phase" > "$out"

# 허용 목록: 줄마다 "<what 정규식>\t<이유>". what 은 랩 요약 문자열 "GET /v1/... -> 401 errcode=8193 (note)".
ALLOW="$IOS_E2E_DIR/traffic-allowlist.tsv"
bad=0
while IFS=$'\t' read -r kind what count; do
  [[ -n "${kind:-}" ]] || continue
  allowed=0
  if [[ -f "$ALLOW" ]]; then
    while IFS=$'\t' read -r pattern _reason; do
      [[ -z "$pattern" || "$pattern" == \#* ]] && continue
      if [[ "$what" =~ $pattern ]]; then allowed=1; break; fi
    done < "$ALLOW"
  fi
  if (( allowed )); then
    log "[$stage] allowed $kind: $what x$count"
  else
    log "[$stage] FINDING $kind: $what x$count"
    bad=$((bad + 1))
  fi
done < "$out"

if [[ "$phase" == "v2" && "$bad" -gt 0 ]]; then
  die "[$stage] v2 단계 이상 응답 $bad 종류 ($out)"
fi
log "[$stage] traffic check done (phase=$phase, findings=$bad)"
