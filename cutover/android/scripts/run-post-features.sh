#!/usr/bin/env bash
# run-cutover.sh 가 source 한다(단독 실행하지 않는다). post 의 기능 워크, 링크, 새 흐름.
# 모든 플로를 끝까지 돌리고 실패를 모아 보고한다(SOFT=1): 실패 하나가 뒤 확인을 가리지 않게.
# 페르소나 상태는 post-survival 이 보관한 post-<persona> 를 되돌려 쓰고, 끝나면 다시 보관한다.

FEATURE_OUT=post/features

# 앞 단계(행 위치 찾기 등)가 실패해 그 플로를 돌리지 못했다. 대시보드는 "<단계>/<묶음>/<플로>:skipped:<이유>" 를
# 그 플로의 test case 에 FAIL 로 붙인다(미실행으로 보이지 않게).
skipped() { FAILURES+=("$FEATURE_OUT/$1/$(basename "$2" .yaml):skipped:$3"); log "SKIPPED: $FEATURE_OUT/$1/$2 ($3)"; }

# 서랍을 열고 그 행의 y 를 읽는다. 결과: ROW_Y. 못 찾으면 <flow> 를 건너뛴 것으로 남긴다.
drawer_row_y() {  # drawer_row_y <persona> <title-regex> <flow>
  run "$FEATURE_OUT" "$1" common/open_drawer_fresh.yaml -e "TITLE_RE=$2"
  ROW_Y="$("$S/ui.sh" row-y "$2")" || { (( $? == 3 )) && skipped "$1" "$3" "Maestro 드라이버 장애로 화면을 읽지 못함(세 번 다시 읽음)" || skipped "$1" "$3" "서랍에서 시간표 행 '$2' 을 찾지 못함"; return 1; }
}

# 서랍 행 동작. 각 호출 전에 서랍을 새로 열고 위치를 다시 읽는다(목록이 바뀌므로). 선택 실행이면 고른 플로만 서랍을 연다.
# (set -e 아래라 실패해도 0 을 돌려준다. 실패는 run/drawer_row_y 가 FAILURES 에 남긴다.)
tt_rename()  { want sub:features post:timetable_rename || return 0; drawer_row_y rich "$1" timetable_rename && run "$FEATURE_OUT" rich features/timetable_rename.yaml -e "ROW_POINT=840,$ROW_Y" -e "OLD_TITLE_RE=$1" -e "NEW_TITLE=$2"; return 0; }
tt_primary() { want sub:features post:timetable_primary || return 0; drawer_row_y rich "$1" timetable_primary && run "$FEATURE_OUT" rich features/timetable_primary.yaml -e "ROW_POINT=840,$ROW_Y" -e "ACTION=$2" -e "EXPECT=$3"; return 0; }
tt_copy()    { want sub:features post:timetable_copy || return 0; drawer_row_y rich "$1" timetable_copy && run "$FEATURE_OUT" rich features/timetable_copy.yaml -e "COPY_POINT=735,$ROW_Y" -e "TITLE_RE=$1"; return 0; }
tt_theme()   { want sub:features post:timetable_theme_drawer || return 0; drawer_row_y rich "$1" timetable_theme_drawer && run "$FEATURE_OUT" rich features/timetable_theme_drawer.yaml -e "ROW_POINT=840,$ROW_Y" -e "THEME_NAME=$2"; return 0; }
tt_delete()  { want sub:features post:timetable_delete || return 0; drawer_row_y rich "$1" timetable_delete && run "$FEATURE_OUT" rich features/timetable_delete.yaml -e "ROW_POINT=840,$ROW_Y" -e "TITLE_RE=$1"; return 0; }

