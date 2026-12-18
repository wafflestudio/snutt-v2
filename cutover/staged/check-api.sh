#!/usr/bin/env bash
# 단계적 컷오버(운영 PR #109) 단계마다 기존 사용자의 v1 토큰으로 API 를 불러 판정한다. 운영 런북의 check_session·check_blocked 를 옮겼다.
#
#   check-api.sh freeze <out>  공개 주소(v1, 쓰기 차단): 페르소나마다 내 정보·시간표 목록·시간표·알림 조회가 되고, 그 값을 <out>/v1/ 에 남긴다.
#                              쓰기 요청(시간표 만들기·지우기, 로그인, 강의평 좋아요, 내 정보 수정)은 503 + errcode 0, 강의 검색 POST 는 통과
#   check-api.sh verify <out>  내부 v2(/status backends.v2, 운영의 port-forward): 같은 토큰으로 조회가 되고 freeze 때 v1 값과 같다
#   check-api.sh switch <out>  공개 주소(v2, 쓰기 차단): verify 와 같은 비교 + 쓰기는 여전히 503
#   check-api.sh open <out>    공개 주소(v2): 모든 페르소나의 토큰이 살아 있고, 시간표를 만들고 다시 읽고 지울 수 있다
#
# 결과는 <out>/<단계>.tsv("검사\t페르소나\tPASS|FAIL\t설명"). FAIL 이 하나라도 있으면 종료 코드 1.
# 비교하는 값: 사용자 id·아이디·이메일, 시간표 id 집합, 시간표마다 제목(이관이 같은 학기 같은 제목에 붙이는 " (n)" 은 허용)·학기·강의 id 집합.
set -uo pipefail
step="${1:?freeze|verify|switch|open}"; OUT="${2:?out dir}"
LAB_CONTROL_URL="${LAB_CONTROL_URL:-http://127.0.0.1:18081}"
PUBLIC="${LAB_API_URL:-http://localhost:18080}"
mkdir -p "$OUT/v1" "$OUT/$step"
RESULT="$OUT/$step.tsv"; : > "$RESULT"
status="$(curl -fsS "$LAB_CONTROL_URL/status")" || { echo "랩 /status 에 닿지 않는다" >&2; exit 2; }
APIKEY="$(jq -r '.apiKeys.android' <<<"$status")"
phase="$(jq -r .phase <<<"$status")"
expect_phase() { [[ "$phase" == "$1" ]] || { echo "$step 은 랩 phase '$1' 에서 돈다(지금 '$phase')" >&2; exit 2; }; }
case "$step" in
  freeze) expect_phase freeze; BASE="$PUBLIC" ;;
  verify) expect_phase verify; BASE="$(jq -r '.backends.v2 // empty' <<<"$status")"; [[ -n "$BASE" ]] || { echo "v2 가 떠 있지 않다" >&2; exit 2; } ;;
  switch) expect_phase switch; BASE="$PUBLIC" ;;
  open) expect_phase v2; BASE="$PUBLIC" ;;
  *) sed -n '2,12p' "$0" >&2; exit 2 ;;
esac

fails=0
record() {  # record <검사> <페르소나> <ok 0|1> <설명>
  local verdict=PASS; [[ "$3" == 0 ]] || { verdict=FAIL; fails=$((fails + 1)); }
  printf '%s\t%s\t%s\t%s\n' "$1" "$2" "$verdict" "$4" >> "$RESULT"
  printf '[%s] %-5s %-22s %-14s %s\n' "$step" "$verdict" "$1" "$2" "$4" >&2
}

# call <method> <path> <token> [body]: 본문은 $BODY, 상태는 $CODE
call() {
  local args=(-sS -o "$OUT/$step/.body" -w '%{http_code}' --max-time 10 -X "$1"
    -H "x-access-apikey: $APIKEY" -H 'x-os-type: android' -H 'x-app-version: 3.13.2' -H 'x-cutover-client: staged-check')
  [[ -n "$3" ]] && args+=(-H "x-access-token: $3")
  [[ -n "${4:-}" ]] && args+=(-H 'content-type: application/json' --data "$4")
  CODE="$(curl "${args[@]}" "$BASE$2" 2>/dev/null)" || CODE=000
  BODY="$(cat "$OUT/$step/.body" 2>/dev/null)"
}

