#!/usr/bin/env bash
# 같은 이름의 스크린샷 두 묶음을 비교한다(보통 pre 와 post, 또는 pre 와 down).
# 상태 바는 sim.sh 가 고정하지만 그래도 위쪽 STATUS_BAR_PX 만큼 가린다.
# 사용법: compare-screenshots.sh <기준 디렉터리> <대상 디렉터리> [결과 디렉터리]
# 환경 변수:
#   STATUS_BAR_PX   가릴 상단 높이(px). 기본 180 (3x 기기의 상태 바 + 여유)
#   FUZZ            픽셀 같음 판정 허용 오차. 기본 3%
#   MAX_DIFF_RATIO  다른 픽셀 비율 상한. 기본 0.003
#   SOFT_SHOTS      공백 구분 이름 목록. 달라도 경고만 한다(예: 새 알림이 생길 수 있는 화면)
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require magick

base="${1:?기준 디렉터리}"; target="${2:?대상 디렉터리}"; res="${3:-$target/diff}"
STATUS_BAR_PX="${STATUS_BAR_PX:-180}"
FUZZ="${FUZZ:-3%}"
MAX_DIFF_RATIO="${MAX_DIFF_RATIO:-0.003}"
mkdir -p "$res"

fail=0; compared=0
shopt -s nullglob
# 대상 쪽에 있는 스크린샷만 비교한다(down 단계는 시간표 하나만 찍는다).
for b in "$target"/*.png; do
  name="$(basename "$b")"; a="$base/$name"
  if [[ ! -f "$a" ]]; then log "missing in base: $name"; fail=$((fail + 1)); continue; fi
  # 같은 크기로 맞추고 상태 바 영역을 검게 칠한다.
  magick "$a" -fill black -draw "rectangle 0,0 100000,$STATUS_BAR_PX" "$res/a-$name"
  magick "$b" -fill black -draw "rectangle 0,0 100000,$STATUS_BAR_PX" "$res/b-$name"
  read -r w h <<<"$(magick identify -format '%w %h' "$res/a-$name")"
  ae="$(magick compare -metric AE -fuzz "$FUZZ" "$res/a-$name" "$res/b-$name" "$res/diff-$name" 2>&1 >/dev/null | awk '{print $1}')" || true
  ratio="$(awk -v ae="$ae" -v w="$w" -v h="$h" 'BEGIN{ if (ae ~ /^[0-9.e+]+$/) printf "%.5f", ae/(w*h); else print "1" }')"
  compared=$((compared + 1))
  if awk -v r="$ratio" -v m="$MAX_DIFF_RATIO" 'BEGIN{exit !(r > m)}'; then
    if [[ " ${SOFT_SHOTS:-} " == *" ${name%.png} "* ]]; then
      log "SOFT DIFF $name ratio=$ratio (diff: $res/diff-$name)"
    else
      log "DIFF $name ratio=$ratio (diff: $res/diff-$name)"; fail=$((fail + 1))
    fi
  else
    log "same $name ratio=$ratio"
    rm -f "$res/a-$name" "$res/b-$name" "$res/diff-$name"
  fi
done
(( compared > 0 )) || die "비교할 스크린샷이 없다: $target"
(( fail == 0 )) || die "스크린샷 불일치 $fail 건 ($res)"
log "screenshots match ($compared)"