# 친구 서랍(친구 목록)을 열고 그 친구 행의 y 를 읽는다. 행 ⋮ 는 contentDescription 이 없어 x=840 고정. 결과: ROW_Y
friend_row_y() {  # friend_row_y <persona> <nick-regex> <flow>
  run "$FEATURE_OUT" "$1" common/friends_drawer.yaml -e "TAB_NAME=친구 목록"
  ROW_Y="$("$S/ui.sh" row-y "$2")" || { (( $? == 3 )) && skipped "$1" "$3" "Maestro 드라이버 장애로 화면을 읽지 못함(세 번 다시 읽음)" || skipped "$1" "$3" "친구 목록에서 '$2' 을 찾지 못함"; return 1; }
}
friend_display_name() { want sub:features post:friends_display_name || return 0; friend_row_y rich "$1" friends_display_name && run "$FEATURE_OUT" rich features/friends_display_name.yaml -e "ROW_POINT=840,$ROW_Y" -e "FRIEND_NICK_RE=$1" -e "DISPLAY_NAME=$2"; return 0; }
friend_delete()       { want sub:features post:friends_delete || return 0; friend_row_y rich "$1" friends_delete && run "$FEATURE_OUT" rich features/friends_delete.yaml -e "ROW_POINT=840,$ROW_Y" -e "FRIEND_RE=$1"; return 0; }

# 강의 일기장: 일기를 푸시(snutt://diary)로 열어 쓰고, 목록에서 펼쳐 그 일기의 휴지통(x=948 고정, 강의명 행의 y)을 눌러 지운다.
diary_write_delete() {  # diary_write_delete <persona> <course-title> <keep-title>
  local who="$1" title="$2" keep="$3" id y
  want sub:features post:diary_write post:diary_delete || return 0
  id="$("$LAB" lecture-id "$who" 2026 3 "$title")" || true
  [[ -n "$id" ]] || { skipped "$who" diary_write "랩 검색으로 '$title' 강의 id 를 얻지 못함"; skipped "$who" diary_delete "일기를 쓰지 못함"; return 0; }
  adbs shell am start -n "$APP_ID/com.wafflestudio.snutt2.RootActivity" -f 0x10008000 --es url_scheme "'snutt://diary?lectureId=$id&courseTitle=$title'" >/dev/null </dev/null
  run "$FEATURE_OUT" "$who" features/diary_write.yaml -e "LECTURE_RE=$title"
  run "$FEATURE_OUT" "$who" common/diary_history_open.yaml -e "LECTURE_RE=$title"
  y="$("$S/ui.sh" row-y "$title")" || { skipped "$who" diary_delete "강의 일기장에서 '$title' 일기를 찾지 못함"; return 0; }
  run "$FEATURE_OUT" "$who" features/diary_delete.yaml -e "DELETE_POINT=948,$y" -e "LECTURE_RE=$title" -e "KEEP_RE=$keep"
  return 0
}

