#!/usr/bin/env bash
# 컷오버 E2E 전체 순서. Android(cutover/android/scripts/run-cutover.sh, run-post-features.sh)와 같은 test case 를 같은 순서로 돈다.
# 랩 페르소나마다 시뮬레이터 하나를 쓰고(앱 설치 하나에는 세션이 하나뿐이다) 단계 사이에 시뮬레이터를 지우거나 앱을 다시 설치하지 않는다.
#
#   pre   (랩 v1)   페르소나마다 설치 → 로그인 → 현재 시간표 고정 → (rich) 상태 만들기·웹뷰 → 기준 스크린샷
#                   → (rich) 알림함 탭 v1 기준선 → (unverified) 미인증 이메일 비밀번호 재설정 메일 기준선(뒤 다시 로그인)
#   down  (랩 down) 모드(503, refused, reset)마다: v1 에서 rich 로 메인을 띄워 둔 채 down → 재개 관찰 → 탭 이동 → 콜드 스타트 관찰
#                   끝에 생존 확인용 인스턴스를 v1 에서 띄워 백그라운드에 둔 채 down(503) 으로 둔다(rich 시뮬레이터는 켜 둔다)
#   post  (랩 v2, 실제 이관 후) Android 와 같은 네 하위 단계를 차례로 돈다(run-post-features.sh).
#         post-survival  rich 인스턴스 재개 → 콜드 스타트 생존·스크린샷 비교, 다른 페르소나 콜드 스타트 생존·스크린샷 비교
#         post-features  컷오버를 넘긴 친구 요청 수락·친구 보기·SNS 연동 상태 → rich 기능 워크·웹뷰·이관된 알림 탭 → 친구 요청 거절
#         post-links     링크/푸시를 눌러 도착 화면 확인
#         post-fresh     v1 카카오 초대 링크, 미인증 이메일 재설정 메일(v1 기준선과 비교), 새 가입·비밀번호 변경·탈퇴, rich 아이디 찾기·재설정
#   매 단계 뒤 랩 트래픽 요약을 확인한다(v2 에서 5xx, 404/405, 인증 errcode 가 있으면 실패).
#
# 사용법: run-cutover.sh [all|pre|down|post|post-survival|post-features|post-links|post-fresh]   (기본 all)
#   단계별로 끊어 돌릴 수 있다. 상태(RUN_TAG, UDID, 설치 여부, HANDOFF_PID)는 $OUT_DIR/state.env 에 남는다.
#   빌드는 따로: scripts/build-app.sh
#
# 랩 페르소나(LabPersonas.kt, iOS 묶음 ios*)와 역할. Android 와 같다. 다만 소셜 전용 페르소나(kakao google apple facebook)는
# iOS 4.x 가 토큰을 키체인에 두어 밖에서 넣을 수 없어 쓰지 않고, 그들이 맡던 일은 로컬 페르소나가 한다(README "검증하지 않은 범위").
#   rich        데이터가 많은 사용자. pre 상태 만들기, down, 기능 워크, 링크/푸시, post-fresh 의 아이디 찾기·비밀번호 재설정
#   friend      rich 와 이미 친구. post 에서 rich 시간표 보기
#   multi       로컬+카카오+구글. post 에서 SNS 연동 상태 확인. rich 가 multi 의 v1 요청을 수락한다
#   newbie      데이터 없음. rich 가 post 에 보낸 친구 요청 거절(Android 의 google 대신), rich 의 v1 카카오 초대 링크(Android 의 kakao 대신),
#               그 시뮬레이터에서 새 가입 계정으로 비밀번호 변경·탈퇴
#   unverified  이메일 미인증. rich 가 pre 에 보낸 친구 요청 수락, 비밀번호 재설정 메일 측정(pre 기준선, post-fresh)
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require_macos
require maestro xcrun jq curl python3

S="$IOS_E2E_DIR/scripts"
LAB="$S/lab.sh"
read -r -a PERSONAS <<<"${PERSONAS:-rich friend multi newbie unverified}"
has() { [[ " ${PERSONAS[*]} " == *" $1 "* ]]; }

if [[ -z "$(state_get RUN_TAG)" ]]; then
  state_set RUN_TAG "$(LC_ALL=C tr -dc 'a-z0-9' </dev/urandom | head -c 4)"
fi
RUN_TAG="$(state_get RUN_TAG)"
log "RUN_TAG=$RUN_TAG OUT_DIR=$OUT_DIR personas=${PERSONAS[*]}"

