#!/usr/bin/env bash
# 컷오버 E2E 전체 순서. 에뮬레이터 하나, 앱 설치 한 번(pre 시작). 단계 사이에 APK 를 다시 설치하지 않는다.
#
#   pre   (랩 v1)   설치 → 페르소나마다 로그인 → 현재 시간표 고정 → (rich) 상태 만들기 → 기준 스크린샷 → 앱 데이터 보관
#   down  (랩 down) 모드(503, refused, reset)마다: v1 에서 rich 로 홈을 띄워 둔 채 down → 재개(resume) 관찰 → 콜드 스타트 관찰
#                   끝에 생존 확인용 인스턴스를 v1 에서 띄워 백그라운드에 둔 채 down(503) 으로 둔다
#   post  (랩 v2, 실제 이관) 그 인스턴스 재개 → 콜드 스타트 생존·스크린샷 비교(rich) → 다른 페르소나 보관본 복원 후 콜드 스타트 생존
#                   → 기능 워크, 친구, 알림, 링크/푸시, 새 흐름
#   freeze(랩 freeze, 단계적 컷오버) 페르소나마다 pre 보관본을 되돌려 쓰기 차단 중 콜드 스타트 생존, rich 는 탭 이동 뒤에도 홈·토큰 유지.
#                   끝에 rich 를 띄워 백그라운드에 둔다. 이관(migrate)과 조회 전환(switch) 뒤 post-survival 이 이 프로세스를 재개한다
#   매 단계 뒤 랩 트래픽 요약(android/<버전>)을 확인한다. v2 에서 5xx, 404/405, errcode 8192~8194 면 실패.
#
# 설계: 에뮬레이터 하나에 세션은 하나다. pre 에서 페르소나마다 로그인한 뒤 앱 데이터 디렉터리를 root(adb)로 통째로 보관하고
# (appstate.sh save), 이후 단계에서 되돌린다. 3.12.4 부터 서버가 내려가 있을 때 콜드 스타트하면 앱이 로그아웃하므로
# (RootActivity.onCreate → InitializeHomeUseCase 실패 → performLogout) down 실험은 보관본을 되돌린 복사본에서 하고,
# 생존 확인은 down 실험 뒤 다시 되돌린 인스턴스로 한다. 그 인스턴스는 down 동안 콜드 스타트되지 않는다.
#
# 사용법: run-cutover.sh [all|pre|down|freeze|post|post-survival|post-features|post-links|post-fresh|flow]   (기본 all)
#   ANDROID_ONLY 를 주면 고른 test case 와 그것이 기대는 것만 돈다(cutover/run-all.sh ONLY, 아래 "선택 실행").
#   APP_VERSION 으로 APK 를 고른다(.build/apk/snutt-<버전>.apk, 기본 3.13.2). REPORTS_DIR 기본 reports/<버전>-<시각>.
#   상태(RUN_TAG, APP_VERSION)는 $REPORTS_DIR/state.env 에 남는다. 이어서 돌리려면 같은 REPORTS_DIR 을 준다.
#   빌드는 따로: scripts/build-app.sh <ref>. 랩·에뮬레이터는 없으면 띄운다(KEEP_RUNNING=1 이면 끝나도 둔다).
S="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_VERSION="${APP_VERSION:-3.13.2}"
if [[ -z "${REPORTS_DIR:-}" ]]; then
  REPORTS_DIR="$(cd "$S/.." && pwd)/reports/$APP_VERSION-$(date +%Y%m%d-%H%M%S)"
fi
export REPORTS_DIR APP_VERSION
source "$S/common.sh"
load_config
require adb maestro jq curl magick