stage_post_features() {
  # 선택 실행: 기능 워크의 플로를 고르지 않았으면 건너뛴다. 고른 플로가 있으면 그 플로의 페르소나 묶음만 돈다(run() 이 고르지 않은 플로를 건너뛴다)
  only_features || return 0
  ensure_env
  [[ "$("$LAB" phase)" == v2 ]] || die "post 기능 워크는 랩이 v2 일 때"
  "$LAB" mark "android post features $RUN_TAG" >/dev/null
  logcat_mark
  local SOFT=1 tag="$RUN_TAG"

  # 컷오버를 넘긴 친구 요청: rich 가 pre 에 이 앱으로 v1 에 보낸 요청을 unverified 가 수락
  if has unverified && has rich && want sub:features post:friends_accept; then
    "$APPST" restore post-unverified
    run "$FEATURE_OUT" unverified common/launch.yaml
    run "$FEATURE_OUT" unverified features/friends_accept.yaml -e "REQUESTER_NICK_RE=$(nick_re rich)"
    "$APPST" save post-unverified
  fi
  # v1 에서 맺은 친구의 시간표
  if has friend && has rich && want sub:features post:friends_view; then
    "$APPST" restore post-friend
    run "$FEATURE_OUT" friend common/launch.yaml
    run "$FEATURE_OUT" friend features/friends_view.yaml -e "FRIEND_NICK_RE=$(nick_re rich)"
    "$APPST" save post-friend
  fi
  if has multi && want sub:features post:social_link_state; then
    "$APPST" restore post-multi
    run "$FEATURE_OUT" multi common/launch.yaml
    run "$FEATURE_OUT" multi features/social_link_state.yaml -e "EXPECT1=카카오 계정 연동 해제" -e "EXPECT2=구글 계정 연동 해제"
    "$APPST" save post-multi
  fi

  has rich || return 0
  "$APPST" restore post-rich
  run "$FEATURE_OUT" rich common/launch.yaml
  # 친구: v1 에서 받은 multi 의 요청 수락, v1 에서 맺은 친구 보기
  has multi && run "$FEATURE_OUT" rich features/friends_accept.yaml -e "REQUESTER_NICK_RE=$(nick_re multi)"
  has friend && run "$FEATURE_OUT" rich features/friends_view.yaml -e "FRIEND_NICK_RE=$(nick_re friend)"
  # 친구 이름 설정(v1 에서 맺은 friend), 친구 삭제(컷오버 뒤 위에서 맺은 unverified), 새 친구 요청(google 이 아래에서 거절)
  has friend && friend_display_name "$(nick_re friend)" "E2E친구$tag"
  has unverified && friend_delete "$(nick_re unverified)"
  local google=""
  [[ " ${SOCIAL[*]} " == *" google "* ]] && google="$(p google nickname)"
  [[ -n "$google" ]] && run "$FEATURE_OUT" rich features/friend_request.yaml -e "FRIEND_NICK=$google"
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
  # 시간표 작성: 겹치는 강의 추가는 서버가 막고 앱이 덮어쓰기를 묻는다(취소), 강의 비고·색 고치기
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
  tt_rename "$t1" "$t2"
  tt_primary "$t2" "학기 대표 시간표로 지정" "학기 대표 시간표 해제"
  tt_primary "$t2" "학기 대표 시간표 해제" "학기 대표 시간표로 지정"
  tt_copy "$t2"
  tt_delete "$t2 \\(1\\)"
  tt_delete "$t2"
  run "$FEATURE_OUT" rich features/timetable_create.yaml -e "NEW_TITLE=$t3" -e "TITLE_RE=가을 메인"
  tt_delete "$t3"
  tt_primary "가을 메인" "학기 대표 시간표로 지정" "학기 대표 시간표 해제"
  # 다른 학기 시간표로 바꿨다가 돌아오기, 현재 시간표 테마 바꾸기(서랍 메뉴)
  run "$FEATURE_OUT" rich features/select_timetable.yaml -e "TITLE_RE=봄 학기" -e "SEMESTER_LABEL=2026년 1학기"
  run "$FEATURE_OUT" rich features/select_timetable.yaml
  tt_theme "가을 메인" "랩 테마"
  # 테마, 설정 화면들
  run "$FEATURE_OUT" rich features/theme_custom.yaml -e "THEME_NAME=E2ET$tag" -e "THEME_NAME2=E2EU$tag"
  # 커스텀 테마: v1 에서 만든 랩 테마(색 2개) 상세·복제·색 추가, v1 에서 담은 테마 상세, 제공 테마 적용
  run "$FEATURE_OUT" rich features/theme_v1_detail.yaml -e "THEME_NAME=랩 테마" -e "COLOR_COUNT=2"
  run "$FEATURE_OUT" rich features/theme_duplicate.yaml -e "THEME_NAME=랩 테마"
  run "$FEATURE_OUT" rich features/theme_color_add.yaml -e "THEME_NAME=랩 테마" -e "COLOR_COUNT=2"
  run "$FEATURE_OUT" rich features/theme_downloaded_detail.yaml -e "THEME_NAME=밥의 공개 테마"
  run "$FEATURE_OUT" rich features/theme_builtin_apply.yaml -e "THEME_NAME=가을"
  run "$FEATURE_OUT" rich features/push_prefs.yaml
  run "$FEATURE_OUT" rich features/reminders.yaml
  run "$FEATURE_OUT" rich features/settings_pages.yaml
  # 설정: 내 계정 정보, 시간표 설정(교수 표시), 화면 모드, 개발자 괴롭히기(피드백이 랩에 닿는지)
  run "$FEATURE_OUT" rich features/my_account.yaml
  run "$FEATURE_OUT" rich features/timetable_settings.yaml -e "PROFESSOR_RE=김운영"
  run "$FEATURE_OUT" rich features/display_mode.yaml
  want sub:features post:feedback_send && run "$FEATURE_OUT" rich features/feedback_send.yaml -e "MESSAGE=E2E feedback $tag" \
    && { "$LAB" feedback-contains "E2E feedback $tag" || FAILURES+=("$FEATURE_OUT/rich/feedback_send:랩이 받은 피드백(GET /feedback)에 보낸 글이 없음"); }
  run "$FEATURE_OUT" rich features/social_link_state.yaml -e "EXPECT1=카카오 계정 연동" -e "EXPECT2=구글 계정 연동"
  run "$FEATURE_OUT" rich features/account_nickname.yaml -e "NEW_NICK=E2E$tag"
  # 컷오버 전에 만들어진 알림을 알림함에서 눌러 이동(NotificationsViewModel → DeeplinkParser)
  want sub:features post:notification_tap && notif_taps "$FEATURE_OUT"
  web_views "$FEATURE_OUT" download
  "$APPST" save post-rich-walk
  # rich 가 위에서 보낸 친구 요청을 google(소셜 전용)이 거절한다. rich 는 기능 워크 끝에서 닉네임을 E2E<tag> 로 바꿨다.
  if [[ -n "$google" ]] && want sub:features post:friends_decline; then
    "$APPST" restore post-google
    run "$FEATURE_OUT" google common/launch.yaml
    run "$FEATURE_OUT" google features/friends_decline.yaml -e "REQUESTER_NICK_RE=E2E$tag#[0-9]+"
    "$APPST" save post-google
  fi
  logcat_save "$FEATURE_OUT"
  # 선택 실행에서 기능 워크 일부만 돌았으면 트래픽 판정은 하지 않는다(하위 단계 전체를 돌지 않아 판정이 그 test case 와 맞지 않는다)
  want sub:features || return 0
  "$S/check-traffic.sh" v2 post-features || FAILURES+=("traffic/post-features")
}

