#!/usr/bin/env bash
# 지금 화면과 앱 프로세스를 기록한다(down 단계 측정용, 판정 없음. Android scripts/observe.sh 와 같은 줄 모양).
# 사용법: observe.sh <persona> <out-dir> <label>
#   <out-dir>/<label>.png, <label>.hierarchy.txt, observations.tsv 에 한 줄:
#   label  화면(home|onboarding|other)  토큰(n/a: 4.3.3 은 토큰을 키체인에 두어 밖에서 읽지 않는다)  앱 pid  보이는 글자 일부
# 화면 판정: 탭 바의 '검색'·'친구'(SNUTT Base.lproj tab.*)가 함께 있으면 home, 'SNS 계정으로 계속하기'(Auth Base:50)면 onboarding.
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require_macos

persona="${1:?persona}"; out="${2:?out-dir}"; label="${3:?label}"
S="$IOS_E2E_DIR/scripts"
mkdir -p "$out"
udid="$("$S/sim.sh" udid "$persona")"
"$S/sim.sh" screenshot "$persona" "$out/$label.png" || true
MAESTRO_CLI_NO_ANALYTICS=1 maestro --device "$udid" hierarchy 2>/dev/null > "$out/$label.hierarchy.txt" || true
texts="$(grep -oE '"(text|accessibilityText)" *: *"[^"]+"' "$out/$label.hierarchy.txt" | sed -E 's/.*: *"(.*)"/\1/' | head -12 | paste -sd'|' - || true)"
if grep -q '"검색"' "$out/$label.hierarchy.txt" && grep -q '"친구"' "$out/$label.hierarchy.txt"; then screen=home
elif grep -q 'SNS 계정으로 계속하기' "$out/$label.hierarchy.txt"; then screen=onboarding
else screen=other; fi
pid="$("$S/sim.sh" app-pid "$persona")"
printf '%s\t%s\t%s\t%s\t%s\n' "$label" "$screen" "n/a" "${pid:-none}" "$texts" | tee -a "$out/observations.tsv" >&2