# 조회 묶음: 사용자, 시간표 목록, 시간표마다 상세, 알림. 정규화한 값을 stdout 에 JSON 으로.
read_user() {  # read_user <persona> <token>
  local name="$1" token="$2" me tables details="[]" id
  call GET /v1/users/me "$token"
  if [[ "$CODE" != 200 ]]; then record read-me "$name" 1 "GET /v1/users/me -> $CODE $(head -c 200 <<<"$BODY")"; return 1; fi
  me="$(jq -c '{id: (._id // .id), localId, email, nickname}' <<<"$BODY")"
  call GET /v1/tables "$token"
  if [[ "$CODE" != 200 ]]; then record read-tables "$name" 1 "GET /v1/tables -> $CODE"; return 1; fi
  tables="$BODY"
  for id in $(jq -r '.[]._id' <<<"$tables"); do
    call GET "/v1/tables/$id" "$token"
    if [[ "$CODE" != 200 ]]; then record read-table "$name" 1 "GET /v1/tables/$id -> $CODE"; return 1; fi
    details="$(jq -c --argjson d "$details" '$d + [{id: ._id, title, year, semester,
      lectures: ([.lecture_list[]? | ._id] | sort)}]' <<<"$BODY")"
  done
  call GET "/v1/notification?offset=0&limit=20" "$token"
  if [[ "$CODE" != 200 ]] || ! jq -e 'type == "array"' <<<"$BODY" >/dev/null 2>&1; then
    record read-notification "$name" 1 "GET /v1/notification -> $CODE"; return 1
  fi
  jq -n --argjson me "$me" --argjson t "$details" --argjson n "$(jq length <<<"$BODY")" \
    '{me: $me, timetables: ($t | sort_by(.id)), notifications: $n}'
}

# 쓰기 차단: 앞단이 503 + 운영 점검 본문(errcode 0)으로 답해야 한다
check_blocked() {  # check_blocked <method> <path> <token> [body]
  call "$1" "$2" "$3" "${4:-}"
  local ok=1
  [[ "$CODE" == 503 ]] && jq -e '.errcode == 0 and (.displayTitle | type == "string")' <<<"$BODY" >/dev/null 2>&1 && ok=0
  record blocked "$1 $2" "$ok" "-> $CODE $(head -c 120 <<<"$BODY")"
}

check_writes_blocked() {
  local token; token="$(jq -r '.personas[] | select(.name == "rich") | .token' <<<"$status")"
  check_blocked POST /v1/tables "$token" '{"year":2026,"semester":3,"title":"쓰기 차단 확인"}'
  check_blocked DELETE /v1/tables/000000000000000000000000 "$token"
  check_blocked POST /v1/auth/login_local "" '{"id":"labrich","password":"labpass12"}'
  check_blocked POST /v1/ev-service/v1/evaluations/1/likes "$token"
  check_blocked PUT /v1/user/info "$token" '{"email":"blocked@snu.ac.kr"}'
  # 강의 검색 POST 는 freeze.yaml 이 통과시킨다
  call POST /v1/search_query "$token" '{"year":2026,"semester":3,"title":"운영체제","limit":5}'
  record search-allowed rich "$([[ "$CODE" == 200 ]] && echo 0 || echo 1)" "POST /v1/search_query -> $CODE"
}

