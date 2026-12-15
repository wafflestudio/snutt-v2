#!/usr/bin/env bash
# 컷오버 E2E 전체 순서. 랩 페르소나마다 시뮬레이터 하나를 쓰고(앱 설치 하나에는 세션이 하나뿐이다)
# 단계 사이에 시뮬레이터를 지우거나 앱을 다시 설치하지 않는다.
#
#   pre   (랩 v1)   설치 → 첫 실행 → 로그인 → 현재 시간표 고정 → 상태 만들기 → 기준 스크린샷
#   down  (랩 down) 콜드 스타트 → 캐시된 시간표, 로그아웃 없음, 화면이 pre 와 같음
#   post  (랩 v2, 실제 이관 후) Android 와 같은 네 하위 단계를 차례로 돈다.
#         post-survival  콜드 스타트 생존 → 스크린샷 비교
#         post-features  컷오버를 넘긴 친구 요청 수락·친구 보기 → rich 기능 워크·웹뷰·이관된 알림 탭
#         post-links     링크/푸시를 눌러 도착 화면 확인
#         post-fresh     재로그인, v1 카카오 초대 링크, 비밀번호 변경·재설정, 아이디 찾기, 계정 삭제, 새 가입
#   매 단계 뒤 랩 트래픽 요약을 확인한다(v2 에서 5xx, 404/405, 인증 errcode 가 있으면 실패).
#
# 사용법: run-cutover.sh [all|pre|down|post|post-survival|post-features|post-links|post-fresh]   (기본 all)
#   단계별로 끊어 돌릴 수 있다. 상태(RUN_TAG, UDID, 설치 여부)는 $OUT_DIR/state.env 에 남는다.
#   빌드는 따로: scripts/build-app.sh
#
# 랩 페르소나(LabPersonas.kt)와 역할:
#   rich        데이터가 많은 사용자. pre 에서 unverified 에게 친구 요청, post 에서 multi 의 v1 요청 수락, 기능 워크, 링크/푸시
#   friend      rich 와 이미 친구. post 에서 rich 시간표 보기, 그다음 아이디 찾기·비밀번호 재설정(메일 코드)
#   multi       로컬+카카오+구글. 세션 생존, post 에서 rich 가 수락한 뒤 친구 목록 확인
#   newbie      데이터 없음. post 에서 rich 의 v1 카카오 초대 링크, 비밀번호 변경, 계정 삭제, 새 가입
#   unverified  이메일 미인증. post 에서 rich 가 pre 에 보낸(iOS 앱이 v1 에 만든) 친구 요청 수락
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require_macos
require maestro xcrun jq curl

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

# 페르소나별 maestro -e 인자.
persona_env() {
  local name="$1" title lecture search
  IFS=$'\t' read -r title lecture <<<"$("$LAB" expected-timetable "$name")"
  search="${LECTURE_TITLE:-$("$LAB" search-lecture "$name")}"
  ENV_ARGS=(
    -e "USER_ID=$(p "$name" localId)"
    -e "USER_PW=$(p "$name" password)"
    -e "USER_EMAIL=$(p "$name" email)"
    -e "TIMETABLE_TITLE_RE=$(re_escape "${title:-}")"
    -e "TT_LECTURE_RE=$(re_escape "${lecture:-}")"
    -e "SEARCH_QUERY=${SEARCH_QUERY:-$search}"
    -e "LECTURE_RE=$(re_escape "$search")"
    -e "FILTER_CATEGORY=${FILTER_CATEGORY:-학점}"
    -e "FILTER_OPTION=${FILTER_OPTION:-3학점}"
    -e "PRE_THEME_NAME=E2ET$RUN_TAG"
    -e "POST_THEME_NAME=E2EU$RUN_TAG"
    -e "NEW_NICK=E2E$RUN_TAG"
  )
}

udid() { "$S/sim.sh" udid "$1"; }

# 판정 실패(플로, 스크린샷 비교, 트래픽, 링크, 메일)는 $OUT_DIR/failures.txt 에 한 줄씩 남기고 다음 확인으로 넘어간다.
# 한 플로가 실패해도 뒤의 확인을 보려는 것이다. 시뮬레이터·프록시·랩 같은 환경 오류는 그대로 멈춘다.
# 줄 모양은 Android(cutover/android/scripts/run-cutover.sh)와 같다: <단계 디렉터리>/<페르소나>/<플로> | traffic/<이름> | <단계>/<페르소나>/<확인>
FAILED=0
fail() { log "FAILED: $1"; printf '%s\n' "$1" >> "$OUT_DIR/failures.txt"; FAILED=$((FAILED + 1)); }

