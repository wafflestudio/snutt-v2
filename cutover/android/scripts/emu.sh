#!/usr/bin/env bash
# 테스트 전용 에뮬레이터. AVD 는 .build/avd 에 만들고(ANDROID_AVD_HOME) 사용자의 AVD 는 건드리지 않는다.
# avdmanager 없이 config.ini 를 직접 쓴다. 시스템 이미지는 android-36.1 google_apis x86_64 또는 arm64-v8a(Google Play 이미지가 아니라
# adb root 가 된다. 출시 빌드는 debuggable 이 아니라 run-as 가 안 되므로 앱 데이터 확인·보관을 root 로 한다).
# 이미지는 SDK 를 건드리지 않게 .build/sysimg 에 받아(dl.google.com, sdkmanager 없이) -sysdir 로 쓴다.
#
# 사용법:
#   emu.sh create            AVD 가 없으면 만든다
#   emu.sh boot              창 없이 띄우고 부팅 완료까지 기다린 뒤 화면 설정(애니메이션 끔, 상태 바 데모 모드)
#   emu.sh stop              끈다
#   emu.sh status            running | stopped
#   emu.sh install <apk>     설치(이미 있으면 데이터를 지우지 않고 덮어쓴다: -r)
#   emu.sh locale            앱별 언어를 EMU_LOCALE(ko-KR)로 고정(install 이 부른다)
#   emu.sh demo              상태 바 데모 모드(시계 고정, 알림 아이콘 숨김). 스크린샷 비교용
#   emu.sh wipe              AVD 를 지운다(다음 boot 는 처음부터)
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require adb emulator

AVD="${AVD_NAME:-SnuttCutoverE2E}"
AVD_DIR="$ANDROID_AVD_HOME/$AVD.avd"
# Apple Silicon 맥과 ARM 리눅스는 arm64-v8a, 그 밖에는 x86_64 이미지(호스트와 같은 아키텍처여야 하드웨어 가속이 된다).
case "${EMU_ABI:-$(uname -m)}" in
  arm64|aarch64|arm64-v8a) ABI=arm64-v8a; CPU_ARCH=arm64 ;;
  *) ABI=x86_64; CPU_ARCH=x86_64 ;;
esac
SYSIMG_ZIP_URL="https://dl.google.com/android/repository/sys-img/google_apis/$ABI-36.1_r04.zip"
SYSIMG_DIR="$BUILD_DIR/sysimg/$ABI"

running() { adb devices | grep -q "^$SERIAL[[:space:]]*device"; }

create() {
  if [[ ! -f "$SYSIMG_DIR/system.img" ]]; then
    local zip="$BUILD_DIR/sysimg/$(basename "$SYSIMG_ZIP_URL")"
    [[ -f "$zip" ]] || { log "시스템 이미지 받기: $SYSIMG_ZIP_URL"; curl -fsS -o "$zip" "$SYSIMG_ZIP_URL"; }
    # zip 안의 최상위 디렉터리가 ABI 이름이다(x86_64/, arm64-v8a/).
    (cd "$BUILD_DIR/sysimg" && unzip -q -o "$zip")
  fi
  [[ -f "$AVD_DIR/config.ini" ]] && return 0
  mkdir -p "$AVD_DIR"
  cat > "$ANDROID_AVD_HOME/$AVD.ini" <<EOF
avd.ini.encoding=UTF-8
path=$AVD_DIR
path.rel=avd/$AVD.avd
target=android-36.1
EOF
  cat > "$AVD_DIR/config.ini" <<EOF
AvdId=$AVD
avd.ini.displayname=$AVD
avd.ini.encoding=UTF-8
PlayStore.enabled=false
abi.type=$ABI
disk.dataPartition.size=4G
hw.cpu.arch=$CPU_ARCH
hw.cpu.ncore=${AVD_CORES:-4}
hw.ramSize=${AVD_RAM_MB:-2048}
vm.heapSize=256
hw.lcd.density=420
hw.lcd.height=2400
hw.lcd.width=1080
hw.keyboard=yes
hw.mainKeys=no
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.audioInput=no
hw.camera.back=none
hw.camera.front=none
hw.sdCard=no
image.sysdir.1=$SYSIMG_DIR/
tag.id=google_apis
tag.display=Google APIs
target=android-36.1
showDeviceFrame=no
EOF
  log "AVD 생성: $AVD_DIR"
}