compare() {  # compare <persona> <now.json>: freeze 때 v1 값과 비교
  local name="$1" now="$2" before="$OUT/v1/$1.json" diff
  [[ -f "$before" ]] || { record compare "$name" 1 "freeze 때 남긴 v1 값이 없다($before)"; return; }
  diff="$(jq -n --slurpfile a "$before" --slurpfile b "$now" '
    def norm: .title |= sub(" \\([0-9]+\\)$"; "");
    ($a[0]) as $v1 | ($b[0]) as $v2 |
    [ (if $v1.me != $v2.me then "사용자 \($v1.me) -> \($v2.me)" else empty end),
      (($v1.timetables | map(.id)) as $i1 | ($v2.timetables | map(.id)) as $i2 |
        if $i1 != $i2 then "시간표 id: 빠짐 \($i1 - $i2), 생김 \($i2 - $i1)" else empty end),
      ($v1.timetables[] as $t | ($v2.timetables[] | select(.id == $t.id)) as $u |
        if ($t | norm) != ($u | norm) then "시간표 \($t.id): \($t | del(.lectures)) -> \($u | del(.lectures)), 강의 빠짐 \($t.lectures - $u.lectures) 생김 \($u.lectures - $t.lectures)" else empty end),
      (if $v1.notifications != $v2.notifications then "알림 수 \($v1.notifications) -> \($v2.notifications)" else empty end)
    ] | join("; ")')" || { record compare "$name" 1 "비교 jq 실패"; return; }
  diff="$(jq -r . <<<"$diff")"
  if [[ -z "$diff" ]]; then
    record compare "$name" 0 "시간표 $(jq '.timetables | length' "$now")개, 강의 $(jq '[.timetables[].lectures | length] | add // 0' "$now")개 같음"
  else
    record compare "$name" 1 "$diff"
  fi
}

# 토큰이 있는 페르소나(시드 + iOS 묶음). admin 은 관리자라 뺀다.
mapfile -t PERSONAS < <(jq -r '.personas[] | select(.token != null and .token != "" and .name != "admin") | .name' <<<"$status")
token_of() { jq -r --arg n "$1" '.personas[] | select(.name == $n) | .token' <<<"$status"; }

case "$step" in
  freeze)
    for name in "${PERSONAS[@]}"; do
      if read_user "$name" "$(token_of "$name")" > "$OUT/v1/$name.json"; then
        record read "$name" 0 "v1 조회(시간표 $(jq '.timetables | length' "$OUT/v1/$name.json")개)"
      else rm -f "$OUT/v1/$name.json"; fi
    done
    check_writes_blocked
    ;;
  verify|switch)
    for name in "${PERSONAS[@]}"; do
      read_user "$name" "$(token_of "$name")" > "$OUT/$step/$name.json" && compare "$name" "$OUT/$step/$name.json"
    done
    [[ "$step" == switch ]] && check_writes_blocked
    ;;
  open)
    for name in "${PERSONAS[@]}"; do
      call GET /v1/users/me "$(token_of "$name")"
      record token "$name" "$([[ "$CODE" == 200 ]] && echo 0 || echo 1)" "GET /v1/users/me -> $CODE"
    done
    token="$(token_of rich)"; title="쓰기 재개 $(date +%H%M%S)"
    call POST /v1/tables "$token" "$(jq -nc --arg t "$title" '{year: 2026, semester: 3, title: $t}')"
    id="$(jq -r --arg t "$title" '(if type == "array" then . else [.] end) | map(select(.title == $t))[0]._id // empty' <<<"$BODY" 2>/dev/null)"
    record write-create rich "$([[ "$CODE" == 200 && -n "$id" ]] && echo 0 || echo 1)" "POST /v1/tables -> $CODE id=${id:-없음}"
    if [[ -n "$id" ]]; then
      call GET "/v1/tables/$id" "$token"
      record write-read rich "$([[ "$CODE" == 200 ]] && jq -e --arg t "$title" '.title == $t' <<<"$BODY" >/dev/null && echo 0 || echo 1)" "GET /v1/tables/$id -> $CODE"
      call DELETE "/v1/tables/$id" "$token"
      record write-delete rich "$([[ "$CODE" == 200 ]] && echo 0 || echo 1)" "DELETE /v1/tables/$id -> $CODE"
    fi
    ;;
esac
rm -f "$OUT/$step/.body"
echo "[$step] FAIL $fails 건 ($RESULT)" >&2
(( fails == 0 ))