# 알림함 탭. pre(v1)에서도 같은 것을 돌려 기준선으로 삼는다(mode=baseline: 결과만 notif-taps.tsv 에 남긴다).
# post 에서 실패했는데 v1 기준선도 실패였다면 컷오버와 무관한 앱 동작이라 app-findings.txt 에 따로 남기고,
# v1 에서 되던 것이 실패하면 컷오버 실패(FAILURES)다.
notif_tap() {  # notif_tap <stage> <mode> <name> <notif-re> <expect-re> <reject-re>
  local stage="$1" mode="$2" name="$3" res=pass
  persona_env rich
  maestro_run "$REPORTS_DIR/$stage/notif-$name/rich" "$MAESTRO_DIR/features/notification_tap.yaml" "${ENV_ARGS[@]}" \
    -e "NOTIF_TEXT_RE=$4" -e "EXPECT_RE=$5" -e "REJECT_RE=$6" || res=fail
  printf '%s\t%s\t%s\n' "$mode" "$name" "$res" >> "$REPORTS_DIR/notif-taps.tsv"
  [[ "$mode" == baseline || "$res" == pass ]] && return 0
  if [[ "$(awk -F'\t' -v n="$name" '$1=="baseline" && $2==n {print $3}' "$REPORTS_DIR/notif-taps.tsv" | tail -1)" == fail ]]; then
    log "notif-$name: v1 기준선에서도 실패 → 앱 동작으로 기록"
    echo "notif-$name: fails on v1 baseline too (app behavior)" >> "$REPORTS_DIR/app-findings.txt"
  else
    FAILURES+=("$stage/notif-$name")
  fi
}

