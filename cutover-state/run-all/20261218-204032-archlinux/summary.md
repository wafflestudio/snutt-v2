# 컷오버 E2E 실행 20261218-204032-archlinux

- 이관: total 4273ms (v1 내리기 0ms, migration 3147ms, v2 기동 1056ms), failure None
- 이관 대상: 사용자 25, 시간표 46. 해소(resolutions) 13종 12건: 같은 아이디를 쓰는 활성 계정이 여럿이라 로컬 로그인 수단을 제거 1, 범위 밖의 구 팔레트 번호를 정규화 2, 올바르지 않은 사용자 지정 색상 대신 팔레트 색상을 사용 1, 같은 학기의 대표 시간표가 여럿이라 가장 최근에 수정한 시간표만 대표로 남김 1, 같은 학기에 제목이 중복되어 번호를 붙임 1, 사용자가 없는 시간표를 제외 1, 사용자가 없는 시간표의 강의를 제외 0, 강의를 찾을 수 없는 북마크 항목을 제외 1, 하나로 합쳐진 강의를 가리키는 북마크 항목을 제외 0, 탈퇴한 사용자의 친구 관계를 제외 1, 사용자가 없는 강의평 공감을 제외 1, 강의와 강의평이 모두 없는 course를 제외 0, 같은 구 토큰을 가진 활성 계정이 여럿이라 토큰을 이관하지 않음 2
- 결과: 실패 6건

## 단계

| 클라이언트 | 단계 | 종료 코드 | 시간(초) | 비고 |
|---|---|---|---|---|
| web | pre | 0 | 79 | 통과 14, 실패 0 |
| android | pre | 0 | 651 |  |
| api | freeze | 0 | 3 |  |
| android | freeze | 0 | 224 |  |
| api | verify | 0 | 3 |  |
| api | switch | 0 | 4 |  |
| android | post-survival | 0 | 444 |  |
| api | open | 0 | 1 |  |
| web | post-survival | 1 | 22 | 통과 8, 실패 6 |

## 실패

| 클라이언트 | 단계 | 실패 |
|---|---|---|
| web | post-survival | ev-android › 기존 세션: 컷오버 전과 같은 화면이고 내 강의평·좋아요가 그대로다: Error: 'main-tags' 화면 글자가 컷오버 전과 같아야 한다 |
| web | post-survival | ev-ios › 기존 세션: 컷오버 전과 같은 화면이고 내 강의평·좋아요가 그대로다: Error: 'main-tags' 화면 글자가 컷오버 전과 같아야 한다 |
| web | post-survival | traffic › web:http://localhost:15175: v2 단계 트래픽 (post-survival): Error: 이 phase 에 이 클라이언트 트래픽이 잡혀야 한다(라벨이 맞는지) |
| web | post-survival | tm-android › 기존 세션: 내 테마가 컷오버 전과 같고(내 테마로 인식되고) 게시 상태가 남아 있다: Error: 게시한 내 테마 시트가 컷오버 전과 같아야 한다 |
| web | post-survival | tm-ios › 기존 세션: 내 테마가 컷오버 전과 같고(내 테마로 인식되고) 게시 상태가 남아 있다: Error: 게시한 내 테마 시트가 컷오버 전과 같아야 한다 |
| web | post-survival | webclient › 기존 로그인 유지 세션: 다시 로그인하지 않아도 로그인 상태이고, 컷오버 전과 같은 화면이다: Error: expect(locator).toHaveScreenshot(expected) failed |

## 자세히

- 웹: `web/<stage>/<앱>/ui/html/index.html`, `traffic/html`
- Android: `android/` (`summarize.sh` 로도 볼 수 있다), `android/traffic/<stage>.evidence.jsonl`
- iOS: `ios/` (`<stage>/<페르소나>/<순번>-<플로>-junit.xml`, `traffic/<stage>.tsv`)
- 단계 로그: `<client>-<stage>.log`

## 상태를 정하지 않은 FAIL 4건 (FAIL 4건 중)

상태(KNOWN ISSUE, 이슈 아님)는 대시보드에서 사람이 정한다(cutover-state/test-cases/). 실패 내용이 상태를 정할 때와 다르면 상태가 풀린다.

- web:tests/ev-web/ev.post-survival.spec.ts:기존 세션: 컷오버 전과 같은 화면이고 내 강의평·좋아요가 그대로다
- web:tests/theme-market/tm.post-survival.spec.ts:기존 세션: 내 테마가 컷오버 전과 같고(내 테마로 인식되고) 게시 상태가 남아 있다
- web:tests/webclient/webclient.post-survival.spec.ts:기존 로그인 유지 세션: 다시 로그인하지 않아도 로그인 상태이고, 컷오버 전과 같은 화면이다
- web:traffic:theme-market:post-survival