LAB="$S/lab.sh"; APPST="$S/appstate.sh"
# post 기능 워크·링크·새 흐름 함수(정의만 한다)
source "$S/run-post-features.sh"
APK="$BUILD_DIR/apk/snutt-$APP_VERSION.apk"
# 빈 값이면 로그인 페르소나 없이 SOCIAL_PERSONAS 만 돈다(외부 덤프 lab 의 dump-* 페르소나: docs/cutover-e2e.md "외부 덤프").
read -r -a PERSONAS <<<"${PERSONAS-rich friend multi newbie unverified}"
# 소셜 전용 사용자. 로컬 로그인이 없어 UI 로 로그인할 수 없으므로 pre 에서 v1 토큰을 앱 저장소에 넣어 "로그인해 둔 휴대폰"을 만든다
# (appstate.sh inject-token). 생존 확인만 한다.
read -r -a SOCIAL <<<"${SOCIAL_PERSONAS-kakao google apple facebook}"
has() { [[ " ${PERSONAS[*]} " == *" $1 "* ]]; }

# 선택 실행(cutover/run-all.sh ONLY): ANDROID_ONLY 에 대시보드 test case id 의 "android:" 뒤(<구간>:<플로>, <구간>:check:<줄>,
# <구간>:traffic/<이름>)를 한 줄에 하나씩 준다. 비면 전체를 돈다. 고른 플로와 그 플로가 기대는 앞 플로·페르소나·보관본만 돈다.
#   WANT: post:<플로>(post 기능 워크·새 흐름의 플로 하나), sub:<pre|down|survival|features|links|fresh>(그 하위 단계 전체)
#   pre·down 플로, 생존 확인(post_survival·post_resume·snapshots), 트래픽 판정, 스크립트 판정은 하위 단계를 통째로 돈다.
ONLY=(); WANT=()
while IFS= read -r x; do [[ -n "$x" ]] && ONLY+=("$x"); done <<<"${ANDROID_ONLY:-}"
want() {  # want <WANT 항목>... 하나라도 고른 것이면 참. 전체 실행이면 늘 참
  (( ${#ONLY[@]} )) || return 0
  local x; for x; do [[ " ${WANT[*]-} " == *" $x "* ]] && return 0; done; return 1
}
# 앞 플로가 만든 상태에 기대는 post 플로(run-post-features.sh 의 순서)
only_deps() {
  case "$1" in
    friends_decline) echo "friend_request account_nickname" ;;  # rich 가 보낸 요청을, 바꾼 닉네임(E2E<tag>)으로 찾아 거절
    friends_delete) echo friends_accept ;;                      # 컷오버 뒤 unverified 가 수락해 맺은 친구를 지운다
    friends_view) echo account_nickname ;;                      # post-fresh 의 kakao 가 바꾼 닉네임으로 rich 를 찾는다
    timetable_primary|timetable_copy) echo timetable_rename ;;
    timetable_delete) echo "timetable_rename timetable_copy timetable_create" ;;
    lecture_list_has) echo "custom_lecture_delete custom_lecture_create" ;;
    bookmark_remove) echo bookmark_add ;;
    vacancy_remove) echo vacancy_add ;;
    diary_delete) echo diary_write ;;
  esac
}
if (( ${#ONLY[@]} )); then
  for x in "${ONLY[@]}"; do
    case "$x" in
      pre:*) WANT+=(sub:pre) ;;
      down:*) WANT+=(sub:down) ;;
      post:traffic/post-*) WANT+=("sub:${x#post:traffic/post-}") ;;
      post:check:post/links/*) WANT+=(sub:links) ;;
      post:check:post/fresh/*) WANT+=(sub:fresh) ;;
      post:check:post/features/notif-*) WANT+=(post:notification_tap) ;;
      post:check:post/features/*) WANT+=(sub:features) ;;
      post:check:*) WANT+=(sub:survival) ;;  # post/<페르소나>/token, post/shots/…/compare, post/survival/…
      # snapshots_rich 는 snapshots.yaml(KIND=rich) 안에서 도는 하위 플로다
      post:post_survival|post:post_resume|post:snapshots|post:snapshots_rich) WANT+=(sub:survival) ;;
      post:expect) WANT+=(sub:links post:expect) ;;  # 링크 탭(links.sh). post-fresh 의 카카오 초대 링크도 이 플로다
      post:*)
        WANT+=("$x")
        for d in $(only_deps "${x#post:}"); do WANT+=("post:$d"); done ;;
      *) log "선택 실행: 모르는 Android test case '$x' 는 건너뛴다" ;;
    esac
  done
  # pre 전체나 생존 확인 전체를 고르면 모든 페르소나가 필요하다. 아니면 고른 플로가 쓰는 페르소나만 pre 에서 로그인·보관한다.
  if ! want sub:pre sub:survival; then
    need=(rich); need_social=()
    want sub:features post:friends_accept post:friends_delete && need+=(unverified multi)
    want sub:features post:friends_view && need+=(friend)
    want sub:features post:social_link_state && need+=(multi)
    want sub:fresh post:reset_password_request && need+=(unverified)
    want sub:features post:friend_request post:friends_decline && need_social+=(google)
    want sub:fresh post:friends_view post:expect && need_social+=(kakao)
    kept=(); for x in "${PERSONAS[@]}"; do [[ " ${need[*]} " == *" $x "* ]] && kept+=("$x"); done; PERSONAS=("${kept[@]+"${kept[@]}"}")
    kept=(); for x in "${SOCIAL[@]}"; do [[ " ${need_social[*]-} " == *" $x "* ]] && kept+=("$x"); done; SOCIAL=("${kept[@]+"${kept[@]}"}")
  fi
fi
# 선택 실행에서 이 하위 단계에 돌 것이 있는가
only_features() {  # post 기능 워크의 플로를 하나라도 골랐는가
  (( ${#ONLY[@]} )) || return 0
  want sub:features && return 0
  local x
  for x in "${WANT[@]}"; do
    case "$x" in
      post:expect|post:signup|post:signup_verify_start|post:signup_verify_code|post:change_password|post:delete_account|post:find_id|post:reset_password_request|post:reset_password_complete) ;;
      post:*) return 0 ;;
    esac
  done
  return 1
}
only_fresh_kakao() { want sub:fresh post:friends_view post:expect; }
only_fresh_newbie() { want sub:fresh post:signup post:signup_verify_start post:signup_verify_code post:change_password post:delete_account; }
only_fresh_rich() { want sub:fresh post:find_id post:reset_password_request post:reset_password_complete; }
only_fresh_unverified() { want sub:fresh post:reset_password_request; }

[[ -n "$(state_get RUN_TAG)" ]] || state_set RUN_TAG "$(LC_ALL=C tr -dc 'a-z0-9' </dev/urandom | head -c 4)"
state_set APP_VERSION "$APP_VERSION"
RUN_TAG="$(state_get RUN_TAG)"
export LAB_CLIENT="android/$APP_VERSION"
log "RUN_TAG=$RUN_TAG APP_VERSION=$APP_VERSION REPORTS_DIR=$REPORTS_DIR personas=${PERSONAS[*]}"

p() { "$LAB" persona "$1" "$2"; }
nick_re() { re_escape "$(p "$1" nickname)"; }

# 페르소나별 maestro -e 인자. 빈 값은 Maestro 가 제대로 넘기지 않아(-e K= 가 다음 인자 값을 받는다) "__none__" 으로 넘긴다.
nz() { [[ -n "$1" ]] && printf '%s' "$1" || printf '__none__'; }
persona_env() {
  local name="$1" title lecture sem
  local tt; tt="$("$LAB" expected-timetable "$name")"
  # 탭은 IFS 공백 문자라 read 가 빈 칸을 건너뛴다. cut 으로 나눈다.
  title="$(cut -f1 <<<"$tt")"; lecture="$(cut -f2 <<<"$tt")"; sem="$(cut -f3 <<<"$tt")"
  ENV_ARGS=(
    -e "USER_ID=$(nz "$(p "$name" localId)")"
    -e "USER_PW=$(nz "$(p "$name" password)")"
    -e "USER_EMAIL=$(nz "$(p "$name" email)")"
    -e "NICK_RE=$(nz "$(nick_re "$name")")"
    -e "TITLE_RE=$(nz "${title:+$(re_escape "$title")${TITLE_SUFFIX:-}}")"
    -e "TT_LECTURE_RE=$(nz "$(re_escape "${lecture:-}")")"
    -e "SEMESTER_LABEL=$(nz "${sem:-}")"
  )
}

FAILURES=()
# run <stage-subdir> <persona> <flow> [extra -e ...]  실패하면 기록하고 계속한다(SOFT=1) 또는 중단한다.
run() {
  local stage="$1" name="$2" flow="$3"; shift 3
  # 선택 실행: post 기능 워크에서는 고른 플로와 준비 플로(common/)만 돈다
  if [[ "$stage" == post/features ]] && (( ${#ONLY[@]} )) && [[ "$flow" != common/* ]] && ! want sub:features "post:$(basename "$flow" .yaml)"; then return 0; fi
  persona_env "$name"
  if maestro_run "$REPORTS_DIR/$stage/$name" "$MAESTRO_DIR/$flow" "${ENV_ARGS[@]}" "$@"; then return 0; fi
  FAILURES+=("$stage/$name/$(basename "$flow" .yaml)")
  log "FAILED: $stage/$name/$flow"
  [[ "${SOFT:-0}" == 1 ]] && return 0
  finish 1
}

logcat_mark() { adbs logcat -c 2>/dev/null || true; }
logcat_save() { "$APPST" logcat "$REPORTS_DIR/$1/logcat.txt"; }

finish() {
  local code="${1:-0}"
  if (( ${#FAILURES[@]} )); then
    log "실패 ${#FAILURES[@]} 건:"; printf '  %s\n' "${FAILURES[@]}" >&2
    printf '%s\n' "${FAILURES[@]}" > "$REPORTS_DIR/failures.txt"
    code=1
  fi
  exit "$code"
}

ensure_env() {
  "$LAB" start
  "$S/emu.sh" boot
  adbs logcat -G 16M >/dev/null 2>&1 || true
}

token_check() {  # token_check <stage> <persona>  저장된 토큰이 랩의 v1 토큰과 같아야 한다
  if ! "$APPST" assert-token "$2"; then FAILURES+=("$1/$2/token"); fi
}

# ---------------------------------------------------------------- pre
stage_pre() {
  ensure_env
  [[ "$("$LAB" phase)" == v1 ]] || die "pre 는 랩이 v1 일 때 돌린다 (지금 $("$LAB" phase)). 다시 시드: lab.sh reset"
  [[ -f "$APK" ]] || die "APK 가 없다: $APK (build-app.sh)"
  # 트래픽 판정은 이 표시 뒤의 요청만 본다(lab.sh summary, 랩 /traffic/summary since=).
  state_set RUN_START_MARK "android pre start $RUN_TAG $APP_VERSION"
  state_set RUN_START_SEQ "$("$LAB" mark "android pre start $RUN_TAG $APP_VERSION")"
  logcat_mark
  # 새로 설치(유일한 설치). 이후 단계는 이 설치를 그대로 쓴다.
  adbs uninstall "$APP_ID" >/dev/null 2>&1 || true
  "$S/emu.sh" install "$APK"
  state_set APK_SHA256 "$(sha256 "$APK" | cut -d' ' -f1)"
  cp "$BUILD_DIR/apk/snutt-$APP_VERSION.build-info.txt" "$REPORTS_DIR/" 2>/dev/null || true

  # rich 를 마지막에 둬서 pre 가 끝났을 때 rich 가 로그인돼 있다.
  local order=() name
  for name in "${PERSONAS[@]}"; do [[ "$name" == rich ]] || order+=("$name"); done
  local first=1
  # 토큰 주입 페르소나는 서로 독립이라(각자 주입·보관) 하나가 실패해도 나머지를 돌린다(SOFT=1).
  # 선택 실행: pre 전체나 생존 확인(pre 화면과 비교)을 고르지 않았으면 로그인·데이터 만들기·보관만 하고 기준 화면·웹뷰는 건너뛴다
  local full=1; want sub:pre sub:survival || full=0
  (( full )) || log "선택 실행: pre 는 페르소나(${PERSONAS[*]-} ${SOCIAL[*]-}) 로그인·데이터 만들기·보관만 한다"
  for name in "${SOCIAL[@]+"${SOCIAL[@]}"}"; do
    "$APPST" inject-token "$name"
    SOFT=1 run pre "$name" common/launch.yaml
    SOFT=1 run pre "$name" common/assert_home.yaml
    (( full )) && SOFT=1 run pre/shots "$name" stages/snapshots.yaml -e "KIND=basic"
    token_check pre "$name"
    "$APPST" save "pre-$name"
    first=0
  done
  has rich && order+=(rich)
  for name in "${order[@]}"; do
    if (( ! first )); then adbs shell pm clear "$APP_ID" >/dev/null; "$S/emu.sh" locale; grant_notifications; fi
    first=0
    run pre "$name" stages/pre_login.yaml
    if [[ "$name" == rich ]]; then
      run pre rich stages/pre_state_rich.yaml -e "FRIEND_NICK=$(p unverified nickname)" -e "FRIEND_NICK_RE=$(nick_re unverified)"
      (( full )) && web_views pre/webviews view
    fi
    local kind=basic; [[ "$name" == rich ]] && kind=rich
    (( full )) && run pre/shots "$name" stages/snapshots.yaml -e "KIND=$kind"
    # 알림함 탭의 v1 기준선(post 와 같은 확인). 앱 자체 동작과 컷오버 차이를 가르려고 결과만 남긴다.
    if [[ "$name" == rich ]] && want sub:pre sub:survival post:notification_tap; then notif_taps pre/baseline baseline; fi
    token_check pre "$name"
    "$APPST" save "pre-$name"
    # unverified 의 이메일은 등록만 하고 인증하지 않았다(랩 시드). v1 이 그 주소로 비밀번호 재설정 메일을 보내는지 기준선을 남긴다.
    if [[ "$name" == unverified ]] && want sub:pre sub:survival sub:fresh post:reset_password_request; then reset_mail_probe pre; fi
  done
  logcat_save pre
  (( full )) && "$S/check-traffic.sh" v1 pre
  return 0
}

# 비밀번호 재설정 메일: 미인증 이메일(unverified). 결과 "<stage>\t<코드 있음|없음>" 을 reset-unverified-email.tsv 에.
reset_mail_probe() {
  local stage="$1" SOFT=1 email; email="$(p unverified email)"
  local before; before="$(curl -fsS "$LAB_CONTROL_URL/mail?to=$(jq -rn --arg v "$email" '$v|@uri')" | jq length)"
  run "$stage/reset-probe" unverified common/launch.yaml
  run "$stage/reset-probe" unverified common/logout.yaml
  # 측정만 한다(코드 입력 화면까지 가는지는 서버 응답에 달렸다): 플로 실패를 FAILURES 에 넣지 않는다.
  local screen=code-screen
  maestro_run "$REPORTS_DIR/$stage/reset-probe/unverified" "$MAESTRO_DIR/features/reset_password_request.yaml" "${ENV_ARGS[@]}" || screen=no-code-screen
  sleep 4
  local after; after="$(curl -fsS "$LAB_CONTROL_URL/mail?to=$(jq -rn --arg v "$email" '$v|@uri')" | jq length)"
  local got=no; (( after > before )) && got=yes
  printf '%s\t%s\t%s\n' "$stage" "$got" "$screen" >> "$REPORTS_DIR/reset-unverified-email.tsv"
  log "reset mail to unverified email ($stage): mail=$got app=$screen"
}

# ---------------------------------------------------------------- down
# v1 에서 rich 보관본을 되돌려 홈까지 띄우고 백그라운드로 보낸다.
rich_background_on_v1() {
  [[ "$("$LAB" phase)" == v1 ]] || "$LAB" set-phase v1
  "$APPST" restore pre-rich
  run "$1" rich common/launch.yaml
  run "$1" rich common/assert_home.yaml
  adbs shell input keyevent KEYCODE_HOME
  sleep 2
}

stage_down() {
  ensure_env
  local mode out modes="${DOWN_MODES:-503 refused reset}"
  # 선택 실행: down 플로를 고르지 않았으면 모드 실험은 건너뛰고, 생존 확인(post_resume)에 쓸 인스턴스만 넘긴다
  want sub:down || { modes=""; log "선택 실행: down 모드 실험은 건너뛰고 생존 확인용 인스턴스만 넘긴다"; }
  for mode in $modes; do
    out="$REPORTS_DIR/down/$mode"
    logcat_mark
    rich_background_on_v1 "down/$mode"
    "$S/observe.sh" "$out" "0-background-v1"
    "$LAB" mark "android down $mode $RUN_TAG" >/dev/null
    "$LAB" set-phase down "$mode"
    # 1) 재개: 프로세스가 살아 있는 앱을 다시 앞으로
    adbs shell monkey -p "$APP_ID" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    sleep 3;  "$S/observe.sh" "$out" "1-resume+3s"
    sleep 15; "$S/observe.sh" "$out" "2-resume+18s"
    # 화면 이동(검색 탭, 더보기 탭, 시간표 탭)으로 요청을 일으킨다
    SOFT=1 run "down/$mode" rich stages/down_navigate.yaml
    "$S/observe.sh" "$out" "3-resume-after-navigation"
    # 2) 콜드 스타트
    "$APPST" stop
    adbs shell monkey -p "$APP_ID" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    sleep 5;  "$S/observe.sh" "$out" "4-cold+5s"
    sleep 20; "$S/observe.sh" "$out" "5-cold+25s"
    # 3) 한 번 더 콜드 스타트(로그아웃 뒤 상태가 유지되는지)
    "$APPST" stop
    adbs shell monkey -p "$APP_ID" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    sleep 15; "$S/observe.sh" "$out" "6-second-cold+15s"
    logcat_save "down/$mode"
  done
  [[ -z "$modes" ]] || "$S/check-traffic.sh" down down

  # 생존 확인용 인스턴스: v1 에서 홈을 띄워 둔 채 down(503) 으로 둔다. post 가 이 프로세스를 재개한다.
  logcat_mark
  rich_background_on_v1 "down/handoff"
  state_set HANDOFF_PID "$("$APPST" pid)"
  "$LAB" set-phase down 503
  "$S/observe.sh" "$REPORTS_DIR/down/handoff" "background-before-cutover"
  log "handoff: rich 앱 pid $(state_get HANDOFF_PID) 백그라운드, 랩 down(503)"
}

# ---------------------------------------------------------------- freeze(단계적 컷오버)
# 운영 순서(PR #109): v1 이 조회만 받고 쓰기는 앞단이 503 JSON 으로 막는다. Android 는 시작할 때 시간표를 읽지 못하거나 초기화가
# 10초를 넘으면 로그아웃할 수 있어서 이 단계를 둔다. 여기서 보는 것: 쓰기 차단 중 콜드 스타트해도 로그인과 시간표가 그대로다.
stage_freeze() {
  ensure_env
  [[ "$("$LAB" phase)" == freeze ]] || die "freeze 는 랩이 freeze 일 때 돌린다 (지금 $("$LAB" phase)). lab.sh set-phase freeze"
  "$LAB" mark "android freeze start $RUN_TAG" >/dev/null
  logcat_mark
  local name
  for name in "${PERSONAS[@]}" "${SOCIAL[@]}"; do
    expect_logout "$name" && continue
    "$APPST" restore "pre-$name"
    SOFT=1 run freeze/survival "$name" stages/post_survival.yaml
    token_check freeze "$name"
  done
  if has rich; then
    # 탭을 옮겨 요청(쓰기 포함)을 더 일으킨 뒤에도 홈과 토큰이 그대로인지
    "$APPST" restore pre-rich
    SOFT=1 run freeze/navigate rich stages/post_survival.yaml
    SOFT=1 run freeze/navigate rich stages/down_navigate.yaml
    SOFT=1 run freeze/navigate rich common/assert_home.yaml
    token_check freeze/navigate rich
    "$S/observe.sh" "$REPORTS_DIR/freeze/navigate" "rich-after-navigation"
    # 생존 확인용 인스턴스: 쓰기 차단 중 띄운 rich 를 백그라운드에 두고, 이관과 조회 전환 뒤 post-survival 이 재개한다
    adbs shell input keyevent KEYCODE_HOME
    sleep 2
    state_set HANDOFF_PID "$("$APPST" pid)"
    log "handoff: rich 앱 pid $(state_get HANDOFF_PID) 백그라운드, 랩 freeze"
  fi
  logcat_save freeze
  "$S/check-traffic.sh" freeze freeze || FAILURES+=("traffic/freeze")
}

# ---------------------------------------------------------------- post
stage_post_survival() {
  ensure_env
  # 단계적 컷오버면 조회만 v2 로 넘긴 switch 단계에서도 돈다(쓰기는 아직 503). 그 밖에는 기존처럼 down → 이관 → v2.
  case "$("$LAB" phase)" in v2|switch) ;; *) "$LAB" set-phase v2 503 ;; esac
  if ! want sub:survival; then
    # 선택 실행: 생존 확인을 고르지 않았다. 뒤 하위 단계가 되돌릴 post-<페르소나> 보관본만 pre 보관본에서 만든다
    # (기능 워크·링크·새 흐름은 그 보관본을 되돌린 뒤 콜드 스타트로 시작한다).
    log "선택 실행: 생존 확인은 건너뛰고 pre 보관본을 post 보관본으로 쓴다(${PERSONAS[*]-} ${SOCIAL[*]-})"
    local name
    for name in "${PERSONAS[@]+"${PERSONAS[@]}"}" "${SOCIAL[@]+"${SOCIAL[@]}"}"; do
      "$APPST" restore "pre-$name"
      "$APPST" save "post-$name"
    done
    return 0
  fi
  local traffic_phase; traffic_phase="$("$LAB" phase)"
  "$LAB" mark "android post start $RUN_TAG" >/dev/null
  logcat_mark
  local out="$REPORTS_DIR/post/survival"
  mkdir -p "$out"
  # 1) 컷오버를 백그라운드로 넘긴 rich 프로세스를 재개
  if has rich; then
    local pid; pid="$("$APPST" pid)"
    if [[ -n "$pid" && "$pid" == "$(state_get HANDOFF_PID)" ]]; then
      log "rich 프로세스가 컷오버를 넘겨 살아 있다 (pid $pid)"
      run post/survival rich stages/post_resume.yaml
      "$S/observe.sh" "$out" "rich-resumed"
    else
      log "handoff 프로세스가 없다(pid now=${pid:-none}, handoff=$(state_get HANDOFF_PID)). 재개 확인은 건너뛰고 콜드 스타트만 본다"
      FAILURES+=("post/survival/rich/resume-skipped(no handoff process)")
    fi
    # 2) 같은 데이터로 콜드 스타트(데이터를 지우거나 되돌리지 않는다)
    run post/survival rich stages/post_survival.yaml
    token_check post rich
    run post/shots rich stages/snapshots.yaml -e KIND=rich
    SOFT_SHOTS="${SOFT_SHOTS:-}" "$S/compare-screenshots.sh" "$REPORTS_DIR/pre/shots/rich" "$REPORTS_DIR/post/shots/rich" \
      || FAILURES+=("post/shots/rich/compare")
    "$APPST" save "post-rich"
  fi
  # 3) 다른 페르소나: pre 보관본(그 사용자의 휴대폰 상태)을 되돌려 콜드 스타트. 각자 자기 보관본에서 시작해 서로 독립이므로
  #    하나가 실패해도 나머지를 돌린다(SOFT=1). 이관은 같은 학기 같은 제목에 " (n)"을 붙이므로(TimetableStep) 제목 뒤 번호를 허용한다.
  local name logout=() TITLE_SUFFIX=' \([0-9]+\)'
  TITLE_SUFFIX="(${TITLE_SUFFIX})?"
  for name in "${PERSONAS[@]}" "${SOCIAL[@]}"; do
    [[ "$name" == rich ]] && continue
    if expect_logout "$name"; then logout+=("$name"); continue; fi
    "$APPST" restore "pre-$name"
    SOFT=1 run post/survival "$name" stages/post_survival.yaml
    token_check post "$name"
    SOFT=1 run post/shots "$name" stages/snapshots.yaml -e KIND=basic
    "$S/compare-screenshots.sh" "$REPORTS_DIR/pre/shots/$name" "$REPORTS_DIR/post/shots/$name" \
      || FAILURES+=("post/shots/$name/compare")
    "$APPST" save "post-$name"
  done
  logcat_save post/survival
  "$S/check-traffic.sh" "$traffic_phase" post-survival || FAILURES+=("traffic/post-survival")
  # 4) 이관 규칙상 v2 로 토큰을 옮기지 않는 사용자(덤프 lab 의 dump-guest 등): 콜드 스타트하면 로그아웃해 온보딩으로 가는 것이 기대값이다.
  #    그 인증 오류는 기대한 것이므로 위 트래픽 판정 뒤에 돌리고, 이상 응답은 traffic/expected-logout.txt 에 기록만 한다.
  for name in "${logout[@]+"${logout[@]}"}"; do
    "$APPST" restore "pre-$name"
    run post/survival "$name" stages/post_expect_logout.yaml
  done
  if (( ${#logout[@]} )); then "$LAB" findings "$traffic_phase" > "$REPORTS_DIR/traffic/expected-logout.txt" || true; fi
}

# 랩 /status 의 ids.legacyTokenMigrated 가 false 인 페르소나(덤프 lab 이 정한다. 시드 페르소나에는 없다)
expect_logout() { [[ "$(p "$1" ids | jq -r '.legacyTokenMigrated')" == false ]]; }

stage_post() {
  stage_post_survival
  stage_post_features
  stage_post_links
  stage_post_fresh
}

# 선택 실행에서 이 구간을 돌아야 하는가(cutover/run-all.sh 가 묻는다). 0 = 돈다
only_needs() {
  case "$1" in
    pre|post) return 0 ;;  # 고른 Android test case 가 있으면 pre(로그인·보관)와 post 는 늘 돈다
    down) want sub:down sub:survival ;;
    *) return 1 ;;
  esac
}

trap 'log "중단됨"' INT
MODE="${1:-all}"
case "$MODE" in
  pre) stage_pre ;;
  down) stage_down ;;
  freeze) stage_freeze ;;
  post) stage_post ;;
  post-survival) stage_post_survival ;;
  post-features|post-links|post-fresh) "stage_${1//-/_}" ;;
  only-needs) only_needs "${2:?pre|down|post}"; exit ;;
  all) stage_pre; stage_down; stage_post ;;
  # 플로 하나만(작성·디버깅용): flow <보관본|-> <persona> <flow.yaml> [-e K=V ...]. 보관본을 되돌리고 앱을 띄운 뒤 돈다.
  flow)
    shift; st="$1" who="$2" f="$3"; shift 3
    [[ "$st" == - ]] || { "$APPST" restore "$st"; run dev "$who" common/launch.yaml; }
    run dev "$who" "$f" "$@" ;;
  *) sed -n '2,25p' "$0"; exit 2 ;;
esac
log "done: $MODE ($REPORTS_DIR)"
finish 0