notif_taps() {  # notif_taps <stage> [baseline|check]
  local stage="$1" mode="${2:-check}"
  # timetable-lecture → DeeplinkTimetableLectureDetail: "해당 시간표로 이동" 버튼. 실패 문구가 없어야 한다.
  notif_tap "$stage" "$mode" timetable-lecture "운영체제 강의실이 바뀌었습니다" "해당 시간표로 이동" "시간표에서 삭제된 강좌입니다"
  # bookmarks → DeeplinkBookmarkLectureDetail: 강의명. "관심강좌 목록에서 삭제된 강좌입니다" 가 아니어야 한다.
  notif_tap "$stage" "$mode" bookmarks "관심 강좌가 바뀌었습니다" "인공지능 개론" "관심강좌 목록에서 삭제된 강좌입니다"
  # friends → 홈의 친구 탭
  notif_tap "$stage" "$mode" friends "친구 요청이 왔습니다" "친구 시간표" "__none__"
}

# 강의평 탭·테마 마켓 웹뷰(앱이 심은 쿠키로 웹이 인증된 화면을 그리는지). cutover/web 의 강의평(15174)·테마 마켓(15175) 서버가
# 떠 있을 때만 돈다(cutover/run-all.sh 가 띄운다). 에뮬레이터의 localhost:15174/15175/18080 은 emu.sh 가 adb reverse 로 호스트에 잇는다.
# 웹 빌드는 브라우저 쪽 API 주소(LAB_API_URL, http://localhost:18080)를 굽고 Next SSR 은 호스트에서 같은 주소를 부르므로
# 데스크톱 Playwright 와 에뮬레이터가 같은 빌드를 쓴다.
# mode: view(pre: 강의평 탭·내 강의평, 강의 상세의 강의평 시트, 테마 마켓) | download(post: + 웹에서 테마 담기 → 네이티브 목록)
web_views() {
  local stage="$1" mode="${2:-view}" SOFT=1 ok=1 port
  for port in 15174 15175; do curl -fsS -o /dev/null -m 3 "http://127.0.0.1:$port/api/health-check" || ok=0; done
  if [[ "$ok" == 0 ]]; then
    log "웹뷰 서버(15174/15175)가 없어 강의평 탭·테마 마켓 웹뷰 플로를 건너뛴다(cutover/run-all.sh 또는 node cutover/web/build/serve.mjs)"
    echo "web_views $stage skipped: web servers not up" >> "$REPORTS_DIR/skipped.txt"
    return 0
  fi
  run "$stage" rich features/reviews_web.yaml
  run "$stage" rich features/review_from_lecture.yaml -e "LECTURE_RE=운영체제"
  if [[ "$mode" == download ]]; then
    # 강의평: 강의평 탭 검색 → 강의 강의평, 강의 검색 결과의 강의평 시트
    run "$stage" rich features/reviews_search.yaml -e "QUERY=운영체제" -e "LECTURE_RE=운영체제" -e "PROFESSOR_RE=김운영"
    run "$stage" rich features/review_from_search.yaml -e "QUERY=김운영" -e "LECTURE_RE=운영체제"
  fi
  if [[ "$mode" == download ]]; then
    # 웹 E2E 의 webrich 가 올린 테마(시드의 "랩 공개 테마", 웹 pre 가 올린 "컷오버 android <run>"). rich 는 아직 담지 않았다.
    # 담기 전 rich 의 담은 테마는 "밥의 공개 테마" 하나뿐이라 둘 중 하나가 보이면 담은 것이 반영된 것이다.
    run "$stage" rich features/theme_market_download.yaml -e "PUBLISHER_RE=$(re_escape "$(p webrich nickname | sed 's/#.*//')")" \
      -e "THEME_NAME=랩 공개 테마|컷오버 android .*"
  else
    run "$stage" rich features/theme_market.yaml
  fi
}

