# 컷오버 E2E 대시보드

1~3단계 시나리오 목록과 통과·실패, 돌고 있는 실행의 실제 화면을 한 페이지에서 본다. 결과 파일과 랩 상태를 읽기만 하고 랩을 바꾸지 않는다.

```bash
node cutover/dashboard/server.mjs        # http://localhost:18095
```

의존성 없음(Node 18+). 환경 변수: `DASHBOARD_PORT`(18095), `DASHBOARD_HOST`(127.0.0.1), `LAB_CONTROL_URL`(http://127.0.0.1:18081), `ADB`, `ANDROID_SERIAL`.

## 탭

| 탭 | 보여 주는 것 | 읽는 곳 |
|---|---|---|
| 실시간 | Android 에뮬레이터 화면(`adb screencap`, 약 1초), 웹 테스트가 지금 보는 페이지, 단계 진행, 랩 트래픽 요약(5xx·404/405·인증 오류) | `adb`, `cutover/out/live/`, `run.log`·`steps.tsv`, 랩 `/status`·`/traffic/summary` |
| 1단계 · API 재생 | `cutoverTest` 시나리오별 결과, 알려진 결함 재현(`cutoverKnownFailureTest`, 실패 = 결함이 아직 있다), 재생 차이의 known id별 건수와 NEW, 클라이언트 매니페스트의 엔드포인트 | `parity/build/test-results/`, `cutover/out/replay-*/findings.json`, `parity/src/test/resources/cutover/` |
| 2단계 · 실제 앱 | `run-all.sh` 실행별 웹·Android 시나리오 결과(통과, NEW 실패, 알려진 결함, 관찰), 실패 스크린샷, Android pre·post 화면 비교, 정의된 전체 시나리오(iOS 포함)와 이 실행에서 돈 여부 | `cutover/out/run-all/<시각>/` |
| 3단계 · 탐색 | 탐색 기록 표, 지금 랩 트래픽 | `docs/cutover-e2e.md`의 "탐색" 절, 랩 |

## 실시간 화면

- Android: 대시보드가 요청마다 `adb exec-out screencap -p`를 부른다. 에뮬레이터가 떠 있으면 실행과 상관없이 보인다.
- 웹: `LIVE_SHOT_DIR`가 있으면 Playwright 픽스처(`cutover/web/lib/live.ts`)가 마지막으로 연 페이지를 1초마다 `web-<worker>.jpg`로 남긴다. `run-all.sh`는 `cutover/out/live`로 켜고, `LIVE_SHOT=0`이면 끈다. 기준 스크린샷 비교 중에는 찍지 않는다.
- iOS는 맥에서만 돌아 실시간 화면이 없다.
