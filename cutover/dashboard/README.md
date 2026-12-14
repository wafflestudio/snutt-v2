# 컷오버 E2E 대시보드

1~3단계 시나리오 목록과 PASS와 FAIL, 돌고 있는 시험의 실제 화면을 한 페이지에서 본다. 결과 파일과 랩 상태를 읽기만 하고 랩을 바꾸지 않는다.

```bash
node cutover/dashboard/server.mjs        # http://localhost:18095
```

의존성 없음(Node 18+). 환경 변수: `DASHBOARD_PORT`(18095), `DASHBOARD_HOST`(127.0.0.1), `LAB_CONTROL_URL`(http://127.0.0.1:18081), `ADB`, `ANDROID_SERIAL`.

## 화면

처음 보는 사람이 개요 → 흐름 → 시나리오 순서로 따라오게 짰다. "1~3단계"는 시험 방법(API 응답 비교, 실제 앱, AI agent 자유 사용 시험), "구간"은 시험 1회가 지나는 pre → down → 컷오버 → post 다. 주소(`#scenarios?id=…`)에 상태가 남아 링크로 공유할 수 있다.

| 탭 | 보여 주는 것 |
|---|---|
| 개요 | 목적과 판정(FAIL 수), 구조도(클라이언트 → 랩 고정 주소 → v1, 중단, v2), 네 구간 흐름과 구간별 결과, 세 가지 시험 방법, 페르소나, 결과 읽는 법 |
| 시험 1회 흐름 | 고른 시험 회차의 구간 타임라인(웹, Android, 랩 레인)과 구간 표, 시험 중이면 Android 에뮬레이터와 웹 테스트의 실제 화면, 랩 트래픽, Android 컷오버 전후 화면 |
| 시나리오 | 1~3단계의 모든 시나리오를 pre → down → 컷오버 → post 보드에 클라이언트별로 놓는다. 카드를 누르면 오른쪽 패널이 Given(서버 상태, 앱, 사용자, 시작 조건), When(하는 일), 기대결과, 실제결과(페르소나별, 브라우저 설정별 결과, 오류, 스크린샷) 순서로 열린다. Given, When, 기대결과는 손으로 적지 않고 구간, 클라이언트, 테스트 이름과 주석, 판정 방식에서 만든다(`server.mjs`의 `addGwt`) |
| 결함 | known-failures.yml 의 v2 결함과 이슈 아님. 재현 테스트 상태, 수정 PR, 1단계 차이 건수, 걸린 시나리오 |

읽는 곳: 1단계는 `parity/build/test-results/`, `cutover/out/replay-*/findings.json`, 앱별 API 목록(`parity/src/test/resources/cutover/clients`). 2단계는 `cutover/out/run-all/<시각>/`, 정의는 `cutover/web/tests`, `cutover/{android,ios}/maestro`. 3단계는 `docs/cutover-e2e.md`의 "탐색" 절. 설명 문구(단계, 방법, 페르소나, 흐름 이름)는 `guide.mjs`에 있다.

## 실시간 화면

- Android: 대시보드가 요청마다 `adb exec-out screencap -p`를 부른다. 에뮬레이터가 떠 있으면 시험과 상관없이 보인다.
- 웹: `LIVE_SHOT_DIR`가 있으면 Playwright 픽스처(`cutover/web/lib/live.ts`)가 마지막으로 연 페이지를 1초마다 `web-<worker>.jpg`로 남긴다. `run-all.sh`는 `cutover/out/live`로 켜고, `LIVE_SHOT=0`이면 끈다. 기준 스크린샷 비교 중에는 찍지 않는다.
- iOS는 맥에서만 돌아 실시간 화면이 없다.
