#!/usr/bin/env bash
# 공통 함수. 다른 스크립트가 source 한다.
# macOS 전용(xcrun, simctl). 이 파일은 리눅스에서 작성됐고 맥에서 실행해 본 적이 없다.

set -euo pipefail

# macOS 기본 /bin/bash 는 3.2 라 mapfile 등이 없다. Homebrew bash(>=4)를 PATH 앞에 둔다(brew install bash).
if (( BASH_VERSINFO[0] < 4 )); then
  echo "bash 4 이상이 필요하다(현재 $BASH_VERSION). brew install bash" >&2
  exit 1
fi

IOS_E2E_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_ROOT="$(cd "$IOS_E2E_DIR/../.." && pwd)"
MAESTRO_DIR="$IOS_E2E_DIR/maestro"

# config.env 가 있으면 읽는다. 이미 설정된 환경 변수가 우선한다.
load_config() {
  local f="${IOS_E2E_CONFIG:-$IOS_E2E_DIR/config.env}"
  # config.env 가 없으면 예시 값(기본값)으로 돈다. 비밀값이 없어 그대로 쓸 수 있다.
  [[ -f "$f" ]] || f="$IOS_E2E_DIR/config.example.env"
  if [[ -f "$f" ]]; then
    while IFS= read -r line || [[ -n "$line" ]]; do
      [[ "$line" =~ ^[[:space:]]*(#|$) ]] && continue
      local key="${line%%=*}" val="${line#*=}"
      val="${val%\"}"; val="${val#\"}"
      if [[ -z "${!key+x}" ]]; then export "$key=$val"; fi
    done < "$f"
  fi
  : "${OUT_DIR:=$REPO_ROOT/cutover-state/ios}"
  case "$OUT_DIR" in /*) ;; *) OUT_DIR="$REPO_ROOT/${OUT_DIR#./}" ;; esac
  export OUT_DIR
  # 빌드(SNUTT.app)와 테스트 CA 는 실행 결과(OUT_DIR)와 따로 둘 수 있다. run-all.sh 는 실행마다 OUT_DIR 을 새로 잡고 이것은 재사용한다.
  : "${IOS_BUILD_DIR:=$OUT_DIR/build}"
  case "$IOS_BUILD_DIR" in /*) ;; *) IOS_BUILD_DIR="$REPO_ROOT/${IOS_BUILD_DIR#./}" ;; esac
  export IOS_BUILD_DIR
  mkdir -p "$OUT_DIR"
}

log() { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" >&2; }
die() { log "ERROR: $*"; exit 1; }

require() {
  for c in "$@"; do command -v "$c" >/dev/null 2>&1 || die "필요한 명령이 없다: $c"; done
}

require_macos() {
  [[ "$(uname -s)" == "Darwin" ]] || die "macOS 에서만 실행할 수 있다"
}

# 실행 상태(run tag, 시뮬레이터 UDID 등)를 단계 사이에 넘기는 파일.
STATE_FILE() { echo "$OUT_DIR/state.env"; }

state_get() {
  local key="$1" f; f="$(STATE_FILE)"
  [[ -f "$f" ]] || return 0
  grep -E "^${key}=" "$f" | tail -1 | cut -d= -f2-
}

state_set() {
  local key="$1" val="$2" f; f="$(STATE_FILE)"
  touch "$f"
  grep -v -E "^${key}=" "$f" > "$f.tmp" || true
  printf '%s=%s\n' "$key" "$val" >> "$f.tmp"
  mv "$f.tmp" "$f"
}

# maestro 실행. 인자: <udid> <out-subdir> <flow.yaml> [-e K=V ...]
# 스크린샷은 작업 디렉터리에 떨어지므로 out-subdir 로 cd 한 뒤 실행한다.
# 같은 디렉터리에서 같은 플로를 여러 번 돌려도 결과가 덮이지 않게 실행 순번을 붙인다(<순번>-<플로>-junit.xml, debug-<순번>-<플로>).
# 대시보드(cutover/dashboard/server.mjs)가 이 이름으로 결과를 읽는다.
maestro_run() {
  local udid="$1" outdir="$2" flow="$3"; shift 3
  mkdir -p "$outdir"
  local app_id; app_id="${PRODUCT_BUNDLE_IDENTIFIER:-com.wafflestudio.snutt}"
  local name n tag rc=0
  name="$(basename "$flow" .yaml)"
  n="$(( $(cat "$OUT_DIR/.seq" 2>/dev/null || echo 0) + 1 ))"; echo "$n" > "$OUT_DIR/.seq"
  tag="$(printf '%03d' "$n")-$name"
  log "maestro: $name on $udid -> ${outdir#$OUT_DIR/} ($tag)"
  (
    cd "$outdir"
    MAESTRO_CLI_NO_ANALYTICS=1 MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true \
    maestro --device "$udid" test \
      --format junit --output "$outdir/$tag-junit.xml" \
      --test-output-dir "$outdir/out-$tag" --debug-output "$outdir/debug-$tag" --flatten-debug-output \
      -e APP_ID="$app_id" \
      -e URL_SCHEME="${URL_SCHEME:-snutt}" \
      -e RUN_TAG="$(state_get RUN_TAG)" \
      "$@" \
      "$flow" < /dev/null
  ) || rc=$?
  # takeScreenshot 이 작업 디렉터리가 아니라 디버그·테스트 출력 아래에 떨어지는 Maestro 버전도 있다. 비교하기 쉽게 out-subdir 로 모은다.
  find "$outdir/debug-$tag" "$outdir/out-$tag" -path '*takeScreenshot*' -name '*.png' -exec cp {} "$outdir/" \; 2>/dev/null || true
  (( rc == 0 )) || log "  FAILED $tag"
  return $rc
}

# Maestro 텍스트 선택자는 정규식이다. 랩에서 받은 문자열(시간표 제목, 닉네임 등)을 그대로 넣을 수 있게 이스케이프한다.
re_escape() {
  printf '%s' "$1" | sed -e 's/[][\.^$|?*+(){}]/\\&/g'
}