# run <stage-dir> <persona> <flow> [extra -e ...]
run() {
  local stage="$1" name="$2" flow="$3"; shift 3
  persona_env "$name"
  local u
  u="$(udid "$name")"  # 시뮬레이터가 없으면 플로 실패가 아니라 환경 오류로 멈춘다
  maestro_run "$u" "$OUT_DIR/$stage/$name" "$MAESTRO_DIR/$flow" "${ENV_ARGS[@]}" "$@" \
    || fail "$stage/$name/$(basename "$flow" .yaml)"
}
compare() {  # compare <단계> <페르소나> [SOFT_SHOTS]
  SOFT_SHOTS="${3:-}" "$S/compare-screenshots.sh" "$OUT_DIR/pre/shots/$2" "$OUT_DIR/$1/shots/$2" || fail "$1/$2/screenshots"
}
traffic() { "$S/check-traffic.sh" "$1" "$2" || fail "traffic/$2"; }

stage_pre() {
  [[ "$("$LAB" phase)" == v1 ]] || die "pre 는 랩이 v1 일 때 돌린다 (지금 $("$LAB" phase))"
  # 같은 OUT_DIR 로 다시 돌 때 앞 실행의 결과(JUnit, 스크린샷, 판정)가 섞이지 않게 지운다. 상태(state.env)는 둔다.
  rm -rf "$OUT_DIR/pre" "$OUT_DIR/down" "$OUT_DIR/post" "$OUT_DIR/traffic" "$OUT_DIR/failures.txt" "$OUT_DIR/.seq"
  "$S/tls-proxy.sh" start
  "$S/tls-proxy.sh" check
  state_set RUN_START_MARK "ios pre start $RUN_TAG"
  "$LAB" mark "ios pre start $RUN_TAG"
  for name in "${PERSONAS[@]}"; do
    "$S/sim.sh" ensure "$name" >/dev/null
    "$S/sim.sh" prepare "$name"
    "$S/sim.sh" install "$name"
    run pre "$name" stages/pre_login.yaml
    if [[ "$name" == rich ]] && has unverified; then
      run pre rich stages/pre_state_primary.yaml \
        -e "FRIEND_NICK=$(p unverified nickname)"
    fi
    run pre/shots "$name" stages/snapshots.yaml
    "$S/sim.sh" shutdown "$name"
  done
  traffic v1 pre
}

stage_down() {
  "$LAB" set-phase down
  for name in "${PERSONAS[@]}"; do
    "$S/sim.sh" boot "$name"
    run down/shots "$name" stages/down.yaml
    # 캐시된 시간표 화면은 pre 와 같아야 한다(down 은 timetable.png 하나만 찍는다).
    compare down "$name"
    "$S/sim.sh" shutdown "$name"
  done
  traffic down down
}

# post 는 Android(cutover/android/scripts/run-cutover.sh)와 같은 네 하위 단계로 돈다. 단계마다 끝에 트래픽을 판정한다.
# 결과 디렉터리도 같은 모양이다: post/<survival|shots|features|links|fresh>/<페르소나>/…, traffic/post-<단계>.tsv
post_begin() {  # <단계 이름>
  # 랩이 앞단을 down 으로 두고 v1 을 멈춘 뒤 실제 이관을 돌리고 v2 를 띄운다. 끝날 때까지 기다린다.
  [[ "$("$LAB" phase)" == v2 ]] || "$LAB" set-phase v2
  "$S/tls-proxy.sh" start
  "$LAB" mark "ios $1 start $RUN_TAG"
}

# 1) post-survival: 세션 생존과 화면 동일성. 가장 중요한 판정이라 모든 페르소나를 먼저 돈다.
stage_post_survival() {
  post_begin post-survival
  for name in "${PERSONAS[@]}"; do
    "$S/sim.sh" boot "$name"
    run post/survival "$name" stages/post_survival.yaml
    run post/shots "$name" stages/snapshots.yaml
    # 알림함은 v2 가 이관 뒤 새 알림을 만들 수 있어 경고만 한다.
    compare post "$name" notifications
    "$S/sim.sh" shutdown "$name"
  done
  traffic v2 post-survival
}

