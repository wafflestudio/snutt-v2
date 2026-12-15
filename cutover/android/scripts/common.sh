#!/usr/bin/env bash
# 공통 함수. 다른 스크립트가 source 한다.
set -euo pipefail

AND_E2E_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MAESTRO_DIR="$AND_E2E_DIR/maestro"
BUILD_DIR="$AND_E2E_DIR/.build"

# config.env 를 읽는다. 이미 설정된 환경 변수가 우선한다.
load_config() {
  local f="${AND_E2E_CONFIG:-$AND_E2E_DIR/config.env}"
  [[ -f "$f" ]] || f="$AND_E2E_DIR/config.example.env"
  while IFS= read -r line || [[ -n "$line" ]]; do
    [[ "$line" =~ ^[[:space:]]*(#|$) ]] && continue
    local key="${line%%=*}" val="${line#*=}"
    val="${val%\"}"; val="${val#\"}"
    if [[ -z "${!key+x}" ]]; then export "$key=$val"; fi
  done < "$f"
  : "${REPORTS_DIR:=$AND_E2E_DIR/reports}"
  : "${LAB_CONTROL_URL:=http://127.0.0.1:${LAB_CONTROL_PORT:-38081}}"
  # 리눅스와 맥에서 SDK·JDK 기본 위치가 다르다. config 에 비워 두면 아래에서 고른다.
  if [[ -z "${ANDROID_SDK:-}" ]]; then
    if [[ -n "${ANDROID_HOME:-}" ]]; then ANDROID_SDK="$ANDROID_HOME"
    elif is_macos; then ANDROID_SDK="$HOME/Library/Android/sdk"
    else ANDROID_SDK="$HOME/Android/Sdk"; fi
  fi
  # Android 빌드(Gradle, keytool)와 Maestro 에 쓰는 JDK(17 이상).
  if [[ -z "${JAVA_HOME_ANDROID:-}" ]]; then
    if [[ -d "$HOME/.jdks/graalvm-jdk-21.0.7" ]]; then JAVA_HOME_ANDROID="$HOME/.jdks/graalvm-jdk-21.0.7"
    elif is_macos && /usr/libexec/java_home -v 17+ >/dev/null 2>&1; then JAVA_HOME_ANDROID="$(/usr/libexec/java_home -v 17+)"
    else JAVA_HOME_ANDROID="${JAVA_HOME:-}"; fi
  fi
  export JAVA_HOME_ANDROID
  export REPORTS_DIR LAB_CONTROL_URL ANDROID_SDK
  export ANDROID_HOME="$ANDROID_SDK" ANDROID_SDK_ROOT="$ANDROID_SDK"
  export ANDROID_AVD_HOME="$BUILD_DIR/avd"
  export PATH="$ANDROID_SDK/platform-tools:$ANDROID_SDK/emulator:$HOME/.maestro/maestro/bin:$HOME/.maestro/bin:$PATH"
  export SERIAL="emulator-${EMU_PORT:-5584}"
  export APP_ID="${APP_ID:-com.wafflestudio.snutt2.live}"
  mkdir -p "$REPORTS_DIR"
}

is_macos() { [[ "$(uname -s)" == Darwin ]]; }
# sha256sum 은 맥에 없다(shasum 은 둘 다 있다). 출력 모양은 같다: "<hash>  <file>".
sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }
# 프로세스를 새 세션(프로세스 그룹)으로 띄운다. 그룹째 끌 수 있게. 맥에는 setsid 명령이 없어 perl 로 같은 일을 한다.
detach() {
  if command -v setsid >/dev/null 2>&1; then setsid "$@"
  else perl -MPOSIX -e 'POSIX::setsid() or die "setsid: $!\n"; exec @ARGV or die "exec: $!\n"' "$@"; fi
}

log() { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" >&2; }
die() { log "ERROR: $*"; exit 1; }
require() { for c in "$@"; do command -v "$c" >/dev/null 2>&1 || die "필요한 명령이 없다: $c"; done; }

adbs() { adb -s "$SERIAL" "$@"; }

# 실행 상태(RUN_TAG, 앱 버전 등)를 단계 사이에 넘기는 파일. 리포트 디렉터리마다 하나.
state_file() { echo "$REPORTS_DIR/state.env"; }
state_get() { local f; f="$(state_file)"; [[ -f "$f" ]] || return 0; grep -E "^$1=" "$f" | tail -1 | cut -d= -f2- || true; }
state_set() {
  local f; f="$(state_file)"; touch "$f"
  { grep -v -E "^$1=" "$f" || true; printf '%s=%s\n' "$1" "$2"; } > "$f.tmp"; mv "$f.tmp" "$f"
}

# 메모리 여유(GB). 무거운 단계 전에 확인한다.
mem_avail_gb() { awk '/MemAvailable/ {printf "%d", $2/1024/1024}' /proc/meminfo; }
need_mem() {
  local want="$1" what="$2" i
  # 맥은 메모리를 압축·캐시로 쓰고 있어 "여유" 수치가 실제보다 작게 나온다. 기다리지 않는다.
  is_macos && return 0
  for i in $(seq 1 30); do
    (( $(mem_avail_gb) >= want )) && return 0
    log "메모리 여유 $(mem_avail_gb)GB < ${want}GB ($what). 20초 기다린다"; sleep 20
  done
  die "메모리 여유가 ${want}GB 가 되지 않는다($what)"
}

# pm clear 로 지운 알림 권한을 다시 준다. Maestro 밖(am start 딥링크 등)에서 앱을 먼저 열어도 권한 대화상자가 뜨지 않게.
grant_notifications() { adbs shell pm grant "$APP_ID" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true; }

# Maestro 실행. 인자: <out-subdir> <flow.yaml> [-e K=V ...]
# 스크린샷(takeScreenshot)은 작업 디렉터리에 떨어지므로 out-subdir 로 cd 해서 돈다.
maestro_run() {
  local outdir="$1" flow="$2"; shift 2
  mkdir -p "$outdir"
  local name; name="$(basename "$flow" .yaml)"
  # 같은 디렉터리에서 같은 플로를 여러 번 돌려도 결과가 덮이지 않게 실행 순번을 붙인다(스크린샷 파일 이름은 그대로).
  local n; n="$(( $(cat "$REPORTS_DIR/.seq" 2>/dev/null || echo 0) + 1 ))"; echo "$n" > "$REPORTS_DIR/.seq"
  local tag; tag="$(printf '%03d' "$n")-$name"
  log "maestro: $name -> ${outdir#$REPORTS_DIR/} ($tag)"
  local rc=0
  # 콘솔 출력도 파일로 남긴다: 드라이버가 아예 뜨지 못하면(AndroidDriverTimeoutException) junit 이 만들어지지 않아 콘솔로만 알 수 있다.
  (
    set -o pipefail
    cd "$outdir"
    JAVA_HOME="$JAVA_HOME_ANDROID" MAESTRO_CLI_NO_ANALYTICS=1 MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true MAESTRO_DISABLE_UPDATE_CHECK=true \
    maestro --device "$SERIAL" test \
      --format junit --output "$outdir/$tag-junit.xml" \
      --test-output-dir "$outdir/out-$tag" --debug-output "$outdir/debug-$tag" --flatten-debug-output \
      -e APP_ID="$APP_ID" \
      -e RUN_TAG="$(state_get RUN_TAG)" \
      "$@" "$flow" < /dev/null 2>&1 | tee "$outdir/$tag.console.log"
  ) || rc=$?
  # takeScreenshot 은 debug 출력 아래(<debug>/<flow>/takeScreenshot/)에 떨어진다. 비교하기 쉽게 out-subdir 로 복사한다.
  find "$outdir/debug-$tag" -path '*takeScreenshot/*.png' -exec cp {} "$outdir/" \; 2>/dev/null || true
  (( rc == 0 )) || log "  FAILED $tag: $(grep -o 'message="[^"]*"' "$outdir/$tag-junit.xml" 2>/dev/null | head -1)"
  # Maestro 가 에뮬레이터 쪽 드라이버를 잃거나(DeviceServerDiedException) 띄우지 못하면(AndroidDriverTimeoutException)
  # 앱과 무관하게 플로가 실패한다. 20261215-202454 에서는 이 상태가 35초쯤 이어져 뒤 플로 6개가 연달아 75ms 만에 죽었다.
  # 기기 쪽 드라이버 앱을 내리고 5초, 15초, 30초 뒤 세 번까지 다시 돈다(새 순번). 실패한 시도의 결과는 debug-<tag>,
  # <tag>.console.log, <tag>-junit.xml.device-died 에 남는다.
  local attempt="${MAESTRO_DRIVER_ATTEMPT:-0}"
  if (( rc != 0 && attempt < 3 )) && grep -qsE 'DeviceServerDiedException|AndroidDriverTimeoutException|driver did not start up in time' \
      "$outdir/$tag-junit.xml" "$outdir/$tag.console.log"; then
    local wait; wait="$(( attempt == 0 ? 5 : attempt == 1 ? 15 : 30 ))"
    log "  $tag: Maestro 드라이버 장애 → 드라이버를 내리고 ${wait}초 뒤 다시($(( attempt + 1 ))/3)"
    [[ -f "$outdir/$tag-junit.xml" ]] && mv "$outdir/$tag-junit.xml" "$outdir/$tag-junit.xml.device-died"
    adbs shell am force-stop dev.mobile.maestro.test >/dev/null 2>&1 || true
    adbs shell am force-stop dev.mobile.maestro >/dev/null 2>&1 || true
    sleep "$wait"
    MAESTRO_DRIVER_ATTEMPT=$(( attempt + 1 )) maestro_run "$outdir" "$flow" "$@"
    return $?
  fi
  return $rc
}

# Maestro 텍스트 선택자는 정규식이다. 랩에서 받은 문자열을 그대로 쓸 수 있게 이스케이프한다.
re_escape() { printf '%s' "$1" | sed -e 's/[][\.^$|?*+(){}]/\\&/g'; }
