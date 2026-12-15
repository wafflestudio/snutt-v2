#!/usr/bin/env bash
# run-cutover.sh 가 source 한다(단독 실행하지 않는다). post 의 기능 워크, 링크, 새 흐름.
# Android(cutover/android/scripts/run-post-features.sh)와 같은 test case 를 같은 순서로 돈다. 다른 점은 주석에 적었다.
# 모든 플로를 끝까지 돌리고 실패를 모아 보고한다: 실패 하나가 뒤 확인을 가리지 않게.
# 페르소나 상태는 그 페르소나의 시뮬레이터에 그대로 남는다(Android 는 앱 데이터를 보관했다 되돌린다).

FEATURE_OUT=post/features

# 앞 단계가 실패해 그 플로를 돌리지 못했다. 대시보드는 "<단계>/<묶음>/<플로>:skipped:<이유>" 를 그 플로의 test case 에 FAIL 로 붙인다.
skipped() { fail "$FEATURE_OUT/$1/$(basename "$2" .yaml):skipped:$3"; }

# 강의 일기장: 일기를 푸시와 같은 경로(snutt://diary, links.sh push 머리말)로 열어 쓰고, 목록에서 펼쳐 그 일기를 지운다.
diary_write_delete() {  # diary_write_delete <persona> <course-title> <keep-title>
  local who="$1" title="$2" keep="$3" id url
  id="$("$LAB" lecture-id "$who" 2026 3 "$title")" || true
  [[ -n "$id" ]] || { skipped "$who" diary_write "랩 검색으로 '$title' 강의 id 를 얻지 못함"; skipped "$who" diary_delete "일기를 쓰지 못함"; return 0; }
  url="${URL_SCHEME:-snutt}://diary?lectureId=$id&courseTitle=$(jq -rn --arg v "$title" '$v|@uri')"
  run "$FEATURE_OUT" "$who" links/foreground.yaml -e "PRE_TAB=__none__"
  xcrun simctl openurl "$(udid "$who")" "$url"
  run "$FEATURE_OUT" "$who" features/diary_write.yaml -e "LECTURE_RE=$title"
  run "$FEATURE_OUT" "$who" features/diary_delete.yaml -e "LECTURE_RE=$title" -e "KEEP_RE=$keep"
  return 0
}