# 2) post-features: 컷오버를 넘긴 친구 관계와 요청, rich 의 기능 워크와 웹뷰, 이관된 알림 탭
stage_post_features() {
  post_begin post-features
  if has unverified && has rich; then
    "$S/sim.sh" boot unverified
    run post/features unverified features/friends_accept.yaml -e "REQUESTER_NICK_RE=$(nick_re rich)"   # iOS 가 v1 에 만든 요청
    "$S/sim.sh" shutdown unverified
  fi
  if has friend && has rich; then
    "$S/sim.sh" boot friend
    run post/features friend features/friends_view.yaml -e "FRIEND_NICK_RE=$(nick_re rich)"              # v1 에서 맺은 친구
    "$S/sim.sh" shutdown friend
  fi
  if has rich; then
    "$S/sim.sh" boot rich
    if has multi; then
      run post/features rich features/friends_accept.yaml -e "REQUESTER_NICK_RE=$(nick_re multi)"
    fi
    run post/features rich stages/post_walk_primary.yaml
    # 컷오버 전에 만들어진 알림을 알림함에서 눌러 이동. 문구는 랩 시드 상수(LabPersonas.kt rich "딥링크 알림").
    toast='시간표에서 삭제된 강의입니다\.|존재하지 않는 시간표입니다\.|관심강좌에서 삭제된 강의입니다\.|올바르지 않은 정보입니다\.'
    run post/features rich features/notification_tap.yaml -e "NOTIF_TEXT_RE=운영체제 강의실이 바뀌었습니다" \
      -e "EXPECT_RE=편집" -e "REJECT_RE=$toast"
    run post/features rich features/notification_tap.yaml -e "NOTIF_TEXT_RE=관심 강좌가 바뀌었습니다" \
      -e "EXPECT_RE=세부사항" -e "REJECT_RE=$toast"
    if [[ -n "${LAB_SNUEV_WEB_UPSTREAM:-}" || -n "${LAB_THEME_WEB_UPSTREAM:-}" ]]; then
      run post/features rich stages/post_web.yaml \
        -e "REVIEWS_WEB_TEXT_RE=${REVIEWS_WEB_TEXT_RE:-}" -e "THEME_WEB_TEXT_RE=${THEME_WEB_TEXT_RE:-}"
    else
      log "웹 업스트림이 없어 웹뷰 플로를 건너뛴다(강의평 탭, 테마 마켓)"
    fi
    "$S/sim.sh" shutdown rich
  fi
  if has multi && has rich; then
    "$S/sim.sh" boot multi
    run post/features multi features/friends_view.yaml -e "FRIEND_NICK_RE=$(nick_re rich)"
    "$S/sim.sh" shutdown multi
  fi
  traffic v2 post-features
}

# 3) post-links: 푸시와 링크(고정 링크, v1 알림 deeplink, v2 모양 링크, v2 가 보낸 푸시)를 눌러 도착 화면 확인
stage_post_links() {
  post_begin post-links
  if has rich; then
    "$S/sim.sh" boot rich
    "$S/links.sh" deeplinks rich || fail "post/links/rich/deeplinks"
    "$S/sim.sh" shutdown rich
  fi
  traffic v2 post-links
}

# 4) post-fresh: 컷오버 뒤에 새로 하는 일(재로그인, v1 초대 링크, 비밀번호 변경·재설정, 탈퇴, 가입, 아이디 찾기)
stage_post_fresh() {
  post_begin post-fresh
  if has rich; then
    "$S/sim.sh" boot rich
    run post/fresh rich stages/post_relogin.yaml
    "$S/sim.sh" shutdown rich
  fi
  # newbie: v1 카카오 초대 링크 → 비밀번호 변경 → 재로그인 → 계정 삭제 → 새 가입
  if has newbie; then
    local pw1 pw2
    pw1="$(p newbie password)"; pw2="E2e${RUN_TAG}pw2"
    "$S/sim.sh" boot newbie
    if has rich; then LINKS_STAGE=post/fresh "$S/links.sh" kakao newbie rich || fail "post/fresh/newbie/kakao-link"; fi
    run post/fresh newbie features/change_password.yaml -e "USER_PW=$pw1" -e "NEW_PW=$pw2"
    run post/fresh newbie common/logout.yaml
    run post/fresh newbie common/login_local.yaml -e "USER_PW=$pw2"
    run post/fresh newbie features/delete_account.yaml
    run post/fresh newbie features/signup.yaml \
      -e "NEW_ID=e2e${RUN_TAG}new" -e "NEW_PW=E2e${RUN_TAG}pw4" -e "NEW_EMAIL_LOCAL=e2e${RUN_TAG}new"
    "$S/sim.sh" shutdown newbie
  fi
  # friend: 로그아웃 → 아이디 찾기(메일) → 비밀번호 재설정(메일 코드 8자) → 새 비밀번호로 로그인
  if has friend; then
    local email id pw3 code
    email="$(p friend email)"; id="$(p friend localId)"; pw3="E2e${RUN_TAG}pw3"
    "$S/sim.sh" boot friend
    run post/fresh friend common/logout.yaml
    run post/fresh friend features/find_id.yaml
    sleep 5
    "$LAB" mail-contains "$email" "$id" || fail "post/fresh/friend/find-id-mail"
    run post/fresh friend features/reset_password_request.yaml
    sleep 5
    code="$(CODE_LENGTH=8 "$LAB" mail-code "$email")"
    [[ -n "$code" ]] || fail "post/fresh/friend/reset-code-mail"
    # 앱은 1단계 화면(코드 입력)에 그대로 있어야 한다. reset_password_complete 는 launchApp 하지 않는다.
    run post/fresh friend features/reset_password_complete.yaml -e "CODE=$code" -e "NEW_PW=$pw3"
    run post/fresh friend common/launch.yaml
    run post/fresh friend common/login_local.yaml -e "USER_PW=$pw3"
    "$S/sim.sh" shutdown friend
  fi
  traffic v2 post-fresh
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
  *) sed -n '2,20p' "$0"; exit 2 ;;
esac
if (( FAILED )); then
  log "done: ${1:-all}, 실패 $FAILED 건 ($OUT_DIR/failures.txt)"
  exit 1
fi
log "done: ${1:-all}"
