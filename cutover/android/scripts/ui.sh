#!/usr/bin/env bash
# 화면의 요소 위치를 읽는다(contentDescription 이 없는 행 버튼을 누르기 위해).
# 사용법: ui.sh center <정규식>   글자(또는 contentDescription)가 정규식과 통째로 맞는 첫 요소의 중심 "x,y"(px)
#         ui.sh row-y <정규식>    같은 요소의 중심 y 만
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
mode="${1:?center|row-y}"; re="${2:?regex}"
JAVA_HOME="${JAVA_HOME_ANDROID:-$HOME/.jdks/graalvm-jdk-21.0.7}" maestro --device "$SERIAL" hierarchy --compact 2>/dev/null \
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