stage_post_features() {
  post_begin post-features
  local tag="$RUN_TAG"

  # 컷오버를 넘긴 친구 요청: rich 가 pre 에 이 앱으로 v1 에 보낸 요청을 unverified 가 수락
  if has unverified && has rich; then
    "$S/sim.sh" boot unverified
    run "$FEATURE_OUT" unverified features/friends_accept.yaml -e "REQUESTER_NICK_RE=$(nick_re rich)"
    "$S/sim.sh" shutdown unverified
  fi
  # v1 에서 맺은 친구의 시간표
  if has friend && has rich; then
    "$S/sim.sh" boot friend
    run "$FEATURE_OUT" friend features/friends_view.yaml -e "FRIEND_NICK_RE=$(nick_re rich)"
    "$S/sim.sh" shutdown friend
  fi
  # v1 에서 카카오·구글을 연결한 사용자의 SNS 연동 상태(보기만 한다)
  if has multi; then
    "$S/sim.sh" boot multi
    run "$FEATURE_OUT" multi features/social_link_state.yaml -e "KAKAO_STATE=연동 해제" -e "GOOGLE_STATE=연동 해제"
    "$S/sim.sh" shutdown multi
  fi

  has rich || { traffic v2 post-features; return 0; }
  "$S/sim.sh" boot rich
  # 친구: v1 에서 받은 multi 의 요청 수락, v1 에서 맺은 친구 보기
  has multi && run "$FEATURE_OUT" rich features/friends_accept.yaml -e "REQUESTER_NICK_RE=$(nick_re multi)"
  has friend && run "$FEATURE_OUT" rich features/friends_view.yaml -e "FRIEND_NICK_RE=$(nick_re friend)"
  # 친구 이름 설정(v1 에서 맺은 friend), 친구 삭제(컷오버 뒤 위에서 맺은 unverified),
  # 새 친구 요청(Android 는 소셜 전용 google 이 거절한다. iOS 는 newbie 가 아래에서 거절한다)
  has friend && run "$FEATURE_OUT" rich features/friends_display_name.yaml -e "FRIEND_NICK_RE=$(nick_re friend)" -e "DISPLAY_NAME=E2E친구$tag"
  has unverified && run "$FEATURE_OUT" rich features/friends_delete.yaml -e "FRIEND_RE=$(nick_re unverified)"
  has newbie && run "$FEATURE_OUT" rich features/friend_request.yaml -e "FRIEND_NICK=$(p newbie nickname)"
  # v1 에서 만든 데이터 확인
  run "$FEATURE_OUT" rich features/bookmarks_verify.yaml
  run "$FEATURE_OUT" rich features/vacancy_verify.yaml
  run "$FEATURE_OUT" rich features/diary_list.yaml
  run "$FEATURE_OUT" rich features/diary_detail.yaml -e "LECTURE_RE=운영체제" -e "COMMENT_RE=랩 일기"
  run "$FEATURE_OUT" rich features/notifications.yaml
  run "$FEATURE_OUT" rich features/lecture_detail.yaml -e "LECTURE_RE=운영체제"
  # pre 가 이 앱으로 만든 것: 직접 만든 강의 확인·수정·삭제
  run "$FEATURE_OUT" rich features/lecture_list_has.yaml -e "LECTURE_RE=E2E직접$tag" -e "SHOULD=visible"
  run "$FEATURE_OUT" rich features/custom_lecture_delete.yaml -e "LECTURE_RE=E2E직접$tag"
  run "$FEATURE_OUT" rich features/lecture_list_has.yaml -e "LECTURE_RE=E2E직접$tag" -e "SHOULD=absent"
  run "$FEATURE_OUT" rich features/custom_lecture_create.yaml -e "LECTURE_NAME=E2E새강의$tag"
  run "$FEATURE_OUT" rich features/lecture_list_has.yaml -e "LECTURE_RE=E2E새강의$tag" -e "SHOULD=visible"
  # 검색(필터), 추가, 제거
  run "$FEATURE_OUT" rich features/search_add_remove.yaml \
    -e "QUERY=대학 글쓰기" -e "LECTURE_RE=대학 글쓰기 1" -e "FILTER_CAT=학점" -e "FILTER_OPT=2학점"
  # 강의 검색: 강의 상세, 필터(학년, 분류), 빈 결과. QUERY 는 강의명과 다르게(교수명·줄임말) 준다(common/search_open.yaml).
  run "$FEATURE_OUT" rich features/search_lecture_detail.yaml -e "QUERY=박구조" -e "LECTURE_RE=컴퓨터구조" -e "COURSE_NUMBER=4190\\.308"
  run "$FEATURE_OUT" rich features/search_filter.yaml -e "QUERY=컴공" -e "FILTER_CAT=학년" -e "FILTER_OPT=2학년" -e "EXPECT_RE=자료구조" -e "ABSENT_RE=운영체제"
  run "$FEATURE_OUT" rich features/search_filter.yaml -e "QUERY=컴공" -e "FILTER_CAT=분류" -e "FILTER_OPT=전필" -e "EXPECT_RE=운영체제" -e "ABSENT_RE=자료구조"
  run "$FEATURE_OUT" rich features/search_no_result.yaml
  # 시간표 작성: 겹치는 강의 추가는 서버가 막고 앱이 강제 추가를 묻는다(취소), 강의 비고·색 고치기
  run "$FEATURE_OUT" rich features/lecture_time_conflict.yaml -e "QUERY=박구조" -e "LECTURE_RE=컴퓨터구조" -e "CONFLICT_RE=운영체제"
  run "$FEATURE_OUT" rich features/lecture_remark_edit.yaml -e "LECTURE_RE=자료구조" -e "REMARK=E2E비고$tag"
  run "$FEATURE_OUT" rich features/lecture_color_edit.yaml -e "LECTURE_RE=자료구조"
  # 관심강좌: 검색에서 담기 → 목록에서 시간표에 추가·삭제 → 목록에서 빼기(v1 에서 담은 인공지능 개론은 남는다)
  run "$FEATURE_OUT" rich features/bookmark_add.yaml -e "QUERY=박구조" -e "LECTURE_RE=컴퓨터구조"
  run "$FEATURE_OUT" rich features/bookmark_to_timetable.yaml -e "LECTURE_RE=대학 글쓰기 1"
  run "$FEATURE_OUT" rich features/bookmark_remove.yaml -e "LECTURE_RE=컴퓨터구조" -e "KEEP_RE=인공지능 개론"
  # 빈자리 알림: 검색에서 신청 → 편집으로 해제(v1 에서 신청한 인공지능 개론은 남는다)
  run "$FEATURE_OUT" rich features/vacancy_add.yaml -e "QUERY=박구조" -e "LECTURE_RE=컴퓨터구조"
  run "$FEATURE_OUT" rich features/vacancy_remove.yaml -e "LECTURE_RE=컴퓨터구조" -e "KEEP_RE=인공지능 개론"
  # 강의 리마인더: 강의 상세에서 바꾸기(v1 값 10분 전으로 끝낸다), 리마인더 화면의 다른 선택지
  run "$FEATURE_OUT" rich features/reminder_from_lecture.yaml -e "LECTURE_RE=운영체제"
  run "$FEATURE_OUT" rich features/reminders_options.yaml -e "LECTURE_RE=운영체제"
  # 강의 일기장: 새로 쓰고 지우기(v1 에서 쓴 운영체제 일기는 남는다)
  diary_write_delete rich 자료구조 운영체제
  # 시간표: pre 의 E2E표 이름 변경 → 대표 지정/해제 → 복사 → 복사본 삭제 → 삭제, 새로 만들기·삭제, 가을 메인 대표 복구
  local t1="E2E표$tag" t2="E2E표${tag}R" t3="E2E새표$tag"
  run "$FEATURE_OUT" rich features/timetable_rename.yaml -e "OLD_TITLE_RE=$t1" -e "NEW_TITLE=$t2"
  run "$FEATURE_OUT" rich features/timetable_primary.yaml -e "TITLE_RE=$t2" -e "ACTION=학기 대표 시간표로 지정" -e "EXPECT=학기 대표 시간표 해제"
  run "$FEATURE_OUT" rich features/timetable_primary.yaml -e "TITLE_RE=$t2" -e "ACTION=학기 대표 시간표 해제" -e "EXPECT=학기 대표 시간표로 지정"
  run "$FEATURE_OUT" rich features/timetable_copy.yaml -e "TITLE_RE=$t2"
  run "$FEATURE_OUT" rich features/timetable_delete.yaml -e "TITLE_RE=$t2 \\(1\\)"
  run "$FEATURE_OUT" rich features/timetable_delete.yaml -e "TITLE_RE=$t2"
  run "$FEATURE_OUT" rich features/timetable_create.yaml -e "NEW_TITLE=$t3"
  run "$FEATURE_OUT" rich features/timetable_delete.yaml -e "TITLE_RE=$t3"
  run "$FEATURE_OUT" rich features/timetable_primary.yaml -e "TITLE_RE=가을 메인" -e "ACTION=학기 대표 시간표로 지정" -e "EXPECT=학기 대표 시간표 해제"
  # 다른 학기 시간표로 바꿨다가 돌아오기, 현재 시간표 테마 바꾸기(시간표 메뉴)
  run "$FEATURE_OUT" rich features/select_timetable.yaml -e "TITLE_RE=봄 학기" -e "SEMESTER_LABEL=2026년 1학기"
  run "$FEATURE_OUT" rich features/select_timetable.yaml
  run "$FEATURE_OUT" rich features/timetable_theme_drawer.yaml -e "TITLE_RE=가을 메인" -e "THEME_NAME=랩 테마"
  # 테마, 설정 화면들
  run "$FEATURE_OUT" rich features/theme_custom.yaml -e "THEME_NAME=E2ET$tag" -e "THEME_NAME2=E2EU$tag"
  # 커스텀 테마: v1 에서 만든 테마(색 2개) 상세·복제·색 추가, v1 에서 담은 테마 상세, 제공 테마 적용.
  # Android 는 공개한 '랩 테마'를 쓴다. iOS 4.3.3 은 공개한 테마를 시간표 테마 화면에 보여 주지 않아(ThemeSettingsScene.swift:77-79)
  # 랩이 iosrich 에게만 만드는 공개하지 않은 '랩 비공개 테마'를 쓴다. 제공 테마 이름은 iOS 에서 내부 이름(fall = 가을)이다.
  run "$FEATURE_OUT" rich features/theme_v1_detail.yaml -e "THEME_NAME=랩 비공개 테마" -e "COLOR_COUNT=2"
  run "$FEATURE_OUT" rich features/theme_duplicate.yaml -e "THEME_NAME=랩 비공개 테마"
  run "$FEATURE_OUT" rich features/theme_color_add.yaml -e "THEME_NAME=랩 비공개 테마" -e "COLOR_COUNT=2"
  run "$FEATURE_OUT" rich features/theme_downloaded_detail.yaml -e "THEME_NAME=밥의 공개 테마"
  run "$FEATURE_OUT" rich features/theme_builtin_apply.yaml -e "THEME_NAME=fall"
  run "$FEATURE_OUT" rich features/push_prefs.yaml
  run "$FEATURE_OUT" rich features/reminders.yaml
  run "$FEATURE_OUT" rich features/settings_pages.yaml
  # 설정: 내 계정 정보, 시간표 설정(교수 표시), 색상 모드(Android 의 화면 모드), 개발자 괴롭히기(피드백이 랩에 닿는지)
  run "$FEATURE_OUT" rich features/my_account.yaml
  run "$FEATURE_OUT" rich features/timetable_settings.yaml -e "PROFESSOR_RE=김운영"
  run "$FEATURE_OUT" rich features/display_mode.yaml
  run_ok "$FEATURE_OUT" rich features/feedback_send.yaml -e "MESSAGE=E2E feedback $tag" \
    && { "$LAB" feedback-contains "E2E feedback $tag" || fail "$FEATURE_OUT/rich/feedback_send:랩이 받은 피드백(GET /feedback)에 보낸 글이 없음"; }
  run "$FEATURE_OUT" rich features/social_link_state.yaml -e "KAKAO_STATE=연동" -e "GOOGLE_STATE=연동"
  run "$FEATURE_OUT" rich features/account_nickname.yaml -e "NEW_NICK=E2E$tag"
  # 컷오버 전에 만들어진 알림을 알림함에서 눌러 이동(NotificationsListScene.swift:25-29 → MainContentViewModel+URLScheme.swift)
  notif_taps "$FEATURE_OUT"
  web_views "$FEATURE_OUT" download
  "$S/sim.sh" shutdown rich
  # rich 가 위에서 보낸 친구 요청을 newbie 가 거절한다(Android 는 소셜 전용 google). rich 는 기능 워크 끝에서 닉네임을 E2E<tag> 로 바꿨다.
  if has newbie && has rich; then
    "$S/sim.sh" boot newbie
    run "$FEATURE_OUT" newbie features/friends_decline.yaml -e "REQUESTER_NICK_RE=E2E$tag#[0-9]+"
    "$S/sim.sh" shutdown newbie
  fi
  traffic v2 post-features
}

