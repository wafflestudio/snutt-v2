#!/usr/bin/env bash
# 컷오버 랩 기동과 제어 API 어댑터. 랩 JSON 모양에 대한 가정은 이 파일에만 둔다.
# 기준: snutt-v2 parity/src/test/kotlin/com/wafflestudio/snutt/parity/cutover/lab/ (ControlApi.kt, CutoverLab.kt status(),
#       LabPersonas.kt, TrafficLog.kt TrafficSummary). 커밋 990eee22.
#
# 사용법:
#   lab.sh start                         랩을 띄운다(이미 떠 있으면 그대로). LAB_DIR 에서 :parity:cutoverLab, 포트 LAB_FRONT_PORT/LAB_CONTROL_PORT
#                                        LAB_ARGS 의 -D 인자를 더 넘긴다(외부 덤프: docs/cutover-e2e.md "외부 덤프"). 기동은 LAB_START_TIMEOUT 초(기본 600)까지 기다린다
#   lab.sh stop                          이 스크립트가 띄운 랩을 내린다(컨테이너도 랩의 shutdown hook 이 내린다)
#   lab.sh status                        원본 /status JSON
#   lab.sh phase                         starting | v1 | down | v2 | freeze | verify | switch
#   lab.sh set-phase <v1|down|v2> [mode] down 의 mode: 503 | refused | reset. v2 는 실제 이관까지 동기로 기다린다
#   lab.sh set-phase <freeze|migrate|switch|open>  단계적 컷오버(운영 PR #109). migrate 는 이관과 v2 내부 기동까지 기다려 verify 가 되고,
#                                        open 은 v2 가 된다(docs/cutover-e2e.md "단계적 컷오버")
#   lab.sh reset                         처음 상태로 다시 시드
#   lab.sh persona <name> <field>        페르소나 필드(localId, password, email, nickname, token, ...)
#   lab.sh expected-timetable <name>     pre 가 현재 시간표로 고를 시간표(덤프 페르소나는 앱이 여는 가장 최근에 고친 시간표, 아니면 대표, 없으면 기본 이름이 아닌 것, 없으면 첫 시간표): "제목\t첫 강의명\t학기 이름(2026년 2학기)"
#   lab.sh mail-code <email> [len]       그 주소로 온 가장 최근 코드(len=8 이면 html 의 8자 토큰)
#   lab.sh mail-contains <email> <text>
#   lab.sh feedback-contains <text>      랩이 받은 앱 피드백에 그 글자가 있으면 0
#   lab.sh lecture-id <persona> <year> <semester> <title>  그 학기 강의의 v1 _id(검색 API)
#   lab.sh friend-token <issuer>         v1 이 발급한 친구 초대 requestToken
#   lab.sh notification-links <name>     v1 시절 알림 deeplink(컷오버 직전에 다시 읽은 값)
#   lab.sh trigger <path> [k=v ...]      POST /trigger/<path>
#   lab.sh pushes <name> [server]        캡처된 푸시(JSON 줄마다 하나: title, body, urlScheme, data)
#   lab.sh mark <label>                  트래픽 로그에 표시
#   lab.sh summary <phase>               이 클라이언트(android/<버전>)의 트래픽 요약 JSON(이 실행 시작 뒤만, 아래 설명)
#   lab.sh findings <phase>              이상 응답: 줄마다 "<kind>\t<what>\t<count>"
#   lab.sh traffic-lines <phase> <what-regex>  트래픽 로그 원본에서 해당 요청·응답 줄(증거용)
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require curl jq

LAB_CLIENT="${LAB_CLIENT:-android/$(state_get APP_VERSION)}"
LAB_SINCE_MARK="${LAB_SINCE_MARK:-$(state_get RUN_START_MARK)}"
PIDFILE="$BUILD_DIR/lab.pid"

get()  { curl -fsS --max-time "${2:-20}" "$LAB_CONTROL_URL$1"; }
post() { curl -fsS --max-time "${2:-60}" -X POST "$LAB_CONTROL_URL$1"; }
urlenc() { jq -rn --arg v "$1" '$v|@uri'; }
JQ_PERSONA='.personas[] | select(.name == $name)'

# 이 포트로 뜬 랩 JVM(리눅스·맥 공통으로 ps 로 찾는다)
lab_java_pids() { ps -axww -o pid= -o command= | awk -v port="cutover.control-port=${LAB_CONTROL_PORT}" '($2 ~ /(^|\/)java$/ || index($0, "/bin/java ")) && index($0, "CutoverLabMain") && index($0, port) { print $1 }'; }

