#!/usr/bin/env bash
# 컷오버 E2E 상태(cutover-state/)를 git 으로 저장하고 공유한다. 무엇이 올라가는지는 cutover-state/.gitignore.
#   cutover/state.sh save [메시지]   cutover-state/ 의 바뀐 것만 커밋한다. 다른 파일의 스테이징은 그대로 둔다
#   cutover/state.sh sync [메시지]   save 뒤 현재 브랜치를 pull --rebase 하고 push 한다
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
STATE=cutover-state
cd "$ROOT"

# 운영 덤프 회차(dump-personas.json 이 있거나 runner.json 의 dump 가 true)는 실제 사용자 정보가 남으므로 회차 디렉터리째 git 에서 뺀다.
# run-all.sh 가 새 덤프 회차에 .gitignore 를 두지만, 그 전에 돈 회차를 옮겨 온 경우도 여기서 막는다.
guard_dump_runs() {
  local d
  for d in "$STATE"/run-all/*/; do
    [[ -d "$d" && ! -f "$d/.gitignore" ]] || continue
    if [[ -f "$d/dump-personas.json" ]] || { [[ -f "$d/runner.json" ]] && jq -e '.dump == true' "$d/runner.json" >/dev/null 2>&1; }; then
      printf '%s\n' '# 운영 덤프 모드 회차: 실제 사용자 정보가 남으므로 git 에 올리지 않는다(cutover/run-all.sh).' '*' > "$d/.gitignore"
      echo "cutover-state: 덤프 회차라 git 에서 뺀다: $d" >&2
    fi
  done
}

save() {
  guard_dump_runs
  git add -A -- "$STATE"
  if git diff --cached --quiet -- "$STATE"; then
    echo "cutover-state: 바뀐 것 없음" >&2
    return 0
  fi
  local runs notes msg
  runs="$(git diff --cached --name-only -- "$STATE/run-all" "$STATE/explore" "$STATE"/replay-* | awk -F/ '$2 ~ /^replay-/ {print $2; next} {print $2"/"$3}' | sort -u | paste -sd' ' -)"
  notes="$(git diff --cached --name-only -- "$STATE/test-cases" | wc -l | tr -d ' ')"
  msg="${1:-test: 컷오버 E2E 상태를 남긴다(${runs:-회차 없음}, test case 상태 ${notes}개)}"
  # 경로를 주고 커밋해 cutover-state/ 밖에 스테이징된 것은 이 커밋에 섞이지 않는다.
  git commit -q -m "$msg" -- "$STATE"
  git log --oneline -1
}

case "${1:-}" in
  save) shift; save "$@" ;;
  sync)
    shift
    save "$@"
    git pull --rebase --autostash
    git push
    ;;
  *) sed -n '2,4p' "$0" >&2; exit 2 ;;
esac