# 알림함 탭. pre(v1)에서도 같은 것을 돌려 기준선으로 삼는다(mode=baseline: 결과만 notif-taps.tsv 에 남긴다).
# post 에서 실패했는데 v1 기준선도 실패였다면 컷오버와 무관한 앱 동작이라 app-findings.txt 에 따로 남기고,
# v1 에서 되던 것이 실패하면 컷오버 실패다.
NOTIF_TOAST='시간표에서 삭제된 강의입니다\.|존재하지 않는 시간표입니다\.|관심강좌에서 삭제된 강의입니다\.|올바르지 않은 정보입니다\.'  # navigation.error.* (Timetable Base:157-160)
notif_tap() {  # notif_tap <stage> <mode> <name> <notif-re> <expect-re> <reject-re>
  local stage="$1" mode="$2" name="$3" res=pass
  persona_env rich
  maestro_run "$(udid rich)" "$OUT_DIR/$stage/notif-$name/rich" "$MAESTRO_DIR/features/notification_tap.yaml" "${ENV_ARGS[@]}" \
    -e "NOTIF_TEXT_RE=$4" -e "EXPECT_RE=$5" -e "REJECT_RE=$6" || res=fail
  printf '%s\t%s\t%s\n' "$mode" "$name" "$res" >> "$OUT_DIR/notif-taps.tsv"
  [[ "$mode" == baseline || "$res" == pass ]] && return 0
  if [[ "$(awk -F'\t' -v n="$name" '$1=="baseline" && $2==n {print $3}' "$OUT_DIR/notif-taps.tsv" | tail -1)" == fail ]]; then
    log "notif-$name: v1 기준선에서도 실패 → 앱 동작으로 기록"
    echo "notif-$name: fails on v1 baseline too (app behavior)" >> "$OUT_DIR/app-findings.txt"
  else
    fail "$stage/notif-$name"
  fi
}