cmd="${1:-}"; shift || true
case "$cmd" in
  start)
    if [[ "$(get /status 2>/dev/null | jq -r '.phase' 2>/dev/null)" =~ ^(v1|down|v2|freeze|verify|switch)$ ]]; then
      # 덤프를 달라고 했는데 시드 랩(rich 가 있는 랩)이 떠 있으면 dump-* 페르소나가 없어 뒤 단계가 엉뚱하게 실패한다
      if [[ "${LAB_ARGS:-}" == *cutover.source.mongo-archive* ]] && get /status | jq -e 'any(.personas[]; .name == "rich")' >/dev/null; then
        die "LAB_ARGS 로 덤프를 줬지만 시드 랩이 떠 있다. 'lab.sh stop' 뒤 다시 start"
      fi
      log "랩이 이미 떠 있다 ($LAB_CONTROL_URL, phase $(get /status | jq -r .phase))"; exit 0
    fi
    need_mem 4 "cutover lab"
    mkdir -p "$BUILD_DIR" "$REPORTS_DIR"
    llog="$REPORTS_DIR/lab.log"
    log "랩 기동: ${LAB_DIR:-repo} (front $LAB_FRONT_PORT, control $LAB_CONTROL_PORT) log=$llog"
    (
      cd "${LAB_DIR:-$(cd "$AND_E2E_DIR/../.." && pwd)}"
      detach nohup ./gradlew :parity:cutoverLab \
        -Dcutover.front-port="$LAB_FRONT_PORT" -Dcutover.control-port="$LAB_CONTROL_PORT" \
        -Dcutover.public-base-urls="http://10.0.2.2:$LAB_FRONT_PORT,http://localhost:$LAB_FRONT_PORT" \
        ${LAB_ARGS:-} > "$llog" 2>&1 &
      echo $! > "$PIDFILE"
    )
    for i in $(seq 1 $(( ${LAB_START_TIMEOUT:-600} / 5 ))); do
      grep -q "cutover lab 준비됨" "$llog" 2>/dev/null && break
      if ! kill -0 "$(cat "$PIDFILE")" 2>/dev/null; then
        tail -20 "$llog" >&2; die "랩 프로세스가 끝났다(Gradle 잠금이면 잠시 뒤 다시)"
      fi
      sleep 5
    done
    [[ "$(get /status | jq -r .phase)" == v1 ]] || { tail -20 "$llog" >&2; die "랩이 v1 이 되지 않았다"; }
    log "랩 준비됨 (warnings: $(get /status | jq '.seedWarnings | length'))"
    ;;
  stop)
    if [[ -f "$PIDFILE" ]]; then
      pid="$(cat "$PIDFILE")"
      kill -TERM -- "-$pid" 2>/dev/null || kill -TERM "$pid" 2>/dev/null || true
    fi
    for p in $(lab_java_pids); do kill -TERM "$p" 2>/dev/null || true; done
    for i in $(seq 1 30); do [[ -z "$(lab_java_pids)" ]] && break; sleep 2; done
    rm -f "$PIDFILE"; log "랩 정지"
    ;;
  status) get /status ;;
  phase) get /status | jq -r '.phase' ;;
  set-phase)
    target="${1:?v1|down|v2}"; mode="${2:-503}"
    case "$target" in
      v1) post /phase/v1 >/dev/null ;;
      down) post "/phase/down?mode=$mode" >/dev/null ;;
      v2)
        # 외부 덤프의 이관은 10분을 넘을 수 있다(LAB_CUTOVER_TIMEOUT 초)
        report="$(post "/phase/v2?mode=$mode" "${LAB_CUTOVER_TIMEOUT:-600}")"
        printf '%s\n' "$report" > "$REPORTS_DIR/migration-report.json"
        failure="$(jq -r '.failure // empty' <<<"$report")"
        [[ -z "$failure" ]] || die "이관 실패: $failure"
        ;;
      freeze|switch) post "/phase/$target" >/dev/null ;;
      migrate)
        report="$(post /phase/migrate "${LAB_CUTOVER_TIMEOUT:-600}")"
        printf '%s\n' "$report" > "$REPORTS_DIR/migration-report.json"
        failure="$(jq -r '.failure // empty' <<<"$report")"
        [[ -z "$failure" ]] || die "이관 실패: $failure"
        target=verify
        ;;
      open) post /phase/open >/dev/null; target=v2 ;;
      *) die "v1, down, v2, freeze, migrate, switch, open 중 하나" ;;
    esac
    [[ "$(get /status | jq -r '.phase')" == "$target" ]] || die "랩 phase 가 $target 이 아니다"
    log "lab phase = $target${2:+ ($2)}"
    ;;
  reset) post /reset 600 >/dev/null; log "lab reset (phase $(get /status | jq -r .phase))" ;;
  persona)
    get /status | jq -r --arg name "${1:?name}" --arg field "${2:?field}" "$JQ_PERSONA | .[\$field] // empty | if type == \"string\" then . else tojson end" ;;
  expected-timetable)
    get /status | jq -r --arg name "${1:?name}" "$JQ_PERSONA"' | .timetables
      | ((map(select(.recent == true)) + map(select(.primary == true)) + map(select(.title != "나의 시간표")) + .)[0]) // empty
      | [.title, ((((.lectures // []) | map(select(.timed != false))) + (.lectures // []))[0].courseTitle // ""),
         "\(.year)년 \({"1":"1학기","2":"여름학기","3":"2학기","4":"겨울학기"}[.semester|tostring])"] | @tsv' ;;
  mail-code)
    to="${1:?email}"; len="${2:-6}"
    mails="$(get "/mail?to=$(urlenc "$to")")"
    if [[ "$len" == 8 ]]; then
      # v2 비밀번호 재설정 코드는 base64url 8자라 랩의 6자리 숫자 추출에 걸리지 않는다. 마지막 메일 html 에서 찾는다.
      jq -r 'last | .html // ""' <<<"$mails" | grep -oE '>[[:space:]]*[A-Za-z0-9_-]{8}[[:space:]]*<' | tr -d '<> \t' | tail -1
    else
      jq -r 'map(select(.code != null)) | last | .code // empty' <<<"$mails"
    fi ;;
  mail-contains)
    get "/mail?to=$(urlenc "${1:?email}")" | jq -r '.[] | ((.subject // "") + "\n" + (.html // ""))' | grep -qF -- "${2:?text}" ;;
  # 피드백 캡처(GET /feedback, 앱의 POST /v1/feedback 이 랩 스텁으로 간 것)에 그 글자가 있는가
  feedback-contains) get /feedback | jq -r '.[] | .body.body // ""' | grep -qF -- "${1:?text}" ;;
  # 그 페르소나 토큰으로 강의 검색(POST /v1/search_query, 구앱 v1 경로)을 불러 제목이 같은 첫 강의의 _id. 랩 트래픽에는 e2e-script 로 남는다.
  lecture-id)
    st="$(get /status)"
    curl -fsS --max-time 20 -X POST "http://127.0.0.1:${LAB_FRONT_PORT:-18080}/v1/search_query" \
      -H "x-access-apikey: $(jq -r .apiKeys.android <<<"$st")" -H "x-access-token: $(jq -r --arg name "${1:?persona}" "$JQ_PERSONA | .token" <<<"$st")" \
      -H "x-cutover-client: e2e-script" -H 'content-type: application/json' \
      -d "$(jq -cn --argjson y "${2:?year}" --argjson s "${3:?semester}" --arg t "${4:?title}" '{year: $y, semester: $s, title: $t}')" \
      | jq -r --arg t "$4" 'map(select(.course_title == $t)) | first | ._id // empty' ;;
  friend-token) get /status | jq -r --arg issuer "${1:?issuer}" '.links.friendLinkTokens[$issuer] // empty' ;;
  notification-links) get /status | jq -r --arg name "${1:?name}" '.links.notificationDeeplinks[$name][]?' ;;
  trigger)
    path="${1:?path}"; shift
    qs=""; for kv in "$@"; do qs+="${qs:+&}${kv%%=*}=$(urlenc "${kv#*=}")"; done
    post "/trigger/$path${qs:+?$qs}" ;;
  pushes)
    q="persona=$(urlenc "${1:?name}")"; [[ -n "${2:-}" ]] && q+="&server=$(urlenc "$2")"
    get "/push?$q" | jq -c '.[]' ;;
  mark) post "/traffic/mark?label=$(urlenc "${1:?label}")" | jq -r '.seq // empty' ;;
  # 이 실행의 pre 시작 표시(state RUN_START_MARK) 뒤에 받은 요청만 센다(랩 since=). 표시가 없으면 전부.
  summary)
    q="phase=$(urlenc "${1:?phase}")&client=$(urlenc "$LAB_CLIENT")"
    [[ -n "$LAB_SINCE_MARK" ]] && q+="&since=$(urlenc "$LAB_SINCE_MARK")"
    get "/traffic/summary?$q" ;;
  findings)
    "$0" summary "${1:?phase}" | jq -r '.groups[]? | (
          (.serverErrors[]? | ["5xx", .what, (.count|tostring)]),
          (.notServed[]?    | ["404/405", .what, (.count|tostring)]),
          (.authErrors[]?   | ["auth", .what, (.count|tostring)])
        ) | @tsv' ;;
  traffic-lines)
    phase="${1:?phase}"; re="${2:?regex}"
    export LAB_SINCE_SEQ="$(state_get RUN_START_SEQ)"
    f="$(get /status | jq -r .trafficLog)"
    jq -c --arg phase "$phase" --arg client "$LAB_CLIENT" --arg re "$re" '
      select(.phase == $phase and .client == $client and .seq > ($ENV.LAB_SINCE_SEQ // "0" | tonumber))
      | select(("\(.method) \(.template) -> \(.status)") | test($re))
      | {ts, method, path, query, status, errcode, note, requestBody, responseBody: ((.responseBody // "") | .[0:400])}' "$f" ;;
  *) sed -n '2,26p' "$0"; exit 2 ;;
esac
