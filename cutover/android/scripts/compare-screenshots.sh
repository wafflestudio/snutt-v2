#!/usr/bin/env bash
# 같은 이름의 스크린샷 두 묶음을 비교한다(pre 와 post). 상태 바(위 STATUS_BAR_PX)는 가린다.
# 사용법: compare-screenshots.sh <기준 디렉터리> <대상 디렉터리> [결과 디렉터리]
#   STATUS_BAR_PX 기본 80 (1080x2400, 420dpi 상태 바 63px + 여유), FUZZ 기본 2%, MAX_DIFF_RATIO 기본 0.002
#   SOFT_SHOTS: 공백 구분 이름. 달라도 경고만 한다
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require magick

base="${1:?기준}"; target="${2:?대상}"; res="${3:-$target/diff}"
STATUS_BAR_PX="${STATUS_BAR_PX:-80}"; FUZZ="${FUZZ:-2%}"; MAX_DIFF_RATIO="${MAX_DIFF_RATIO:-0.002}"
mkdir -p "$res"
fail=0; compared=0
shopt -s nullglob
for b in "$target"/*.png; do
  name="$(basename "$b")"; a="$base/$name"
  [[ -f "$a" ]] || { log "기준에 없음: $name"; fail=$((fail + 1)); continue; }
  magick "$a" -fill black -draw "rectangle 0,0 100000,$STATUS_BAR_PX" "$res/a-$name"
  magick "$b" -fill black -draw "rectangle 0,0 100000,$STATUS_BAR_PX" "$res/b-$name"
  read -r w h <<<"$(magick identify -format '%w %h' "$res/a-$name")"
  ae="$(magick compare -metric AE -fuzz "$FUZZ" "$res/a-$name" "$res/b-$name" "$res/diff-$name" 2>&1 >/dev/null | awk '{print $1}')" || true
  ratio="$(awk -v ae="$ae" -v w="$w" -v h="$h" 'BEGIN{ if (ae ~ /^[0-9.e+]+$/) printf "%.5f", ae/(w*h); else print "1" }')"
  compared=$((compared + 1))
  if awk -v r="$ratio" -v m="$MAX_DIFF_RATIO" 'BEGIN{exit !(r > m)}'; then
    if [[ " ${SOFT_SHOTS:-} " == *" ${name%.png} "* ]]; then log "SOFT DIFF $name ratio=$ratio ($res/diff-$name)"
    else log "DIFF $name ratio=$ratio ($res/diff-$name)"; fail=$((fail + 1)); fi
  else
    log "same $name ratio=$ratio"; rm -f "$res/a-$name" "$res/b-$name" "$res/diff-$name"
  fi
done
(( compared > 0 )) || die "비교할 스크린샷이 없다: $target"
(( fail == 0 )) || die "스크린샷 불일치 $fail 건 ($res)"
log "screenshots match ($compared)"