notif_taps() {  # notif_taps <stage> [baseline|check]
  local stage="$1" mode="${2:-check}"
  # timetable-lecture → 현재 시간표의 강의 상세(normal 모드 '편집'). 실패 토스트가 없어야 한다.
  notif_tap "$stage" "$mode" timetable-lecture "운영체제 강의실이 바뀌었습니다" "편집" "$NOTIF_TOAST"
  # bookmarks → 관심강좌 미리보기('세부사항'). 4.3.3 은 semester 를 숫자로만 읽어(handleBookmarkScheme) 시드의 semester=AUTUMN 에서
  # '올바르지 않은 정보입니다.' 를 띄운다. v1 기준선도 같으면 앱 동작으로 남는다.
  notif_tap "$stage" "$mode" bookmarks "관심 강좌가 바뀌었습니다" "세부사항" "$NOTIF_TOAST"
  # friends → 친구 탭 + 친구 메뉴(friend_menu_tab_active '친구 목록')
  notif_tap "$stage" "$mode" friends "친구 요청이 왔습니다" "친구 목록" "__none__"
}

# 강의평 탭·테마 마켓 웹뷰(앱이 심은 쿠키로 웹이 인증된 화면을 그리는지). 앱은 https 로만 열어 tls-proxy.sh 가 LAB_SNUEV_WEB_UPSTREAM,
# LAB_THEME_WEB_UPSTREAM 을 받아 줄 때만 돈다(run-all.sh 는 비워 둔다: https 페이지가 http 랩 API 를 부르면 WKWebView 가 막는다, README).
# mode: view(pre: 강의평 탭·내 강의평, 강의 상세의 강의평 시트, 테마 마켓) | download(post: + 검색·검색 결과 강의평, 웹에서 테마 담기 → 네이티브 목록)
web_views() {
  local stage="$1" mode="${2:-view}"
  if [[ -z "${LAB_SNUEV_WEB_UPSTREAM:-}" || -z "${LAB_THEME_WEB_UPSTREAM:-}" ]]; then
    log "웹 업스트림(LAB_SNUEV_WEB_UPSTREAM, LAB_THEME_WEB_UPSTREAM)이 없어 강의평 탭·테마 마켓 웹뷰 플로를 건너뛴다"
    echo "web_views $stage skipped: web upstreams not set" >> "$OUT_DIR/skipped.txt"
    return 0
  fi
  run "$stage" rich features/reviews_web.yaml
  run "$stage" rich features/review_from_lecture.yaml -e "LECTURE_RE=운영체제"
  if [[ "$mode" == download ]]; then
    # 강의평: 강의평 탭 검색 → 강의 강의평, 강의 검색 결과의 강의평 시트
    run "$stage" rich features/reviews_search.yaml -e "QUERY=운영체제" -e "LECTURE_RE=운영체제" -e "PROFESSOR_RE=김운영"
    run "$stage" rich features/review_from_search.yaml -e "QUERY=김운영" -e "LECTURE_RE=운영체제"
    # 웹 E2E 의 webrich 가 올린 테마(시드의 '랩 공개 테마', 웹 pre 가 올린 '컷오버 android <run>'). webrich 는 iOS 묶음 밖이라 접두어 없이 찾는다.
    run "$stage" rich features/theme_market_download.yaml \
      -e "PUBLISHER_RE=$(re_escape "$(PERSONA_PREFIX='' "$LAB" persona webrich nickname | sed 's/#.*//')")" \
      -e "THEME_NAME=랩 공개 테마|컷오버 android .*"
  else
    run "$stage" rich features/theme_market.yaml
  fi
}