p() { "$LAB" persona "$1" "$2"; }
nick_re() { re_escape "$(p "$1" nickname)"; }

# 페르소나별 maestro -e 인자(Android persona_env 와 같은 이름). 빈 값은 Maestro 가 제대로 넘기지 않아(-e K= 가 다음 인자 값을 받는다)
# "__none__" 으로 넘긴다.
nz() { [[ -n "$1" ]] && printf '%s' "$1" || printf '__none__'; }
persona_env() {
  local name="$1" tt title lecture sem
  tt="$("$LAB" expected-timetable "$name")"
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

udid() { "$S/sim.sh" udid "$1"; }

# 판정 실패(플로, 스크린샷 비교, 트래픽, 링크, 메일)는 $OUT_DIR/failures.txt 에 한 줄씩 남기고 다음 확인으로 넘어간다(Android 의 SOFT=1).
# 시뮬레이터·프록시·랩 같은 환경 오류는 그대로 멈춘다.
# 줄 모양은 Android 와 같다: <단계 디렉터리>/<페르소나>/<플로> | traffic/<이름> | <단계>/<확인>
FAILED=0
fail() { log "FAILED: $1"; printf '%s\n' "$1" >> "$OUT_DIR/failures.txt"; FAILED=$((FAILED + 1)); }

# run <stage-dir> <persona> <flow> [extra -e ...]   실패해도 0 을 돌려준다(set -e). 결과는 RUN_OK(1|0).
# run_ok 는 같은 일을 하고 실패면 1 을 돌려준다(`run_ok … && …` 처럼 이어 쓸 때).
RUN_OK=1
run() {
  local stage="$1" name="$2" flow="$3" u; shift 3
  persona_env "$name"
  u="$(udid "$name")"  # 시뮬레이터가 없으면 플로 실패가 아니라 환경 오류로 멈춘다
  RUN_OK=1
  maestro_run "$u" "$OUT_DIR/$stage/$name" "$MAESTRO_DIR/$flow" "${ENV_ARGS[@]}" "$@" \
    || { RUN_OK=0; fail "$stage/$name/$(basename "$flow" .yaml)"; }
  return 0
}
run_ok() { run "$@"; (( RUN_OK )); }

compare() {  # compare <stage> <persona>   pre 스크린샷과 비교. 실패 줄은 Android 와 같은 <stage>/shots/<persona>/compare
  SOFT_SHOTS="${SOFT_SHOTS:-}" "$S/compare-screenshots.sh" "$OUT_DIR/pre/shots/$2" "$OUT_DIR/$1/shots/$2" || fail "$1/shots/$2/compare"
}
traffic() { "$S/check-traffic.sh" "$1" "$2" || fail "traffic/$2"; }

# 메일함의 메일 수(랩 /mail)
mail_count() { "$LAB" mail-count "$1" 2>/dev/null || echo 0; }

# 비밀번호 재설정 메일: 미인증 이메일(unverified). 결과 "<stage>\t<yes|no>\t<code-screen|no-code-screen>" 을 reset-unverified-email.tsv 에.
# 측정만 한다(코드 입력 화면까지 가는지는 서버 응답에 달렸다): 재설정 플로 실패를 실패로 세지 않는다. 끝나면 unverified 는 로그아웃 상태다.
reset_mail_probe() {
  local stage="$1" email before after got=no screen=code-screen u
  email="$(p unverified email)"; u="$(udid unverified)"
  before="$(mail_count "$email")"
  run "$stage/reset-probe" unverified common/logout.yaml
  persona_env unverified
  maestro_run "$u" "$OUT_DIR/$stage/reset-probe/unverified" "$MAESTRO_DIR/features/reset_password_request.yaml" "${ENV_ARGS[@]}" \
    || screen=no-code-screen
  sleep 4
  after="$(mail_count "$email")"
  (( after > before )) && got=yes
  printf '%s\t%s\t%s\n' "$stage" "$got" "$screen" >> "$OUT_DIR/reset-unverified-email.tsv"
  log "reset mail to unverified email ($stage): mail=$got app=$screen"
}

# post 하위 단계(기능 워크, 링크, 새 흐름)와 알림함 탭·웹뷰 함수(정의만 한다)
source "$S/run-post-features.sh"

# ---------------------------------------------------------------- pre
stage_pre() {
  [[ "$("$LAB" phase)" == v1 ]] || die "pre 는 랩이 v1 일 때 돌린다 (지금 $("$LAB" phase))"
  # 같은 OUT_DIR 로 다시 돌 때 앞 실행의 결과(JUnit, 스크린샷, 판정)가 섞이지 않게 지운다. 상태(state.env)는 둔다.
  rm -rf "$OUT_DIR/pre" "$OUT_DIR/down" "$OUT_DIR/post" "$OUT_DIR/traffic" "$OUT_DIR/failures.txt" "$OUT_DIR/.seq" \
    "$OUT_DIR/notif-taps.tsv" "$OUT_DIR/reset-unverified-email.tsv" "$OUT_DIR/app-findings.txt" "$OUT_DIR/skipped.txt"
  "$S/tls-proxy.sh" start
  "$S/tls-proxy.sh" check
  state_set RUN_START_MARK "ios pre start $RUN_TAG"
  "$LAB" mark "ios pre start $RUN_TAG"
  # rich 를 마지막에 둔다(Android 와 같은 순서). rich 의 친구 요청 상대(unverified)가 먼저 로그인해 있다.
  local order=() name kind
  for name in "${PERSONAS[@]}"; do [[ "$name" == rich ]] || order+=("$name"); done
  has rich && order+=(rich)
  for name in "${order[@]}"; do
    "$S/sim.sh" ensure "$name" >/dev/null
    "$S/sim.sh" prepare "$name"
    "$S/sim.sh" install "$name"
    run pre "$name" stages/pre_login.yaml
    if [[ "$name" == rich ]]; then
      run pre rich stages/pre_state_rich.yaml -e "FRIEND_NICK=$(nz "$(p unverified nickname)")"
      web_views pre/webviews view
    fi
    kind=basic; [[ "$name" == rich ]] && kind=rich
    run pre/shots "$name" stages/snapshots.yaml -e "KIND=$kind"
    # 알림함 탭의 v1 기준선(post 와 같은 확인). 앱 자체 동작과 컷오버 차이를 가르려고 결과만 남긴다.
    if [[ "$name" == rich ]]; then notif_taps pre/baseline baseline; fi
    # unverified 의 이메일은 등록만 하고 인증하지 않았다(랩 시드). v1 이 그 주소로 비밀번호 재설정 메일을 보내는지 기준선을 남긴다.
    # Android 는 앱 데이터를 보관했다 되돌리지만 iOS 는 키체인을 보관할 수 없어 측정 뒤 같은 계정으로 다시 로그인해 컷오버를 넘긴다.
    if [[ "$name" == unverified ]]; then
      reset_mail_probe pre
      run pre/reset-probe unverified stages/pre_login.yaml
    fi
    "$S/sim.sh" shutdown "$name"
  done
  traffic v1 pre
}

# ---------------------------------------------------------------- down
# v1 에서 rich 를 메인까지 띄우고 백그라운드로 보낸다.
rich_background_on_v1() {
  [[ "$("$LAB" phase)" == v1 ]] || "$LAB" set-phase v1
  run "$1" rich common/launch.yaml
  run "$1" rich common/assert_home.yaml
  run "$1" rich common/background.yaml
  sleep 2
}

stage_down() {
  has rich || { log "down 은 rich 로만 돈다(PERSONAS 에 rich 가 없다)"; return 0; }
  "$S/tls-proxy.sh" start
  "$S/sim.sh" boot rich
  local mode out
  for mode in ${DOWN_MODES:-503 refused reset}; do
    out="$OUT_DIR/down/$mode"
    rich_background_on_v1 "down/$mode"
    "$S/observe.sh" rich "$out" "0-background-v1"
    "$LAB" mark "ios down $mode $RUN_TAG"
    "$LAB" set-phase down "$mode"
    # 1) 재개: 프로세스가 살아 있는 앱을 다시 앞으로
    "$S/sim.sh" app-launch rich
    sleep 3;  "$S/observe.sh" rich "$out" "1-resume+3s"
    sleep 15; "$S/observe.sh" rich "$out" "2-resume+18s"
    # 화면 이동(검색, 친구, 설정, 시간표 탭)으로 요청을 일으킨다
    run "down/$mode" rich stages/down_navigate.yaml
    "$S/observe.sh" rich "$out" "3-resume-after-navigation"
    # 2) 콜드 스타트
    "$S/sim.sh" app-stop rich; "$S/sim.sh" app-launch rich
    sleep 5;  "$S/observe.sh" rich "$out" "4-cold+5s"
    sleep 20; "$S/observe.sh" rich "$out" "5-cold+25s"
    # 3) 한 번 더 콜드 스타트(로그아웃 뒤 상태가 유지되는지)
    "$S/sim.sh" app-stop rich; "$S/sim.sh" app-launch rich
    sleep 15; "$S/observe.sh" rich "$out" "6-second-cold+15s"
  done
  traffic down down

  # 생존 확인용 인스턴스: v1 에서 메인을 띄워 둔 채 down(503) 으로 둔다. post-survival 이 이 프로세스를 재개한다.
  # rich 시뮬레이터는 끄지 않는다(끄면 프로세스가 사라진다).
  rich_background_on_v1 "down/handoff"
  state_set HANDOFF_PID "$("$S/sim.sh" app-pid rich)"
  "$LAB" set-phase down 503
  "$S/observe.sh" rich "$OUT_DIR/down/handoff" "background-before-cutover"
  log "handoff: rich 앱 pid $(state_get HANDOFF_PID) 백그라운드, 랩 down(503)"
}

# ---------------------------------------------------------------- post
# post 는 Android 와 같은 네 하위 단계로 돈다. 단계마다 끝에 트래픽을 판정한다.
# 결과 디렉터리도 같은 모양이다: post/<survival|shots|features|links|fresh>/…, traffic/post-<단계>.tsv
post_begin() {  # <단계 이름>
  # 랩이 앞단을 down 으로 두고 v1 을 멈춘 뒤 실제 이관을 돌리고 v2 를 띄운다. 끝날 때까지 기다린다.
  [[ "$("$LAB" phase)" == v2 ]] || "$LAB" set-phase v2 503
  "$S/tls-proxy.sh" start
  "$LAB" mark "ios $1 start $RUN_TAG"
}

stage_post_survival() {
  post_begin post-survival
  local name pid
  # 1) 컷오버를 백그라운드로 넘긴 rich 프로세스를 재개하고, 2) 같은 데이터로 콜드 스타트한다
  if has rich; then
    "$S/sim.sh" boot rich
    pid="$("$S/sim.sh" app-pid rich)"
    if [[ -n "$pid" && "$pid" == "$(state_get HANDOFF_PID)" ]]; then
      log "rich 프로세스가 컷오버를 넘겨 살아 있다 (pid $pid)"
      run post/survival rich stages/post_resume.yaml
      "$S/observe.sh" rich "$OUT_DIR/post/survival" "rich-resumed"
    else
      log "handoff 프로세스가 없다(pid now=${pid:-none}, handoff=$(state_get HANDOFF_PID)). 재개 확인은 건너뛰고 콜드 스타트만 본다"
      fail "post/survival/rich/resume-skipped(no handoff process)"
    fi
    run post/survival rich stages/post_survival.yaml
    run post/shots rich stages/snapshots.yaml -e KIND=rich
    compare post rich
    "$S/sim.sh" shutdown rich
  fi
  # 3) 다른 페르소나: pre 에서 로그인해 둔 시뮬레이터를 콜드 스타트. 이관은 같은 학기 같은 제목에 " (n)"을 붙이므로(TimetableStep)
  #    제목 뒤 번호를 허용한다.
  local TITLE_SUFFIX=' \([0-9]+\)'
  TITLE_SUFFIX="(${TITLE_SUFFIX})?"
  for name in "${PERSONAS[@]}"; do
    [[ "$name" == rich ]] && continue
    "$S/sim.sh" boot "$name"
    run post/survival "$name" stages/post_survival.yaml
    run post/shots "$name" stages/snapshots.yaml -e KIND=basic
    compare post "$name"
    "$S/sim.sh" shutdown "$name"
  done
  traffic v2 post-survival
}

stage_post() {
  stage_post_survival
  stage_post_features
  stage_post_links
  stage_post_fresh
}

case "${1:-all}" in
  pre) stage_pre ;;
  down) stage_down ;;
  post) stage_post ;;
  post-survival|post-features|post-links|post-fresh) "stage_${1//-/_}" ;;
  all) stage_pre; stage_down; stage_post ;;
  *) sed -n '2,27p' "$0"; exit 2 ;;
esac
if (( FAILED )); then
  log "done: ${1:-all}, 실패 $FAILED 건 ($OUT_DIR/failures.txt)"
  exit 1
fi
log "done: ${1:-all}"
