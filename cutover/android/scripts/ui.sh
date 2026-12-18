#!/usr/bin/env bash
# 화면의 요소 위치를 읽는다(contentDescription 이 없는 행 버튼을 누르기 위해).
# 사용법: ui.sh center <정규식>   글자(또는 contentDescription)가 정규식과 통째로 맞는 첫 요소의 중심 "x,y"(px)
#         ui.sh row-y <정규식>    같은 요소의 중심 y 만
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
mode="${1:?center|row-y}"; re="${2:?regex}"
# 화면 구조를 읽는다. Maestro 드라이버가 죽거나 뜨지 못해 읽지 못하면(20261216-205437 에서 서랍을 연 직후 죽어
# '행을 찾지 못함'으로 보였다) maestro_run 과 같게 기기 쪽 드라이버를 내리고 5초, 15초, 30초 뒤 세 번까지 다시 읽는다.
# 앱 화면(열린 서랍 등)은 드라이버와 상관없이 그대로 남아 있다. 끝내 읽지 못하면 종료 코드 3.
tree=""
for wait in 0 5 15 30; do
  if (( wait )); then
    echo "maestro hierarchy 실패(드라이버 장애로 본다) → 드라이버를 내리고 ${wait}초 뒤 다시: $(tail -1 <<<"$err")" >&2
    adbs shell am force-stop dev.mobile.maestro.test >/dev/null 2>&1 || true
    adbs shell am force-stop dev.mobile.maestro >/dev/null 2>&1 || true
    sleep "$wait"
  fi
  errf="$(mktemp)"
  tree="$(JAVA_HOME="$JAVA_HOME_ANDROID" MAESTRO_CLI_NO_ANALYTICS=1 MAESTRO_DISABLE_UPDATE_CHECK=true \
    maestro --device "$SERIAL" hierarchy --compact 2>"$errf" < /dev/null)" && grep -q 'bounds=' <<<"$tree" && { rm -f "$errf"; break; }
  err="$(cat "$errf")"; rm -f "$errf"; tree=""
done
[[ -n "$tree" ]] || { echo "maestro hierarchy 를 끝내 읽지 못했다(드라이버 장애): $(tail -1 <<<"$err")" >&2; exit 3; }
printf '%s\n' "$tree" \
  | RE="$re" MODE="$mode" python3 -I -c '
import os, re, sys
pat = re.compile(os.environ["RE"])
for line in sys.stdin:
    t = re.search(r"(?:^|[\";] ?)(?:text|accessibilityText)=([^;\"]*)", line)
    b = re.search(r"bounds=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", line)
    if not (t and b): continue
    if pat.fullmatch(t.group(1).strip()):
        x1, y1, x2, y2 = map(int, b.groups())
        cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
        print(f"{cx},{cy}" if os.environ["MODE"] == "center" else cy)
        sys.exit(0)
sys.exit("not found: " + os.environ["RE"])
'