stage_post_links() {
  post_begin post-links
  has rich || { traffic v2 post-links; return 0; }
  mkdir -p "$OUT_DIR/post/links"
  local L="$S/links.sh" i=0 link host expect reject links=() payloads=() kind before j=0 push url
  "$S/sim.sh" boot rich
  # 1) 푸시 탭(= url_scheme 열기, links.sh 머리말): 컷오버 전 알림의 deeplink(v1 값, 랩이 컷오버 직전에 다시 읽음)와 고정 링크.
  #    도착 화면은 4.3.3 의 handleURLScheme(MainContentViewModel+URLScheme.swift:23-46) 기준이라 Android 와 다르다.
  mapfile -t links < <("$LAB" notification-links rich | sort -u)
  for link in "${links[@]}"; do
    [[ -n "$link" ]] || continue
    i=$((i + 1)); host="$(sed -E 's#^[a-z-]+://([^/?]+).*#\1#' <<<"$link")"
    reject="$NOTIF_TOAST"
    case "$host" in
      notifications) expect="운영체제 강의실이 바뀌었습니다" ;;
      # 4.3.3 은 vacancy 에서 아무것도 하지 않는다(case "vacancy": break). 살아 있고 로그인 유지만 본다.
      vacancy) expect="검색" ;;
      # semester=AUTUMN 을 숫자로 읽지 못해 '올바르지 않은 정보입니다.'(handleBookmarkScheme :66-85). 실패가 예상되는 확인이다(README).
      bookmarks) expect="세부사항" ;;
      diary) expect="(?s).*의견을 남겨보세요.*" ;;
      timetable-lecture) expect="편집" ;;
      friends) expect="친구 목록" ;;
      *) expect="검색" ;;
    esac
    "$L" push rich "push-v1-$i-$host" "$link" "$expect" "$reject" || fail "post/links/push-v1-$i-$host"
  done
  "$L" push rich "push-fixed-notifications" "${URL_SCHEME:-snutt}://notifications" "운영체제 강의실이 바뀌었습니다" || fail "post/links/push-fixed-notifications"
  "$L" push rich "push-fixed-friends" "${URL_SCHEME:-snutt}://friends" "친구 목록" || fail "post/links/push-fixed-friends"
  # 2) v2 가 보내는 푸시(빈자리, 일기장)와 v2 가 만드는 딥링크 모양(강의 변경, 관심강좌, 일기장). 랩이 v2 빈으로 만들고 캡처한다.
  #    캡처된 페이로드를 APNs 로 보내 실제 알림 배너를 누른다.
  before="$("$LAB" push-apns rich v2 | wc -l)"
  "$LAB" trigger vacancy "persona=rich" >/dev/null || fail "post/links/trigger-vacancy"
  "$LAB" trigger diary >/dev/null || fail "post/links/trigger-diary"
  for kind in timetable-lecture bookmarks diary; do
    "$LAB" trigger deeplink "persona=rich" "kind=$kind" > "$OUT_DIR/post/links/trigger-$kind.json" || fail "post/links/trigger-deeplink-$kind"
  done
  sleep 3
  mapfile -t payloads < <("$LAB" push-apns rich v2 | tail -n +"$((before + 1))")
  for push in "${payloads[@]}"; do
    [[ -n "$push" ]] || continue
    url="$(jq -r '.url_scheme // empty' <<<"$push")"
    j=$((j + 1)); host="$(sed -E 's#^[a-z-]+://([^/?]+).*#\1#' <<<"${url:-none://none}")"
    case "$host" in
      diary) expect="(?s).*의견을 남겨보세요.*" ;;
      bookmarks) expect="세부사항" ;;
      timetable-lecture) expect="편집" ;;
      *) expect="검색" ;;
    esac
    printf '%s\n' "$push" > "$OUT_DIR/post/links/push-v2-$j.json"
    "$L" apns rich "push-v2-$j-$host" "$push" "$expect" "$NOTIF_TOAST" || fail "post/links/push-v2-$j-$host"
  done
  (( j > 0 )) || { log "v2 푸시가 캡처되지 않았다"; fail "post/links/no-v2-push"; }
  "$S/sim.sh" shutdown rich
  traffic v2 post-links
}

