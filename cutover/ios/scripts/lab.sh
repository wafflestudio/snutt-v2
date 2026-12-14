#!/usr/bin/env bash
# 컷오버 랩 제어 API 어댑터. 랩 JSON 모양에 대한 가정은 이 파일에만 둔다.
# 기준: snutt-v2 parity/src/test/kotlin/com/wafflestudio/snutt/parity/cutover/lab/ControlApi.kt, CutoverLab.kt status(),
#       LabPersonas.kt Persona.toStatus(), Captures.kt, TrafficLog.kt TrafficSummary (커밋 990eee22 기준).
#
# 사용법:
#   lab.sh status                        원본 /status JSON
#   lab.sh phase                         starting | v1 | down | v2
#   lab.sh set-phase <down|v2>           전환. v2 는 down → v1 정지 → 실제 이관 → v2 기동을 한 번에 하고 끝날 때까지 응답하지 않는다
#   lab.sh api-key                       iOS 레거시 API 키(랩 v1·v2 가 같은 테스트 키로 검증)
#   lab.sh persona <name> <field>        페르소나 필드(localId, password, email, nickname, token, ...)
#   lab.sh expected-timetable <name>     컷오버 때 앱이 보고 있게 할 시간표: 대표 시간표, 없으면 첫 시간표. "제목\t첫 강의명"
#   lab.sh search-lecture <name>         검색·추가·제거에 쓸 강의명(같은 학기 다른 시간표에만 있는 강의)
#   lab.sh mail-code <email>             그 주소로 온 가장 최근 코드. 랩은 6자리 숫자만 뽑으므로 8자 재설정 코드는 html 에서 찾는다
#   lab.sh mail-contains <email> <text>
#   lab.sh friend-token <issuer>         v1 이 발급한 친구 초대 requestToken
#   lab.sh notification-links <name>     v1 시절 알림 deeplink(컷오버 직전에 다시 읽은 값)
#   lab.sh trigger <path> [k=v ...]      POST /trigger/<path> (notification, vacancy, diary, friend-request)
#   lab.sh push-apns <name> [server]     캡처된 푸시를 APNs 페이로드로 바꿔 줄마다 하나씩(JSON)
#   lab.sh mark <label>                  트래픽 로그에 표시
#   lab.sh findings <phase>              이 클라이언트의 이상 응답: 줄마다 "<kind>\t<what>\t<count>"
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require curl jq

: "${LAB_CONTROL_URL:?LAB_CONTROL_URL 이 필요하다}"
# 트래픽 로그의 클라이언트 이름은 x-os-type/x-app-version 으로 정해진다(TrafficLog.clientLabel → "ios/4.3.3").
# build-app.sh 가 MARKETING_VERSION 을 태그 버전으로 맞추는 이유 중 하나다.
LAB_CLIENT="${LAB_CLIENT:-ios/${MARKETING_VERSION:-4.3.3}}"

get()  { curl -fsS --max-time "${2:-20}" "$LAB_CONTROL_URL$1"; }
post() { curl -fsS --max-time "${2:-60}" -X POST "$LAB_CONTROL_URL$1"; }
urlenc() { jq -rn --arg v "$1" '$v|@uri'; }

JQ_PERSONA='.personas[] | select(.name == $name)'

# 스크립트는 역할 이름(rich, friend, multi, newbie, unverified)을 쓰고, 랩에서는 PERSONA_PREFIX 를 붙인 이름(iosrich …)을 찾는다.
# 랩이 iOS 전용 묶음을 만들어 Android 와 한 랩에서 돌아도 서로의 사용자를 바꾸지 않는다(LabPersonas.kt, -Dcutover.ios-personas).
# 프리픽스 없는 원래 페르소나를 쓰려면 PERSONA_PREFIX= (빈 값)으로 준다.
PERSONA_PREFIX="${PERSONA_PREFIX-ios}"
lab_name() { if [[ -n "$PERSONA_PREFIX" && "$1" != "$PERSONA_PREFIX"* ]]; then echo "$PERSONA_PREFIX$1"; else echo "$1"; fi; }

