#!/usr/bin/env bash
# 컷오버 랩 기동과 제어 API 어댑터. 랩 JSON 모양에 대한 가정은 이 파일에만 둔다.
# 기준: snutt-v2 parity/src/test/kotlin/com/wafflestudio/snutt/parity/cutover/lab/ (ControlApi.kt, CutoverLab.kt status(),
#       LabPersonas.kt, TrafficLog.kt TrafficSummary). 커밋 990eee22.
#
# 사용법:
#   lab.sh start                         랩을 띄운다(이미 떠 있으면 그대로). LAB_DIR 에서 :parity:cutoverLab, 포트 LAB_FRONT_PORT/LAB_CONTROL_PORT
#   lab.sh stop                          이 스크립트가 띄운 랩을 내린다(컨테이너도 랩의 shutdown hook 이 내린다)
#   lab.sh status                        원본 /status JSON
#   lab.sh phase                         starting | v1 | down | v2
#   lab.sh set-phase <v1|down|v2> [mode] down 의 mode: 503 | refused | reset. v2 는 실제 이관까지 동기로 기다린다
#   lab.sh reset                         처음 상태로 다시 시드
#   lab.sh persona <name> <field>        페르소나 필드(localId, password, email, nickname, token, ...)
#   lab.sh expected-timetable <name>     pre 가 현재 시간표로 고를 시간표(대표, 없으면 기본 이름이 아닌 것, 없으면 첫 시간표): "제목\t첫 강의명\t학기 이름(2026년 2학기)"
#   lab.sh mail-code <email> [len]       그 주소로 온 가장 최근 코드(len=8 이면 html 의 8자 토큰)
#   lab.sh mail-contains <email> <text>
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
export LAB_SINCE="${LAB_SINCE:-$(state_get RUN_START_TS)}"
PIDFILE="$BUILD_DIR/lab.pid"

get()  { curl -fsS --max-time "${2:-20}" "$LAB_CONTROL_URL$1"; }
post() { curl -fsS --max-time "${2:-60}" -X POST "$LAB_CONTROL_URL$1"; }
urlenc() { jq -rn --arg v "$1" '$v|@uri'; }
JQ_PERSONA='.personas[] | select(.name == $name)'

lab_java_pids() { pgrep -f "CutoverLabMain" | while read -r p; do
  tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null | grep -q "cutover.control-port=${LAB_CONTROL_PORT}" && echo "$p"; done; }

