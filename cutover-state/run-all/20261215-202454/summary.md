# 컷오버 E2E 실행 20261215-202454

- 이관: total 3357ms (v1 내리기 540ms, migration 808ms, v2 기동 1909ms), failure None
- 이관 대상: 사용자 25, 시간표 44. 해소(resolutions) 13종 11건: 같은 아이디를 쓰는 활성 계정이 여럿이라 로컬 로그인 수단을 제거 1, 범위 밖의 구 팔레트 번호를 정규화 1, 올바르지 않은 사용자 지정 색상 대신 팔레트 색상을 사용 1, 같은 학기의 대표 시간표가 여럿이라 가장 최근에 수정한 시간표만 대표로 남김 1, 같은 학기에 제목이 중복되어 번호를 붙임 1, 사용자가 없는 시간표를 제외 1, 사용자가 없는 시간표의 강의를 제외 0, 강의를 찾을 수 없는 북마크 항목을 제외 1, 하나로 합쳐진 강의를 가리키는 북마크 항목을 제외 0, 탈퇴한 사용자의 친구 관계를 제외 1, 사용자가 없는 강의평 공감을 제외 1, 강의와 강의평이 모두 없는 course를 제외 0, 같은 구 토큰을 가진 활성 계정이 여럿이라 토큰을 이관하지 않음 2
- 결과: 실패 15건

## 단계

| 클라이언트 | 단계 | 종료 코드 | 시간(초) | 비고 |
|---|---|---|---|---|
| android | pre | 0 | 904 |  |
| android | down | 0 | 418 |  |
| android | post | 1 | 3067 |  |

## 실패

| 클라이언트 | 단계 | 실패 |
|---|---|---|
| android | traffic post-fresh | 404/405 POST /v1/auth/password/reset/email/send -> 404 errcode=16388 1 |
| android | post | post/features/rich/open_drawer_fresh |
| android | post | post/features/rich/row-not-found:E2E표r757R |
| android | post | post/features/rich/open_drawer_fresh |
| android | post | post/features/rich/row-not-found:E2E표r757R \(1\) |
| android | post | post/features/rich/open_drawer_fresh |
| android | post | post/features/rich/row-not-found:E2E표r757R |
| android | post | post/features/rich/timetable_create |
| android | post | post/features/rich/open_drawer_fresh |
| android | post | post/features/rich/row-not-found:E2E새표r757 |
| android | post | post/features/rich/open_drawer_fresh |
| android | post | post/features/rich/row-not-found:가을 메인 |
| android | post | post/features/rich/reminders |
| android | post | post/features/rich/settings_pages |
| android | traffic | traffic/post-fresh |

## 자세히

- 웹: `web/<stage>/<앱>/ui/html/index.html`, `traffic/html`
- Android: `android/` (`summarize.sh` 로도 볼 수 있다), `android/traffic/<stage>.evidence.jsonl`
- iOS: `ios/` (`<stage>/<페르소나>/<순번>-<플로>-junit.xml`, `traffic/<stage>.tsv`)
- 단계 로그: `<client>-<stage>.log`

## 상태를 정하지 않은 FAIL 9건 (FAIL 9건 중)

상태(KNOWN ISSUE, 이슈 아님)는 대시보드에서 사람이 정한다(cutover/dashboard/test-cases.json). 실패 내용이 상태를 정할 때와 다르면 상태가 풀린다.

- android:post:open_drawer_fresh
- android:post:timetable_create
- android:post:reminders
- android:post:settings_pages
- android:post:check:post/features/rich/row-not-found:E2E표r757R
- android:post:check:post/features/rich/row-not-found:E2E표r757R \(1\)
- android:post:check:post/features/rich/row-not-found:E2E새표r757
- android:post:check:post/features/rich/row-not-found:가을 메인
- android:post:traffic/post-fresh
