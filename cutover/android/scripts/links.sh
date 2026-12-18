#!/usr/bin/env bash
# 밖에서 들어오는 링크. 앱 매니페스트에 snutt:// VIEW 인텐트 필터는 없고(카카오 초대 kakao<키>://kakaolink 만 있다),
# 푸시는 SNUTTFirebaseMessagingService 가 RootActivity 를 FLAG_ACTIVITY_NEW_TASK|CLEAR_TASK 와 extra url_scheme 로 연다
# (RootActivity.parseDeeplinkExtra 가 그 값을 intent.data 로 옮기고 Navigation 이 딥링크로 처리한다).
# 그래서 푸시 탭은 같은 인텐트를 am start 로 보내 흉내 낸다. 실제 FCM 수신은 하지 않는다(랩이 FCM 대신 캡처한다).
#
# 사용법:
#   links.sh push <name> <url> <expect-re> [reject-re]   푸시 탭 흉내 후 도착 화면 확인
#   links.sh kakao <name> <requestToken> <expect-re>     카카오톡 초대 링크(VIEW 인텐트) 후 도착 화면 확인
#   links.sh kakao-scheme                                설치한 APK 의 카카오 스킴(kakao<네이티브 앱 키>). 값은 로그에 남기지 않는다
# 결과: $REPORTS_DIR/post/links/<name>/ (Maestro 출력, arrived.png), links.tsv 에 "<name>\t<url 앞부분>\t<pass|FAIL>"
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config

ACTIVITY="$APP_ID/com.wafflestudio.snutt2.RootActivity"
out="$REPORTS_DIR/${LINKS_STAGE:-post}/links"; mkdir -p "$out"

kakao_scheme() {
  local apk="$BUILD_DIR/apk/snutt-$(state_get APP_VERSION).apk"
  "$ANDROID_SDK/build-tools/36.1.0/aapt2" dump resources "$apk" 2>/dev/null \
    | grep -A1 'string/kakao_native_app_key_kakao$' | sed -n 's/.*"\(kakao[^"]*\)".*/\1/p' | head -1
}

expect() {  # expect <name> <url-for-log> <expect-re> <reject-re>
  local name="$1" url="$2" exp="$3" rej="${4:-__none__}" verdict=pass
  maestro_run "$out/$name" "$MAESTRO_DIR/links/expect.yaml" -e "EXPECT_RE=$exp" -e "REJECT_RE=$rej" || verdict=FAIL
  printf '%s\t%s\t%s\n' "$name" "${url:0:120}" "$verdict" >> "$out/links.tsv"
  log "link[$name] $verdict"
  [[ "$verdict" == pass ]]
}

case "${1:-}" in
  push)
    name="${2:?name}"; url="${3:?url}"
    adbs shell am start -n "$ACTIVITY" -f 0x10008000 --es url_scheme "'$url'" >/dev/null </dev/null
    expect "$name" "$url" "${4:?expect}" "${5:-}" ;;
  kakao)
    name="${2:?name}"; token="${3:?token}"; scheme="$(kakao_scheme)"
    [[ -n "$scheme" ]] || die "APK 에서 카카오 스킴을 읽지 못했다"
    adbs shell am start -a android.intent.action.VIEW -d "'$scheme://kakaolink?type=add-friend-kakao&requestToken=$token'" >/dev/null </dev/null
    expect "$name" "kakao<key>://kakaolink?type=add-friend-kakao&requestToken=${token:0:8}…" "${4:?expect}" "${5:-}" ;;
  kakao-scheme) [[ -n "$(kakao_scheme)" ]] && echo "ok (kakao…)" ;;
  *) sed -n '2,13p' "$0"; exit 2 ;;
esac