stage_post_fresh() {
  post_begin post-fresh
  local tag="$RUN_TAG" st=post/fresh token code
  # v1 카카오 초대 링크: rich 가 v1 에서 발급한 토큰을 연다 → rich 와 친구가 된다.
  # Android 는 소셜 전용 kakao 가 연다. iOS 는 newbie 가 연다(post-features 에서 rich 의 요청을 거절해 아직 친구가 아니다).
  if has rich && has newbie; then
    "$S/sim.sh" boot newbie
    token="$("$LAB" friend-token rich || true)"
    if [[ -n "$token" ]]; then
      LINKS_STAGE=post/fresh "$S/links.sh" kakao newbie "kakao-v1-token" "$token" "친구 시간표" || fail "$st/kakao-link"
      # rich 는 기능 워크 끝에서 닉네임을 E2E<tag> 로 바꿨다(account_nickname). 랩 /status 는 v1 시절 닉네임이다.
      run "$st" newbie features/friends_view.yaml -e "FRIEND_NICK_RE=E2E$tag#[0-9]+"
    else
      fail "$st/kakao-link(no v1 token)"
    fi
    "$S/sim.sh" shutdown newbie
  fi
  # 미인증 이메일로 비밀번호 재설정 메일: v1 기준선(pre)과 같아야 한다(v1: 404 16388 로 막아 오류, 메일 없음)
  if has unverified; then
    "$S/sim.sh" boot unverified
    reset_mail_probe "$st"
    local pre_line post_line
    pre_line="$(awk -F'\t' '$1=="pre"{print $2"/"$3}' "$OUT_DIR/reset-unverified-email.tsv" 2>/dev/null | tail -1)"
    post_line="$(awk -F'\t' -v s="$st" '$1==s{print $2"/"$3}' "$OUT_DIR/reset-unverified-email.tsv" | tail -1)"
    [[ -z "$pre_line" || "$pre_line" == "$post_line" ]] || fail "$st/unverified/reset-mail-unverified-email(v1 mail/app=$pre_line v2=$post_line)"
    "$S/sim.sh" shutdown unverified
  fi
  # 새 가입 → 메인. 새 사용자의 새 휴대폰 대신 newbie 시뮬레이터에서 로그아웃하고 시작한다(결과 디렉터리 이름은 newbie 지만 새로 만든 계정이다).
  # 가입 직후 이메일 인증(Android signup_verify_start/code)은 4.3.3 에서 닿을 수 없어 돌지 않는다(README "검증하지 않은 범위").
  if has newbie; then
    local nid="e2e${tag}new" npw="E2e${tag}pw4" npw2="E2e${tag}pw5"
    local U=(-e "USER_ID=$nid" -e "USER_EMAIL=$nid@snu.ac.kr")
    "$S/sim.sh" boot newbie
    run "$st" newbie common/logout.yaml
    run "$st" newbie features/signup.yaml -e "NEW_ID=$nid" -e "NEW_PW=$npw" -e "NEW_EMAIL_LOCAL=$nid"
    # 새 사용자: 비밀번호 변경 → 콜드 스타트 유지 → 로그아웃 → 새 비밀번호 로그인 → 탈퇴 → 탈퇴 계정 로그인 거부
    run "$st" newbie features/change_password.yaml "${U[@]}" -e "USER_PW=$npw" -e "NEW_PW=$npw2"
    run "$st" newbie common/launch.yaml
    run "$st" newbie common/assert_home.yaml
    run "$st" newbie common/logout.yaml
    run "$st" newbie common/login_local.yaml "${U[@]}" -e "USER_PW=$npw2"
    run "$st" newbie features/delete_account.yaml "${U[@]}"
    run "$st" newbie common/login_local_expect_fail.yaml "${U[@]}" -e "USER_PW=$npw2"
    "$S/sim.sh" shutdown newbie
  fi
  # rich: 로그아웃 → 다시 로그인 → 로그아웃 → 아이디 찾기(메일에 아이디) → 비밀번호 재설정(메일 코드 8자) → 새 비밀번호로 로그인
  if has rich; then
    local email id pw3
    email="$(p rich email)"; id="$(p rich localId)"; pw3="E2e${tag}pw3"
    "$S/sim.sh" boot rich
    run "$st" rich common/launch.yaml
    run "$st" rich common/logout.yaml
    run "$st" rich common/login_local.yaml
    run "$st" rich common/logout.yaml
    run "$st" rich features/find_id.yaml
    sleep 3
    "$LAB" mail-contains "$email" "$id" || fail "$st/find-id-mail-missing"
    run "$st" rich features/reset_password_request.yaml
    sleep 3
    code="$(CODE_LENGTH=8 "$LAB" mail-code "$email" || true)"
    if [[ -n "$code" ]]; then
      # 앱은 1단계 화면(코드 입력)에 그대로 있어야 한다. reset_password_complete 는 launchApp 하지 않는다.
      run "$st" rich features/reset_password_complete.yaml -e "CODE=$code" -e "NEW_PW=$pw3"
      run "$st" rich common/launch.yaml
      run "$st" rich common/login_local.yaml -e "USER_PW=$pw3"
    else fail "$st/reset-mail-code-missing"; fi
    "$S/sim.sh" shutdown rich
  fi
  traffic v2 post-fresh
}
