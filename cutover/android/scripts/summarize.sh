#!/usr/bin/env bash
# 실행 하나의 결과를 한 화면으로 모은다(판정은 하지 않는다). 사용법: summarize.sh <reports 디렉터리>
set -euo pipefail
d="${1:?reports 디렉터리}"
echo "# $(basename "$d")"
[[ -f "$d/state.env" ]] && grep -E '^(RUN_TAG|APP_VERSION|APK_SHA256|RUN_START_MARK)=' "$d/state.env" | sed 's/^/- /'
[[ -f "$d/migration-report.json" ]] && echo "- migration: $(jq -c '{totalMs, migrationMs, v2StartMs, failure}' "$d/migration-report.json")"
echo; echo "## 실패(failures.txt)"; cat "$d/failures.txt" 2>/dev/null || echo "(없음)"
echo; echo "## v1 기준선에서도 실패한 앱 동작(app-findings.txt)"; cat "$d/app-findings.txt" 2>/dev/null || echo "(없음)"
echo; echo "## down 관찰(label, 화면, 토큰, pid)"
for m in "$d"/down/*/observations.tsv; do echo "### $(basename "$(dirname "$m")")"; cut -f1-4 "$m"; done
echo; echo "## 링크"; cat "$d"/post/links/links.tsv "$d"/post/fresh/links/links.tsv 2>/dev/null || true
echo; echo "## 알림함 탭(baseline=v1, check=v2)"; cat "$d/notif-taps.tsv" 2>/dev/null || true
echo; echo "## 미인증 이메일 비밀번호 재설정 메일(stage, 메일, 앱 화면)"; cat "$d/reset-unverified-email.tsv" 2>/dev/null || true
echo; echo "## 트래픽(kind, what, count)"
for t in "$d"/traffic/*.tsv; do echo "### $(basename "$t" .tsv)"; cut -c1-200 "$t"; done
echo; echo "## 건너뜀"; cat "$d/skipped.txt" 2>/dev/null || echo "(없음)"