stage_post_links() {
  want sub:links || return 0
  ensure_env
  [[ "$("$LAB" phase)" == v2 ]] || die "post 링크는 랩이 v2 일 때"
  has rich || return 0
  "$LAB" mark "android post links $RUN_TAG" >/dev/null
  mkdir -p "$REPORTS_DIR/post/links"
  logcat_mark
  local SOFT=1 L="$S/links.sh" i=0 link host expect reject
  "$APPST" restore post-rich-walk 2>/dev/null || "$APPST" restore post-rich
  run post/links rich common/launch.yaml
  # 1) 푸시 탭: 컷오버 전 알림의 deeplink(v1 값, 랩이 컷오버 직전에 다시 읽음)와 고정 링크
  while IFS= read -r link; do
    [[ -n "$link" ]] || continue
    i=$((i + 1)); host="$(sed -E 's#^[a-z-]+://([^/?]+).*#\1#' <<<"$link")"
    reject=__none__
    case "$host" in
      notifications) expect="운영체제 강의실이 바뀌었습니다" ;;
      vacancy) expect="수강신청 사이트" ;;
      bookmarks) expect="인공지능 개론" ;;
      diary) expect="오늘 수강한 '운영체제' 에 대한 의견을 남겨보세요\\." ;;
      # 앱의 푸시 경로는 TimetableLecture(tableId) 라 timetableId 쿼리를 쓰지 않고 홈으로 간다(앱 동작, 서버 무관).
      timetable-lecture) expect="서랍 메뉴" ;;
      # parseHomePageDeeplink 는 "friends" 와 정확히 같을 때만 친구 탭. "?openDrawer=true" 가 붙으면 홈(앱 동작).
      friends) expect="서랍 메뉴" ;;
      *) expect="서랍 메뉴" ;;
    esac
    "$L" push "push-v1-$i-$host" "$link" "$expect" "$reject" || FAILURES+=("post/links/push-v1-$i-$host")
  done < <("$LAB" notification-links rich | sort -u)
  "$L" push "push-fixed-notifications" "snutt://notifications" "운영체제 강의실이 바뀌었습니다" || FAILURES+=("post/links/push-fixed-notifications")
  "$L" push "push-fixed-friends" "snutt://friends" "친구 시간표" || FAILURES+=("post/links/push-fixed-friends")
  # 2) v2 가 보내는 푸시(빈자리, 일기장, 친구 요청). 랩이 v2 빈으로 만들고 캡처한다. 캡처된 url_scheme 을 그대로 탭.
  local before; before="$("$LAB" pushes rich v2 | wc -l)"
  "$LAB" trigger vacancy "persona=rich" >/dev/null || FAILURES+=("post/links/trigger-vacancy")
  "$LAB" trigger diary >/dev/null || FAILURES+=("post/links/trigger-diary")
  # v2 가 만드는 딥링크 모양(수강편람 동기화의 강의 변경·관심강좌 알림, 일기장 배치). 일기장 배치는 오늘 수업이 있는 대표 시간표만
  # 표본으로 고르므로 rich 에게 오지 않을 수 있어 랩 /trigger/deeplink 로 같은 딥링크를 rich 에게 보낸다.
  local kind
  for kind in timetable-lecture bookmarks diary; do
    "$LAB" trigger deeplink "persona=rich" "kind=$kind" > "$REPORTS_DIR/post/links/trigger-$kind.json" || FAILURES+=("post/links/trigger-deeplink-$kind")
  done
  sleep 3
  local j=0
  while IFS= read -r push; do
    [[ -n "$push" ]] || continue
    link="$(jq -r '.urlScheme // .data.url_scheme // empty' <<<"$push")"
    [[ -n "$link" ]] || continue
    j=$((j + 1)); host="$(sed -E 's#^[a-z-]+://([^/?]+).*#\1#' <<<"$link")"
    case "$host" in
      vacancy) expect="수강신청 사이트" ;;
      diary) expect="오늘 수강한 .* 에 대한 의견을 남겨보세요\\." ;;
      bookmarks) expect="관심강좌" ;;
      # 푸시 경로는 TimetableLecture(tableId) 라 timetableId 를 쓰지 않고 홈으로 간다(앱 동작)
      *) expect="서랍 메뉴" ;;
    esac
    printf '%s\n' "$push" > "$REPORTS_DIR/post/links/push-v2-$j.json"
    "$L" push "push-v2-$j-$host" "$link" "$expect" || FAILURES+=("post/links/push-v2-$j-$host")
  done < <("$LAB" pushes rich v2 | tail -n +"$((before + 1))")
  (( j > 0 )) || { log "v2 푸시가 캡처되지 않았다"; FAILURES+=("post/links/no-v2-push"); }
  logcat_save post/links
  "$S/check-traffic.sh" v2 post-links || FAILURES+=("traffic/post-links")
}