cmd="${1:-}"; shift || true
case "$cmd" in
  start)
    if [[ "$(get /status 2>/dev/null | jq -r '.phase' 2>/dev/null)" =~ ^(v1|down|v2)$ ]]; then
      log "랩이 이미 떠 있다 ($LAB_CONTROL_URL, phase $(get /status | jq -r .phase))"; exit 0
    fi
    need_mem 4 "cutover lab"
    mkdir -p "$BUILD_DIR" "$REPORTS_DIR"
    llog="$REPORTS_DIR/lab.log"
    log "랩 기동: $LAB_DIR (front $LAB_FRONT_PORT, control $LAB_CONTROL_PORT) log=$llog"
    (
      cd "${LAB_DIR:?}"
      setsid nohup ./gradlew :parity:cutoverLab \
        -Dcutover.front-port="$LAB_FRONT_PORT" -Dcutover.control-port="$LAB_CONTROL_PORT" \
        -Dcutover.public-base-urls="http://10.0.2.2:$LAB_FRONT_PORT,http://localhost:$LAB_FRONT_PORT" \
        > "$llog" 2>&1 &
      echo $! > "$PIDFILE"
    )
    for i in $(seq 1 120); do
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
        report="$(post "/phase/v2?mode=$mode" 600)"
        printf '%s\n' "$report" > "$REPORTS_DIR/migration-report.json"
        failure="$(jq -r '.failure // empty' <<<"$report")"
        [[ -z "$failure" ]] || die "이관 실패: $failure"
        ;;
      *) die "v1, down, v2 중 하나" ;;
    esac
    [[ "$(get /status | jq -r '.phase')" == "$target" ]] || die "랩 phase 가 $target 이 아니다"
    log "lab phase = $target${2:+ ($2)}"
    ;;
  reset) post /reset 600 >/dev/null; log "lab reset (phase $(get /status | jq -r .phase))" ;;
  persona)
    get /status | jq -r --arg name "${1:?name}" --arg field "${2:?field}" "$JQ_PERSONA | .[\$field] // empty | if type == \"string\" then . else tojson end" ;;
  expected-timetable)
    get /status | jq -r --arg name "${1:?name}" "$JQ_PERSONA"' | .timetables
      | ((map(select(.primary == true)) + map(select(.title != "나의 시간표")) + .)[0]) // empty
      | [.title, ((.lectures // [])[0].courseTitle // ""),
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
  friend-token) get /status | jq -r --arg issuer "${1:?issuer}" '.links.friendLinkTokens[$issuer] // empty' ;;
  notification-links) get /status | jq -r --arg name "${1:?name}" '.links.notificationDeeplinks[$name][]?' ;;
  trigger)
    path="${1:?path}"; shift
    qs=""; for kv in "$@"; do qs+="${qs:+&}${kv%%=*}=$(urlenc "${kv#*=}")"; done
    post "/trigger/$path${qs:+?$qs}" ;;
  pushes)
    q="persona=$(urlenc "${1:?name}")"; [[ -n "${2:-}" ]] && q+="&server=$(urlenc "$2")"
    get "/push?$q" | jq -c '.[]' ;;
  mark) post "/traffic/mark?label=$(urlenc "${1:?label}")" >/dev/null ;;
  # 판정은 랩의 /traffic/summary 와 같은 분류(TrafficLog.kt TrafficSummary)를 트래픽 로그 원본에서 직접 계산한다.
  # 랩 요약은 랩 프로세스가 뜬 뒤 전부를 세고 /reset 해도 로그가 이어져, 같은 랩에서 앞서 돌린 실행의 요청이 섞인다.
  # 그래서 이 실행이 시작한 시각(state RUN_START_TS, pre 시작 표시) 뒤의 요청만 본다.
  summary)
    f="$(get /status | jq -r .trafficLog)"
    jq -c --arg phase "${1:?phase}" --arg client "$LAB_CLIENT" --arg since "$LAB_SINCE" '
      select(.method != "MARK" and .phase == $phase and .client == $client and .ts >= $since)' "$f" \
    | jq -s --arg since "$LAB_SINCE" '
      def line: "\(.method) \(.template) -> \(.status)" + (if (.errcode|type)=="number" then " errcode=\(.errcode)" else "" end)
                + (if (.note|type)=="string" then " (\(.note))" else "" end);
      def counted: group_by(line) | map({what: (.[0]|line), count: length}) | sort_by(-.count);
      { since: $since, total: length, groups: [ {
          requests: length,
          serverErrors: (map(select(.status >= 500)) | counted),
          notServed: (map(select(.status == 404 or .status == 405)) | counted),
          authErrors: (map(select(.errcode == 8192 or .errcode == 8193 or .errcode == 8194)) | counted),
          otherClientErrors: (map(select(.status >= 400 and .status < 500 and .status != 404 and .status != 405
                               and (.errcode == 8192 or .errcode == 8193 or .errcode == 8194 | not))) | counted),
          endpoints: (map("\(.method) \(.template)") | unique) } ] }' ;;
  findings)
    "$0" summary "${1:?phase}" | jq -r '.groups[]? | (
          (.serverErrors[]? | ["5xx", .what, (.count|tostring)]),
          (.notServed[]?    | ["404/405", .what, (.count|tostring)]),
          (.authErrors[]?   | ["auth", .what, (.count|tostring)])
        ) | @tsv' ;;
  traffic-lines)
    phase="${1:?phase}"; re="${2:?regex}"
    f="$(get /status | jq -r .trafficLog)"
    jq -c --arg phase "$phase" --arg client "$LAB_CLIENT" --arg re "$re" '
      select(.phase == $phase and .client == $client and .ts >= ($ENV.LAB_SINCE // ""))
      | select(("\(.method) \(.template) -> \(.status)") | test($re))
      | {ts, method, path, query, status, errcode, note, requestBody, responseBody: ((.responseBody // "") | .[0:400])}' "$f" ;;
  *) sed -n '2,24p' "$0"; exit 2 ;;
esac