cmd="${1:-}"; shift || true
case "$cmd" in
  status) get /status ;;
  phase) get /status | jq -r '.phase' ;;
  set-phase)
    target="${1:?down|v2}"
    case "$target" in
      down) post /phase/down >/dev/null ;;
      v2)
        # 동기 호출. MigrationReport 를 돌려주고, 이관이 실패하면 failure 가 차 있고 down 에 머문다.
        report="$(post /phase/v2 "${LAB_PHASE_TIMEOUT_SEC:-5400}")"
        mkdir -p "$OUT_DIR"; printf '%s\n' "$report" > "$OUT_DIR/migration-report.json"
        failure="$(jq -r '.failure // empty' <<<"$report")"
        [[ -z "$failure" ]] || die "이관 실패: $failure"
        ;;
      *) die "down 또는 v2" ;;
    esac
    [[ "$(get /status | jq -r '.phase')" == "$target" ]] || die "랩 phase 가 $target 이 아니다"
    log "lab phase = $target"
    ;;
  api-key) get /status | jq -r '.apiKeys.ios' ;;
  persona)
    get /status | jq -r --arg name "$(lab_name "${1:?name}")" --arg field "${2:?field}" "$JQ_PERSONA | .[\$field] // empty | if type == \"string\" then . else tojson end" ;;
  expected-timetable)
    get /status | jq -r --arg name "$(lab_name "${1:?name}")" "$JQ_PERSONA"' | .timetables
      | ((map(select(.recent == true)) + map(select(.primary == true)) + .)[0]) // empty
      | [.title, ((((.lectures // []) | map(select(.timed != false))) + (.lectures // []))[0].courseTitle // "")] | @tsv' ;;
  search-lecture)
    # 검색해서 추가/제거할 강의: 기대 시간표와 같은 학기의 다른 시간표에 있고 기대 시간표에는 없는 강의명.
    # 시간 충돌 여부는 status 에 없어 확인하지 못한다(충돌하면 플로가 명시적으로 실패한다).
    get /status | jq -r --arg name "$(lab_name "${1:?name}")" "$JQ_PERSONA"' | .timetables as $t
      | (($t | map(select(.recent == true))) + ($t | map(select(.primary == true))) + $t)[0] as $e
      | ($e.lectures // [] | map(.courseTitle)) as $have
      | [$t[] | select(.id != $e.id and .year == $e.year and .semester == $e.semester) | .lectures[]?.courseTitle
         | select(. as $c | $have | index($c) | not)][0] // empty' ;;
  mail-code)
    to="${1:?email}"
    mails="$(get "/mail?to=$(urlenc "$to")")"
    code="$(jq -r 'map(select(.code != null)) | last | .code // empty' <<<"$mails")"
    # 비밀번호 재설정 코드는 v2 에서 base64url 8자(core/.../util/VerificationCode.kt generatePasswordResetCode)라
    # 랩의 6자리 숫자 추출에 걸리지 않는다. 마지막 메일 html 에서 태그 사이에 홀로 있는 8자 토큰을 찾는다.
    latest="$(jq -r 'last | .html // ""' <<<"$mails")"
    code8="$(grep -oE '>[[:space:]]*[A-Za-z0-9_-]{8}[[:space:]]*<' <<<"$latest" | tr -d '<> \t' | tail -1 || true)"
    if [[ "${CODE_LENGTH:-6}" == 8 && -n "$code8" ]]; then echo "$code8"; else echo "${code:-$code8}"; fi
    ;;
  mail-contains)
    get "/mail?to=$(urlenc "${1:?email}")" | jq -r '.[] | (.subject + "\n" + .html)' | grep -qF -- "${2:?text}" ;;
  friend-token)
    get /status | jq -r --arg issuer "$(lab_name "${1:?issuer}")" '.links.friendLinkTokens[$issuer] // empty' ;;
  notification-links)
    get /status | jq -r --arg name "$(lab_name "${1:?name}")" '.links.notificationDeeplinks[$name][]?' ;;
  trigger)
    path="${1:?path}"; shift
    qs=""
    for kv in "$@"; do
      k="${kv%%=*}"; v="${kv#*=}"
      case "$k" in persona|from|to) v="$(lab_name "$v")" ;; esac
      qs+="${qs:+&}$k=$(urlenc "$v")"
    done
    post "/trigger/$path${qs:+?$qs}" ;;
  push-apns)
    q="persona=$(urlenc "$(lab_name "${1:?name}")")"; [[ -n "${2:-}" ]] && q+="&server=$(urlenc "$2")"
    get "/push?$q" | jq -c '.[] | select(.urlScheme != null or .title != null)
      | { aps: { alert: { title: (.title // ""), body: (.body // "") }, sound: "default" } }
        + (.data // {}) + (if .urlScheme then { url_scheme: .urlScheme } else {} end)' ;;
  mark) post "/traffic/mark?label=$(urlenc "${1:?label}")" >/dev/null ;;
  findings)
    # 이 실행의 pre 시작 표시(state RUN_START_MARK) 뒤 요청만(랩 since=). 같은 랩에서 앞 실행의 요청이 섞이지 않게.
    since="$(state_get RUN_START_MARK)"
    get "/traffic/summary?phase=$(urlenc "${1:?phase}")&client=$(urlenc "$LAB_CLIENT")${since:+&since=$(urlenc "$since")}" \
      | jq -r '.groups[]? | (
          (.serverErrors[]? | ["5xx", .what, (.count|tostring)]),
          (.notServed[]?    | ["404/405", .what, (.count|tostring)]),
          (.authErrors[]?   | ["auth", .what, (.count|tostring)])
        ) | @tsv' ;;
  *) sed -n '2,25p' "$0"; exit 2 ;;
esac