stage_post_fresh() {
  # 선택 실행: 고른 플로가 든 묶음(kakao 초대 링크, unverified 재설정 메일, 새 가입 사용자, rich 찾기·재설정)만 돈다
  only_fresh_kakao || only_fresh_unverified || only_fresh_newbie || only_fresh_rich || return 0
  ensure_env
  [[ "$("$LAB" phase)" == v2 ]] || die "post 새 흐름은 랩이 v2 일 때"
  "$LAB" mark "android post fresh $RUN_TAG" >/dev/null
  logcat_mark
  local SOFT=1 tag="$RUN_TAG" st=post/fresh
  # kakao(소셜 전용): rich 가 v1 에서 발급한 카카오 초대 링크를 연다 → rich 와 친구가 된다.
  # (newbie 는 같은 랩의 웹 E2E 가 post 에서 탈퇴시키므로 건드리지 않는다.)
  if has rich && [[ " ${SOCIAL[*]-} " == *" kakao "* ]] && only_fresh_kakao; then
    local token
    "$APPST" restore post-kakao
    run "$st" kakao common/launch.yaml
    token="$("$LAB" friend-token rich || true)"
    if [[ -n "$token" ]]; then
      LINKS_STAGE=post/fresh "$S/links.sh" kakao "kakao-v1-token" "$token" "친구 시간표|.*친구가 되었습니다.*" || FAILURES+=("$st/kakao-link")
      # rich 는 기능 워크 끝에서 닉네임을 E2E<tag> 로 바꿨다(account_nickname). 랩 /status 는 v1 시절 닉네임이다.
      run "$st" kakao features/friends_view.yaml -e "FRIEND_NICK_RE=E2E$tag#[0-9]+"
    else
      FAILURES+=("$st/kakao-link(no v1 token)")
    fi
  fi
  # 미인증 이메일로 비밀번호 재설정 메일: v1 기준선(pre)과 같아야 한다
  if has unverified && only_fresh_unverified; then
    "$APPST" restore post-unverified
    reset_mail_probe "$st"
    # 메일이 왔는지와 앱이 코드 입력 화면으로 넘어갔는지를 v1 기준선과 비교한다(v1: 404 16388 로 막아 오류, 메일 없음).
    local pre_line post_line
    pre_line="$(awk -F'\t' '$1=="pre"{print $2"/"$3}' "$REPORTS_DIR/reset-unverified-email.tsv" 2>/dev/null | tail -1)"
    post_line="$(awk -F'\t' -v s="$st" '$1==s{print $2"/"$3}' "$REPORTS_DIR/reset-unverified-email.tsv" | tail -1)"
    [[ -z "$pre_line" || "$pre_line" == "$post_line" ]] || FAILURES+=("$st/unverified/reset-mail-unverified-email(v1 mail/app=$pre_line v2=$post_line)")
  fi
  # 새 가입 → 이메일 인증(랩 메일 코드) → 홈. 새 사용자의 새 휴대폰이라 앱 데이터를 지우고 시작한다.
  # (결과 디렉터리 이름은 newbie 지만 새로 만든 계정이다.)
  local nid="e2e${tag}new" npw="E2e${tag}pw4" npw2="E2e${tag}pw5" U=(-e "USER_ID=e2e${tag}new") code
  if only_fresh_newbie; then
    adbs shell pm clear "$APP_ID" >/dev/null; "$S/emu.sh" locale; grant_notifications
    run "$st" newbie common/launch.yaml
    run "$st" newbie features/signup.yaml -e "NEW_ID=$nid" -e "NEW_PW=$npw" -e "NEW_EMAIL_LOCAL=$nid"
    run "$st" newbie features/signup_verify_start.yaml
    sleep 3
    code="$("$LAB" mail-code "$nid@snu.ac.kr" 8 || true)"; [[ -n "$code" ]] || code="$("$LAB" mail-code "$nid@snu.ac.kr" || true)"
    if [[ -n "$code" ]]; then run "$st" newbie features/signup_verify_code.yaml -e "CODE=$code"
    else FAILURES+=("$st/signup-mail-code-missing"); fi
    # 새 사용자: 비밀번호 변경 → 콜드 스타트 유지 → 로그아웃 → 새 비밀번호 로그인 → 탈퇴 → 탈퇴 계정 로그인 거부
    run "$st" newbie features/change_password.yaml "${U[@]}" -e "USER_PW=$npw" -e "NEW_PW=$npw2"
    run "$st" newbie common/launch.yaml
    run "$st" newbie common/assert_home.yaml
    run "$st" newbie common/logout.yaml
    run "$st" newbie common/login_local.yaml "${U[@]}" -e "USER_PW=$npw2"
    run "$st" newbie features/delete_account.yaml
    run "$st" newbie common/login_local_expect_fail.yaml "${U[@]}" -e "USER_PW=$npw2"
  fi
  # rich: 로그아웃 → 아이디 찾기(메일에 아이디) → 비밀번호 재설정(메일 코드) → 새 비밀번호로 로그인
  if has rich && only_fresh_rich; then
    local email id pw3
    email="$(p rich email)"; id="$(p rich localId)"; pw3="E2e${tag}pw3"
    "$APPST" restore post-rich-walk 2>/dev/null || "$APPST" restore post-rich
    run "$st" rich common/launch.yaml
    run "$st" rich common/logout.yaml
    run "$st" rich common/login_local.yaml
    run "$st" rich common/logout.yaml
    run "$st" rich features/find_id.yaml
    sleep 3
    "$LAB" mail-contains "$email" "$id" || FAILURES+=("$st/find-id-mail-missing")
    run "$st" rich features/reset_password_request.yaml
    sleep 3
    code="$("$LAB" mail-code "$email" 8 || true)"
    if [[ -n "$code" ]]; then
      run "$st" rich features/reset_password_complete.yaml -e "CODE=$code" -e "NEW_PW=$pw3"
      run "$st" rich common/launch.yaml
      run "$st" rich common/login_local.yaml -e "USER_PW=$pw3"
    else FAILURES+=("$st/reset-mail-code-missing"); fi
  fi
  logcat_save "$st"
  want sub:fresh || return 0
  "$S/check-traffic.sh" v2 post-fresh || FAILURES+=("traffic/post-fresh")
}
