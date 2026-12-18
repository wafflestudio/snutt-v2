#!/usr/bin/env bash
# 밖에서 들어오는 링크(Android scripts/links.sh 와 같은 사용법과 결과 모양). 앱이 떠 있을 때만 연다: 4.3.3 의 SceneDelegate 는
# scene(_:willConnectTo:options:) 에서 connectionOptions.urlContexts 를 보지 않으므로 콜드 스타트 중 들어온 URL 이 처리된다는 보장이 없다.
#
# 푸시 탭: 4.3.3 은 알림을 누르면 userInfo 의 url_scheme 을 그대로 연다(SNUTT/Sources/AppDelegate+Notifications.swift:102-110
# openURLScheme → MainContentView.onOpenURL → MainContentViewModel+URLScheme.swift handleURLScheme). 그래서 push 는 그 URL 을
# `simctl openurl` 로 열어 같은 경로를 탄다(Android 가 같은 인텐트를 am start 로 보내는 것과 같다). apns 는 랩이 캡처한 페이로드를
# `simctl push` 로 실제 알림으로 보내고 배너를 누른다(url_scheme 키를 앱이 읽는지까지 본다).
#
# 사용법:
#   links.sh push <persona> <name> <url> <expect-re> [reject-re] [pre-tab]   url_scheme 을 연 뒤 도착 화면 확인
#   links.sh apns <persona> <name> <payload-json> <expect-re> [reject-re]    APNs 페이로드를 보내고 배너를 눌러 도착 화면 확인
#   links.sh kakao <persona> <name> <requestToken> <expect-re>              카카오톡 초대 링크 후 도착 화면 확인
# 결과: $OUT_DIR/${LINKS_STAGE:-post}/links/<name>/ (Maestro 출력), links.tsv 에 "<name>\t<url 앞부분>\t<pass|FAIL>"
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require_macos
require xcrun jq

mode="${1:?push|apns|kakao}"; persona="${2:?persona}"; name="${3:?name}"
udid="$("$IOS_E2E_DIR/scripts/sim.sh" udid "$persona")"
APP_ID="${PRODUCT_BUNDLE_IDENTIFIER:-com.wafflestudio.snutt}"
SCHEME="${URL_SCHEME:-snutt}"
KAKAO_SCHEME="kakao00000000000000000000000000000000"   # build-app.sh 의 더미 KAKAO_APP_KEY 와 같아야 한다
out="$OUT_DIR/${LINKS_STAGE:-post}/links"; mkdir -p "$out"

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

# 시뮬레이터의 openurl 은 URL 을 그대로 넘기므로 쿼리의 한글(courseTitle 등)은 퍼센트 인코딩해 둔다. 앱은 URLComponents.queryItems 로 푼다.
encode_url() { python3 -I -c 'import sys, urllib.parse as u; print(u.quote(sys.argv[1], safe=":/?&=%#+@,;"))' "$1"; }

foreground() {  # foreground <pre-tab>
  maestro_run "$udid" "$out/$name" "$MAESTRO_DIR/links/foreground.yaml" -e "PRE_TAB=${1:-__none__}"
}

expect() {  # expect <url-for-log> <flow> <expect-re> <reject-re> [extra -e ...]
  local url="$1" flow="$2" exp="$3" rej="${4:-__none__}" verdict=pass; shift 4
  maestro_run "$udid" "$out/$name" "$MAESTRO_DIR/links/$flow" -e "EXPECT_RE=$exp" -e "REJECT_RE=${rej:-__none__}" "$@" || verdict=FAIL
  printf '%s\t%s\t%s\n' "$name" "${url:0:120}" "$verdict" >> "$out/links.tsv"
  log "link[$name] $verdict"
  [[ "$verdict" == pass ]]
}

case "$mode" in
  push)
    url="$(encode_url "$(normalize_scheme "${4:?url}")")"
    foreground "${7:-}" || { printf '%s\t%s\t%s\n' "$name" "${url:0:120}" FAIL >> "$out/links.tsv"; exit 1; }
    xcrun simctl openurl "$udid" "$url"
    expect "$url" expect.yaml "${5:?expect}" "${6:-}" ;;
  apns)
    f="$out/$name.apns"
    jq --arg bid "$APP_ID" --arg scheme "$SCHEME" '
        . + {"Simulator Target Bundle": $bid}
        | if (.url_scheme // "" | startswith("snutt-dev://")) and $scheme != "snutt-dev"
          then .url_scheme = ($scheme + "://" + (.url_scheme | ltrimstr("snutt-dev://"))) else . end' \
      <<<"${4:?payload}" > "$f"
    url="$(jq -r '.url_scheme // empty' "$f")"
    title_re="$(re_escape "$(jq -r '.aps.alert.title // ""' "$f")")"
    foreground "" || { printf '%s\t%s\t%s\n' "$name" "${url:0:120}" FAIL >> "$out/links.tsv"; exit 1; }
    xcrun simctl push "$udid" "$APP_ID" "$f"
    sleep 1
    expect "$url" push_tap.yaml "${5:?expect}" "${6:-}" -e "PUSH_TITLE_RE=${title_re:-SNUTT}" ;;
  kakao)
    token="${4:?token}"
    # 카카오톡이 여는 모양: kakao<앱키>://kakaolink?... 앱은 호스트만 보고 라우팅한다(MainContentViewModel+URLScheme.swift:41-42,101-108).
    # 초대 수락 실패는 삼킨다(Friends FriendsViewModel.swift:59 try?). 친구 탭 뷰모델이 먼저 떠 있어야 메시지를 받으므로 친구 탭을 한 번 연다.
    foreground '친구' || { printf '%s\tkakao\tFAIL\n' "$name" >> "$out/links.tsv"; exit 1; }
    xcrun simctl openurl "$udid" "$KAKAO_SCHEME://kakaolink?type=add-friend-kakao&requestToken=$token"
    expect "kakao<key>://kakaolink?type=add-friend-kakao&requestToken=${token:0:8}…" expect.yaml "${5:?expect}" "${6:-}" ;;
  *) sed -n '2,15p' "$0"; exit 2 ;;
esac