boot() {
  create
  if running; then log "이미 떠 있다: $SERIAL"; else
    need_mem 4 "emulator"
    mkdir -p "$REPORTS_DIR"
    log "emulator 기동 ($AVD, port ${EMU_PORT:-5584}, ${AVD_RAM_MB:-2048}MB)"
    nohup emulator -avd "$AVD" -port "${EMU_PORT:-5584}" -no-window -no-audio -no-boot-anim \
      -gpu swiftshader_indirect -memory "${AVD_RAM_MB:-2048}" -no-snapshot -sysdir "$SYSIMG_DIR" \
      -timezone Asia/Seoul > "$REPORTS_DIR/emulator.log" 2>&1 &
    adb -s "$SERIAL" wait-for-device
  fi
  local i
  for i in $(seq 1 180); do
    [[ "$(adbs shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]] && break
    sleep 2
  done
  [[ "$(adbs shell getprop sys.boot_completed | tr -d '\r')" == 1 ]] || die "부팅이 끝나지 않았다"
  adbs root >/dev/null 2>&1 || true
  sleep 2; adbs wait-for-device
  [[ "$(adbs shell id -u | tr -d '\r')" == 0 ]] || die "adb root 가 안 된다(google_apis 이미지인지 확인)"
  settings
  log "부팅 완료: $SERIAL"
}

settings() {
  # 애니메이션은 기본값(1)으로 둔다. 0 이면 Compose ModalBottomSheetLayout 이 펼쳐지지 않는다(시간표 만들기 시트가 화면 밑에 걸린다).
  adbs shell settings put global window_animation_scale 1
  adbs shell settings put global transition_animation_scale 1
  adbs shell settings put global animator_duration_scale 1
  adbs shell settings put system screen_off_timeout 1800000
  adbs shell svc power stayon true
  adbs shell input keyevent KEYCODE_WAKEUP
  adbs shell wm dismiss-keyguard >/dev/null 2>&1 || true
  # Gboard 를 끈다. 앱별 언어가 ko-KR 이라 Gboard 가 한국어 자판으로 바뀌어 Maestro inputText(키 이벤트)를 한글로 조합한다
  # (labrich -> "ㅣ뮤갸초"). IME 가 없으면 키 이벤트가 Compose 텍스트 필드로 바로 가고 화면을 가리는 자판도 없다.
  # 남는 음성 입력 IME(com.google.android.tts)는 둔다. IME 가 하나도 없으면 Maestro 가 한글 입력용 자체 IME 를 켜지 못한다
  # ("Maestro IME is not active").
  adbs shell pm disable-user --user 0 com.google.android.inputmethod.latin >/dev/null 2>&1 || true
  # 웹뷰(강의평 15174, 테마 마켓 15175)와 그 빌드가 구운 API 주소(localhost:18080)를 에뮬레이터의 localhost 에서 호스트로 잇는다.
  # 앱이 시작할 때 강의평 탭 웹뷰를 미리 불러오므로 앱 실행 전에 둔다.
  local port
  for port in 15174 15175 "${WEB_BAKED_API_PORT:-18080}"; do adbs reverse "tcp:$port" "tcp:$port" >/dev/null; done
  demo
}

# 시스템 언어(en-US)는 그대로 두고 앱별 언어(API 33+, 앱이 generateLocaleConfig 로 지원)를 ko-KR 로 고정한다.
# 사용자 설정 "앱 언어"와 같은 경로다. 앱 기본 문자열(values/)이 한국어라 선택자는 한국어로 쓴다.
app_locale() {
  adbs shell cmd locale set-app-locales "$APP_ID" --user 0 --locales "${EMU_LOCALE:-ko-KR}"
}

demo() {
  adbs shell settings put global sysui_demo_allowed 1
  local b="am broadcast -a com.android.systemui.demo -e command"
  adbs shell "$b enter" >/dev/null
  adbs shell "$b clock -e hhmm 1200" >/dev/null
  adbs shell "$b battery -e level 100 -e plugged false" >/dev/null
  adbs shell "$b network -e wifi show -e level 4 -e mobile hide" >/dev/null
  adbs shell "$b notifications -e visible false" >/dev/null
}

case "${1:-}" in
  create) create ;;
  boot) boot ;;
  stop) running && adbs emu kill >/dev/null 2>&1 || true; sleep 3; log "emulator stopped" ;;
  status) running && echo running || echo stopped ;;
  install)
    apk="${2:?apk}"
    adbs install -r -t "$apk" >/dev/null
    app_locale
    log "설치: $(basename "$apk") ($(adbs shell dumpsys package "$APP_ID" | sed -n 's/^ *versionName=//p' | head -1 | tr -d '\r'))"
    ;;
  demo) demo ;;
  locale) app_locale ;;
  wipe) running && die "끄고 지운다"; rm -rf "$AVD_DIR" "$ANDROID_AVD_HOME/$AVD.ini"; log "AVD 삭제" ;;
  *) sed -n '2,15p' "$0"; exit 2 ;;
esac
