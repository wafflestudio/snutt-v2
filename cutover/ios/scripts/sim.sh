#!/usr/bin/env bash
# 페르소나별 시뮬레이터 관리. 앱은 처음 한 번만 설치하고 단계 사이에 지우거나 다시 설치하지 않는다.
#
# 사용법:
#   sim.sh ensure <persona>     시뮬레이터가 없으면 만들고 UDID 를 출력(상태 파일에 기록)
#   sim.sh prepare <persona>    부팅, 언어/지역 고정, 테스트 CA 설치, 상태 바 고정
#   sim.sh install <persona>    앱 설치(이미 설치했으면 아무것도 하지 않는다)
#   sim.sh boot <persona>       부팅하고 상태 바 고정
#   sim.sh shutdown <persona>   종료(데이터는 남는다)
#   sim.sh udid <persona>
#   sim.sh app-pid <persona>    앱 프로세스 pid(없으면 빈 값). launchd 의 UIKitApplication:<bundle id> 항목
#   sim.sh app-launch <persona> 앱을 앞으로. 이미 떠 있으면 그 프로세스를 그대로 앞으로 가져온다(재개)
#   sim.sh app-stop <persona>   앱 프로세스를 끝낸다(다음 app-launch 가 콜드 스타트)
#   sim.sh screenshot <persona> <file.png>
#   sim.sh shutdown-all         이 스크립트가 만든 시뮬레이터(snutt-cutover-*)를 모두 끈다(run-all.sh 정리)
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require_macos
require xcrun jq

APP_ID="${PRODUCT_BUNDLE_IDENTIFIER:-com.wafflestudio.snutt}"
APP_PATH="${APP_PATH:-$IOS_BUILD_DIR/SNUTT.app}"

sim_name() { echo "snutt-cutover-$1"; }
key() { echo "SIM_${1//-/_}"; }

udid_of() {
  local u; u="$(state_get "$(key "$1")")"
  [[ -n "$u" ]] || die "$1 시뮬레이터가 없다 (sim.sh ensure $1)"
  echo "$u"
}

boot() {
  local udid="$1"
  xcrun simctl boot "$udid" 2>/dev/null || true
  xcrun simctl bootstatus "$udid" -b >/dev/null
  # 스크린샷 비교를 위해 상태 바를 고정한다. 비교 스크립트는 상태 바 영역도 가린다.
  xcrun simctl status_bar "$udid" override --time "9:41" --dataNetwork wifi --wifiMode active \
    --wifiBars 3 --cellularMode active --cellularBars 4 --batteryState charged --batteryLevel 100 || true
}

cmd="${1:-}"; persona="${2:-}"
case "$cmd" in
  ensure)
    [[ -n "$persona" ]] || die "persona?"
    u="$(state_get "$(key "$persona")")"
    if [[ -z "$u" ]] || ! xcrun simctl list devices | grep -q "$u"; then
      # 이 실행의 상태 파일에 없는 같은 이름의 시뮬레이터는 앞 실행이 남긴 것이다. 앱을 처음 설치하는 상태에서 시작하려고 지운다.
      xcrun simctl list devices -j | jq -r --arg n "$(sim_name "$persona")" '.devices[][] | select(.name == $n) | .udid' \
        | while read -r old; do
            xcrun simctl shutdown "$old" >/dev/null 2>&1 || true
            xcrun simctl delete "$old" || die "앞 실행의 시뮬레이터를 지우지 못했다: $old"
            log "앞 실행의 시뮬레이터 삭제: $old"
          done
      runtime="com.apple.CoreSimulator.SimRuntime.${SIM_RUNTIME:-iOS-26-2}"
      dtype="${SIM_DEVICE_TYPE:-iPhone 16}"
      u="$(xcrun simctl create "$(sim_name "$persona")" "$dtype" "$runtime")"
      state_set "$(key "$persona")" "$u"
      log "created $(sim_name "$persona") $u ($dtype, $runtime)"
    fi
    echo "$u"
    ;;
  prepare)
    u="$(udid_of "$persona")"
    boot "$u"
    # 앱이 Base.lproj(한국어)를 쓰도록 언어와 지역을 고정한다. 플로의 선택자는 한국어 문자열 기준이다.
    xcrun simctl spawn "$u" defaults write -g AppleLanguages -array "${SIM_LANGUAGE:-ko}"
    xcrun simctl spawn "$u" defaults write -g AppleLocale -string "${SIM_LOCALE:-ko_KR}"
    # 하드웨어 키보드 연결을 끄면 소프트웨어 키보드가 떠서 return 키(pressKey Enter)가 안정적이다.
    defaults write com.apple.iphonesimulator ConnectHardwareKeyboard -bool false || true
    xcrun simctl shutdown "$u" || true
    boot "$u"
    "$IOS_E2E_DIR/scripts/tls-proxy.sh" install-ca "$u"
    ;;
  install)
    u="$(udid_of "$persona")"
    if [[ "$(state_get "INSTALLED_${persona//-/_}")" == 1 ]]; then
      log "$persona: 이미 설치됨 (재설치하지 않는다)"; exit 0
    fi
    [[ -d "$APP_PATH" ]] || die "앱이 없다: $APP_PATH (build-app.sh 먼저)"
    xcrun simctl install "$u" "$APP_PATH"
    state_set "INSTALLED_${persona//-/_}" 1
    log "$persona: installed $APP_ID"
    ;;
  boot) boot "$(udid_of "$persona")" ;;
  shutdown) xcrun simctl shutdown "$(udid_of "$persona")" || true ;;
  udid) udid_of "$persona" ;;
  app-pid)
    xcrun simctl spawn "$(udid_of "$persona")" launchctl list 2>/dev/null \
      | awk -v id="UIKitApplication:$APP_ID" 'index($3, id) == 1 && $1 ~ /^[0-9]+$/ { print $1; exit }' || true ;;
  app-launch) xcrun simctl launch "$(udid_of "$persona")" "$APP_ID" >/dev/null ;;
  app-stop) xcrun simctl terminate "$(udid_of "$persona")" "$APP_ID" >/dev/null 2>&1 || true ;;
  screenshot) xcrun simctl io "$(udid_of "$persona")" screenshot "${3:?file}" >/dev/null 2>&1 ;;
  shutdown-all)
    xcrun simctl list devices booted -j | jq -r '.devices[][] | select(.name | startswith("snutt-cutover-")) | .udid' \
      | while read -r u; do xcrun simctl shutdown "$u" || true; done ;;
  *) sed -n '2,15p' "$0"; exit 2 ;;
esac
