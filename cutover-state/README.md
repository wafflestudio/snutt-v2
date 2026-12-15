# cutover-state

컷오버 E2E(`docs/cutover-e2e.md`)의 모든 상태가 파일로 남는 곳. 소스 코드(`cutover/`, `parity/`)와 따로 둔다.

| 위치 | 무엇 | 쓰는 것 |
|---|---|---|
| `run-all/<시각>-<머신>/` | 2단계 시험 회차(웹·Android·iOS 결과, 트래픽 판정, 이관 리포트, summary.md) | `cutover/run-all.sh`, 대시보드 "시험 실행" |
| `replay-<runId>/` | 1단계 replay 판정(findings.json, findings.md) | `./gradlew cutoverTest` |
| `explore/<시각>/` | 3단계 자유 사용 기록(result.json) | `cutover/explore/explore.sh` |
| `test-cases/<id>.json` | 사람이 정한 상태(KNOWN ISSUE, 이슈 아님), agent 가 쓴 중요도와 원인 | 대시보드, `server.mjs --note` |
| `ios/` | `run-all.sh` 없이 iOS 만 돌린 결과 | `cutover/ios/scripts/run-cutover.sh` |

git 에는 판정 기록만 올린다. 스크린샷, logcat, Maestro 디버그 출력, 랩 요청 기록 원본(`*.jsonl`)은 여기 남지만 로컬에만 있다(`.gitignore`).
운영 덤프 모드 회차는 실제 사용자 정보가 남으므로 회차 디렉터리 전체가 git 에서 빠진다.

## 공유

```sh
cutover/state.sh save        # cutover-state/ 의 바뀐 것만 커밋한다(다른 스테이징은 건드리지 않는다)
cutover/state.sh sync        # 위에 더해 pull --rebase 와 push 로 다른 사람의 회차·상태를 받고 내 것을 올린다
```

회차 이름 끝의 머신 이름(`CUTOVER_MACHINE`, 기본 hostname)으로 누가 돌렸는지 구분한다. test case 상태는 test case 마다 파일이 따로라 서로 다른 test case 를 고치면 부딪히지 않는다.
