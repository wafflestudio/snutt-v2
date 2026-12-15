#!/usr/bin/env bash
# 링크 단계. 딥링크는 `xcrun simctl openurl`, 푸시는 `xcrun simctl push` 로 보내고 도착 화면을 확인한다.
# 앱이 떠 있을 때만 연다: 4.3.3 의 SceneDelegate 는 scene(_:willConnectTo:options:) 에서
# connectionOptions.urlContexts 를 보지 않으므로 콜드 스타트 중 들어온 URL 이 처리된다는 보장이 없다.
#
# 사용법:
#   links.sh deeplinks <persona>        고정 링크 + 그 사용자의 v1 알림 deeplink + v2 모양 합성 링크 + v2 가 보낸 푸시
#   links.sh kakao <persona> <issuer>   issuer 가 v1 에서 발급한 친구 초대 토큰을 persona 가 연다
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require_macos
require xcrun jq

mode="${1:?deeplinks|kakao}"; persona="${2:?persona}"
udid="$("$IOS_E2E_DIR/scripts/sim.sh" udid "$persona")"
APP_ID="${PRODUCT_BUNDLE_IDENTIFIER:-com.wafflestudio.snutt}"
SCHEME="${URL_SCHEME:-snutt}"
KAKAO_SCHEME="kakao00000000000000000000000000000000"   # build-app.sh 의 더미 KAKAO_APP_KEY 와 같아야 한다
LAB="$IOS_E2E_DIR/scripts/lab.sh"
# 결과는 Android 처럼 post/links/<persona> 에 둔다. post-fresh 의 초대 링크는 LINKS_STAGE=post/fresh 로 post/fresh/<persona> 에 둔다.
out="$OUT_DIR/${LINKS_STAGE:-post/links}/$persona"
mkdir -p "$out"

# 실패 토스트(Timetable/Resources/Base.lproj:157-160)
TOAST_FAIL='시간표에서 삭제된 강의입니다\.|존재하지 않는 시간표입니다\.|관심강좌에서 삭제된 강의입니다\.|올바르지 않은 정보입니다\.'
SEP=$'\x1f'

# host 별 기대 화면. 근거: SNUTT/Sources/Presentation/MainContentViewModel+URLScheme.swift handleURLScheme
# 출력: EXPECT_RE<SEP>REJECT_RE<SEP>PRE_TAB
expect_for() {
  case "$1" in
    notifications)     echo "알림${SEP}${TOAST_FAIL}${SEP}" ;;            # 알림함 제목 notifications.title (Notifications Base:1)
    vacancy)           echo "검색${SEP}${TOAST_FAIL}${SEP}" ;;            # 4.3.3 은 아무것도 하지 않는다(case "vacancy": break). 살아 있고 로그인 유지만 본다
    friends)           echo "친구 목록${SEP}${TOAST_FAIL}${SEP}" ;;       # 친구 탭 + 사이드 메뉴(friend_menu_tab_active)
    timetable-lecture) echo "편집${SEP}${TOAST_FAIL}${SEP}" ;;            # 강의 상세 normal 모드의 '편집'(edit.edit Timetable Base:87)
    bookmarks)         echo "세부사항${SEP}${TOAST_FAIL}${SEP}" ;;        # 미리보기 제목 edit.detail.title (Timetable Base:80)
    diary)             echo "(?s).*의견을 남겨보세요.*${SEP}${TOAST_FAIL}${SEP}" ;;  # lecture_diary.edit.header.title (LectureDiary Base:20)
    kakaolink)         echo ".*${KAKAO_INVITER_RE:-}.*${SEP}${TOAST_FAIL}${SEP}친구" ;;
    *)                 echo "검색${SEP}${SEP}" ;;
  esac
}

host_of() { sed -E 's#^[a-zA-Z0-9+.-]+://([^/?]+).*#\1#' <<<"$1"; }

