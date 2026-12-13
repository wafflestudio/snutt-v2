#!/usr/bin/env bash
# 지금 화면과 저장된 토큰을 기록한다(down 단계 측정용, 판정 없음).
# 사용법: observe.sh <out-dir> <label>
#   <out-dir>/<label>.png, <label>.hierarchy.txt, observations.tsv 에 한 줄:
#   label  화면(home|onboarding|splash|other)  토큰(present sha256:..|empty|missing)  앱 pid  보이는 글자 일부
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config

out="${1:?out-dir}"; label="${2:?label}"
mkdir -p "$out"
adbs exec-out screencap -p > "$out/$label.png"
JAVA_HOME="${JAVA_HOME_ANDROID:-$HOME/.jdks/graalvm-jdk-21.0.7}" maestro --device "$SERIAL" hierarchy --compact 2>/dev/null \
  | grep -v -E 'systemui|inputmethod' > "$out/$label.hierarchy.txt" || true
texts="$(grep -oE '(text|accessibilityText)=[^;"]+' "$out/$label.hierarchy.txt" | cut -d= -f2- | head -12 | paste -sd'|' -)"
if grep -q 'accessibilityText=서랍 메뉴' "$out/$label.hierarchy.txt"; then screen=home
elif grep -q 'text=SNS 계정으로 계속하기' "$out/$label.hierarchy.txt"; then screen=onboarding
elif ! grep -q "$APP_ID" "$out/$label.hierarchy.txt" && [[ -z "$texts" ]]; then screen=splash
else screen=other; fi
token="$("$AND_E2E_DIR/scripts/appstate.sh" token)"
pid="$("$AND_E2E_DIR/scripts/appstate.sh" pid)"
printf '%s\t%s\t%s\t%s\t%s\n' "$label" "$screen" "$token" "${pid:-none}" "$texts" | tee -a "$out/observations.tsv" >&2
