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
  if [[ -f "$f" ]]; then
    while IFS= read -r line || [[ -n "$line" ]]; do
      [[ "$line" =~ ^[[:space:]]*(#|$) ]] && continue
      local key="${line%%=*}" val="${line#*=}"
      val="${val%\"}"; val="${val#\"}"
      if [[ -z "${!key+x}" ]]; then export "$key=$val"; fi
    done < "$f"
  fi
  : "${OUT_DIR:=$IOS_E2E_DIR/out}"
  case "$OUT_DIR" in /*) ;; *) OUT_DIR="$REPO_ROOT/${OUT_DIR#./}" ;; esac
  export OUT_DIR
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
maestro_run() {
  local udid="$1" outdir="$2" flow="$3"; shift 3
  mkdir -p "$outdir"
  local app_id; app_id="${PRODUCT_BUNDLE_IDENTIFIER:-com.wafflestudio.snutt}"
  log "maestro: $(basename "$flow") on $udid -> $outdir"
  (
    cd "$outdir"
    maestro test --device "$udid" \
      --format junit --output "$outdir/$(basename "$flow" .yaml)-junit.xml" \
      --debug-output "$outdir/debug" \
      -e APP_ID="$app_id" \
      -e URL_SCHEME="${URL_SCHEME:-snutt}" \
      -e RUN_TAG="$(state_get RUN_TAG)" \
      "$@" \
      "$flow" < /dev/null
  )
}

# Maestro 텍스트 선택자는 정규식이다. 랩에서 받은 문자열(시간표 제목, 닉네임 등)을 그대로 넣을 수 있게 이스케이프한다.
re_escape() {
  printf '%s' "$1" | sed -e 's/[][\.^$|?*+(){}]/\\&/g'
}