# 랩의 v2 는 prod 프로필이 아니면 DeeplinkResolver 가 snutt-dev:// 를 만든다(core/.../push/Deeplink.kt).
# 출시 앱은 URL_SCHEME 하나만 등록하므로 스킴만 바꿔서 연다. 운영 v2 는 prod 프로필이라 snutt:// 다.
normalize_scheme() {
  local url="$1"
  if [[ "$url" == snutt-dev://* && "$SCHEME" != snutt-dev ]]; then
    log "scheme rewrite: $url -> $SCHEME://${url#snutt-dev://}"
    url="$SCHEME://${url#snutt-dev://}"
  fi
  echo "$url"
}

failures=0
open_and_expect() {
  local name="$1" url="$2" host expect reject pretab
  url="$(normalize_scheme "$url")"
  host="$(host_of "$url")"
  IFS="$SEP" read -r expect reject pretab <<<"$(expect_for "$host")"
  printf '%s\t%s\n' "$name" "$url" >> "$out/links.tsv"
  log "link[$name] $url"
  maestro_run "$udid" "$out/$name" "$MAESTRO_DIR/links/foreground.yaml" -e "PRE_TAB=$pretab" \
    || { failures=$((failures + 1)); return 0; }
  xcrun simctl openurl "$udid" "$url"
  maestro_run "$udid" "$out/$name" "$MAESTRO_DIR/links/expect.yaml" -e "EXPECT_RE=$expect" -e "REJECT_RE=$reject" \
    || { log "link[$name] FAILED"; failures=$((failures + 1)); }
}

push_and_expect() {
  local name="$1" payload="$2" f url title_re host expect reject
  f="$out/$name.apns"
  jq --arg bid "$APP_ID" --arg scheme "$SCHEME" '
      . + {"Simulator Target Bundle": $bid}
      | if (.url_scheme // "" | startswith("snutt-dev://")) and $scheme != "snutt-dev"
        then .url_scheme = ($scheme + "://" + (.url_scheme | ltrimstr("snutt-dev://"))) else . end' \
    <<<"$payload" > "$f"
  url="$(jq -r '.url_scheme // empty' "$f")"
  title_re="$(re_escape "$(jq -r '.aps.alert.title // ""' "$f")")"
  host="$(host_of "${url:-none://none}")"
  IFS="$SEP" read -r expect reject _ <<<"$(expect_for "$host")"
  log "push[$name] url=$url"
  maestro_run "$udid" "$out/$name" "$MAESTRO_DIR/links/foreground.yaml" -e "PRE_TAB=" \
    || { failures=$((failures + 1)); return 0; }
  xcrun simctl push "$udid" "$APP_ID" "$f"
  sleep 1
  maestro_run "$udid" "$out/$name" "$MAESTRO_DIR/links/push_tap.yaml" \
    -e "PUSH_TITLE_RE=${title_re:-SNUTT}" -e "EXPECT_RE=$expect" -e "REJECT_RE=$reject" \
    || { log "push[$name] FAILED"; failures=$((failures + 1)); }
}

case "$mode" in
  deeplinks)
    # 1) 고정 링크. friends 는 v2 DeeplinkResolver 가 붙이는 openDrawer 쿼리를 그대로 쓴다.
    open_and_expect fixed-notifications "$SCHEME://notifications"
    open_and_expect fixed-vacancy "$SCHEME://vacancy"
    open_and_expect fixed-friends "$SCHEME://friends?openDrawer=true"

    # 2) v1 시절 알림 deeplink(이관된 알림에 그대로 남아 v1compat 이 그대로 돌려준다)
    # 루프 안의 maestro/xcrun 이 stdin 을 먹지 않게 목록을 먼저 배열로 읽는다.
    mapfile -t v1links < <("$LAB" notification-links "$persona")
    i=0
    for link in "${v1links[@]}"; do
      [[ -n "$link" ]] || continue
      i=$((i + 1)); open_and_expect "v1-$i-$(host_of "$link")" "$link"
      # 3) 같은 링크를 v2 모양으로 바꾼 합성 링크: bookmarks 의 semester 를 v2 처럼 enum 이름으로.
      #    v2 Deeplink.Bookmarks 는 semester.name(SPRING/SUMMER/AUTUMN/WINTER)을 넣는데 4.3.3 은 Int 만 받는다
      #    (MainContentViewModel+URLScheme.swift handleBookmarkScheme: Int(semesterString)). 실패가 예상되는 확인이다.
      if [[ "$(host_of "$link")" == bookmarks && "$link" =~ semester=([1-4]) ]]; then
        names=(_ SPRING SUMMER AUTUMN WINTER)
        open_and_expect "v2shape-$i-bookmarks" "${link/semester=${BASH_REMATCH[1]}/semester=${names[${BASH_REMATCH[1]}]}}"
      fi
    done

    # 4) v2 가 보내는 푸시(빈자리, 일기장). 랩이 v2 빈을 직접 불러 만든다.
    "$LAB" trigger vacancy "persona=$persona" >/dev/null || log "trigger vacancy 실패"
    "$LAB" trigger diary >/dev/null || log "trigger diary 실패"
    sleep 3
    mapfile -t payloads < <("$LAB" push-apns "$persona" v2)
    j=0
    for payload in "${payloads[@]}"; do
      [[ -n "$payload" ]] || continue
      j=$((j + 1)); push_and_expect "push-v2-$j" "$payload"
    done
    [[ "$j" -gt 0 ]] || { log "v2 푸시가 캡처되지 않았다"; failures=$((failures + 1)); }
    ;;
  kakao)
    issuer="${3:?issuer}"
    token="$("$LAB" friend-token "$issuer")"
    [[ -n "$token" ]] || die "$issuer 의 v1 친구 초대 토큰이 없다"
    # 초대 결과는 친구 목록에 발급자가 보이는 것으로만 확인한다. 앱이 acceptFriendByLink 실패를 삼킨다
    # (Friends/Sources/Presentation/FriendsViewModel.swift:59 `try? await viewModel.handleKakaoFriendRequest`).
    KAKAO_INVITER_RE="$(re_escape "$("$LAB" persona "$issuer" nickname)")"
    # 카카오톡이 여는 모양: kakao<앱키>://kakaolink?... 호스트만 보고 라우팅하므로 앱 스킴으로도 같다.
    open_and_expect "kakao-v1-token" "$KAKAO_SCHEME://kakaolink?type=add-friend-kakao&requestToken=$token"
    ;;
  *) sed -n '2,9p' "$0"; exit 2 ;;
esac

(( failures == 0 )) || die "링크/푸시 실패 $failures 건 ($out)"
log "links ok ($mode/$persona)"
