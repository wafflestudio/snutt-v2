# 컷오버 E2E 대시보드

1~3단계 test case 목록과 PASS와 FAIL, 돌고 있는 시험의 실제 화면을 한 페이지에서 본다. 환경을 골라 시험 1회(`cutover/run-all.sh`)를 띄우고 멈출 수도 있다. 랩 phase 를 직접 바꾸지 않는다. 쓰는 것은 `cutover-state/test-cases/` 와 대시보드가 띄운 회차의 `runner.json`, `console.log` 다.

```bash
node cutover/dashboard/server.mjs        # http://localhost:18095
```

의존성 없음(Node 18+). 환경 변수: `DASHBOARD_PORT`(18095), `DASHBOARD_HOST`(127.0.0.1), `LAB_CONTROL_URL`(http://127.0.0.1:18081), `ADB`, `ANDROID_SERIAL`, `DASHBOARD_ALLOW_REMOTE_RUN`(1 이면 다른 머신의 브라우저도 시험을 띄우고 멈출 수 있다), `SNUTT_DUMP_DIR`("운영 덤프로 실행"의 덤프 디렉터리 기본값. 없으면 `~/secure/snutt-prod-dump/` 아래 두 덤프 파일을 다 가진 가장 최근 디렉터리). 대시보드가 띄운 run-all.sh 는 대시보드의 환경을 물려받으므로 `DUMP_PERSONAS` 같은 run-all.sh 설정도 대시보드를 띄울 때 줄 수 있다.

## 시험 실행

"시험 1회 흐름" 탭 맨 위. 리눅스와 맥에서 같다.

- 환경을 여러 개 고른다: 웹(Playwright), Android(에뮬레이터), iOS(시뮬레이터, 맥만). 대시보드가 이 머신에서 필요한 명령과 설정(docker, java, fnm, Android SDK, maestro, Xcode, caddy, bash 4 등)을 확인해 모자란 환경은 고를 수 없게 하고 무엇이 없는지 보여 준다.
- "시험 1회 시작"은 `CLIENTS=<고른 것> ANDROID_VERSION=… KEEP_RUNNING=… cutover/run-all.sh` 를 새 프로세스 그룹으로 띄운다. 이미 떠 있는 랩은 처음 상태로 다시 시드한다. 대시보드를 꺼도 실행은 계속되고, 다시 띄우면 `runner.json` 의 pid 로 이어서 본다.
- 한 번에 하나만 돈다(랩 포트가 고정이고 같은 사용자를 바꾼다). 터미널에서 띄운 run-all.sh 가 돌고 있으면 시작을 막고, 그 실행은 대시보드에서 멈출 수 없다.
- "중지"는 프로세스 그룹에 SIGTERM 을 보낸다. run-all.sh 가 정리하고 끝나며, 3분 안에 끝나지 않으면 SIGKILL 을 보낸다.
- 시작과 중지는 대시보드를 띄운 머신에서 온 요청만, `x-dashboard: run` 헤더가 있을 때만 받는다(다른 사이트가 보내는 요청을 막는다).
- 데이터를 "운영 덤프로 실행"으로 바꾸면 덤프 디렉터리(`snutt.archive.gz`, `snutt-ev.sql.gz`가 있는 절대 경로)를 적는다. 서버가 두 파일이 있는지 보고 없으면 400을 준다. `DUMP_DIR=<경로>`로 run-all.sh 를 띄우고(docs/cutover-e2e.md "운영 덤프 모드"), 웹·iOS는 고를 수 없다(run-all.sh 도 SKIP 으로 남긴다). `runner.json`에는 경로 없이 `"dump": true`만 남는다.
- 덤프 lab이 떠 있으면 머리글에 "운영 덤프 lab"이, "시험 1회 흐름" 탭에 dump 페르소나 목록(이름, 선정 설명, 기대)과 분포 리포트 링크가 보인다. 덤프 회차를 고르면 그 회차의 `dump-personas.json`, `dump-profile.md`, SKIP 한 클라이언트를 보여 준다. 토큰·이메일·닉네임·시간표 제목은 API 가 내지 않는다(`/api/live`의 `lab`, `/api/model`의 `run`). 그래도 회차 디렉터리의 스크린샷과 로그(`/files/…`)에는 실제 사용자 화면이 있으므로 대시보드를 127.0.0.1 밖에 열지 않는다.

## 화면

처음 보는 사람이 개요 → 흐름 → test case 순서로 따라오게 짰다. "1~3단계"는 시험 방법(API 응답 비교, 실제 앱, AI agent 자유 사용 시험), "구간"은 시험 1회가 지나는 pre → down → 컷오버 → post 다. 주소(`#scenarios?id=…`)에 상태가 남아 링크로 공유할 수 있다.

| 탭 | 보여 주는 것 |
|---|---|
| 개요 | 목적과 상태를 정하지 않은 FAIL 수, 구조도(클라이언트 → 랩 고정 주소 → v1, 중단, v2), 네 구간 흐름과 구간별 결과, 세 가지 시험 방법, 페르소나, 결과 읽는 법 |
| 시험 1회 흐름 | 고른 시험 회차의 구간 타임라인(웹, Android, 랩 레인)과 구간 표, 시험 중이면 Android 에뮬레이터와 웹 테스트의 실제 화면, 랩 트래픽, Android 컷오버 전후 화면 |
| test case | 1~3단계의 모든 test case를 pre → down → 컷오버 → post 보드에 클라이언트별로 놓는다. 카드를 누르면 오른쪽 패널이 Given(서버 상태, 앱, 사용자, 시작 조건), When(하는 일), 기대결과, 실제결과(페르소나별, 브라우저 설정별 결과, 오류, 스크린샷), 상태, 중요도, 원인 순서로 열린다. Given, When, 기대결과는 손으로 적지 않고 구간, 클라이언트, 테스트 이름과 주석, 판정 방식에서 만든다(`server.mjs`의 `addGwt`) |

## 상태, 중요도, 원인

- 테스트가 낸 결과(PASS, FAIL, 기록용, 건너뜀, 미실행)를 그대로 보여 준다. Android·iOS 의 `failures.txt` 에 `<단계>/<묶음>/<플로>:<이유>` 로 남은 판정은 그 플로의 FAIL 로 붙는다. `…:skipped:<이유>` 는 앞 단계(행 위치 찾기 등)가 실패해 그 플로를 돌리지 못한 것으로, 미실행이 아니라 FAIL 로 보인다. 1단계 앱별 응답 비교는 v1과 다른 곳이 하나라도 있으면 FAIL이다.
- KNOWN ISSUE와 이슈 아님은 사람이 FAIL인 test case를 열어 "상태"에서 고른다. 고르면 `cutover-state/test-cases/<id>.json`(test case 마다 파일 하나)에 `"상태"`, 그때의 `"실패내용"`(실패한 결과마다 이름표와 오류 문구, 숫자는 #), `"회차"`가 저장된다.
- 다음 회차에 실패 내용이 달라지면 상태가 풀려 다시 FAIL로 보인다(상세에 "상태 풀림"과 정할 때의 실패 내용이 나온다).
- `run-all.sh`는 끝에 `node cutover/dashboard/server.mjs --check <시각>`을 불러 상태를 정하지 않은 2단계 FAIL을 `summary.md`에 붙이고, 하나라도 있으면 종료 코드 1을 낸다.
- `"중요도"`(상, 중, 하)와 `"원인"`은 처음에 비어 있다. agent가 skill `/cutover-triage`(`.claude/skills/cutover-triage`)로 FAIL을 조사해 채운 제안이고, 상태를 정할 때 참고만 한다. 조사할 때의 실패 내용(`"조사한실패내용"`)에만 붙어, 실패 내용이 바뀌면 다시 비어 보인다.
- agent용 명령(랩 없이 파일만 읽고 쓴다): `node cutover/dashboard/server.mjs --fails [회차]`는 FAIL인 test case와 실패 내용, 증거 위치를 JSON으로 찍는다. `node cutover/dashboard/server.mjs --note <id> [회차]`는 표준 입력의 `{"중요도", "원인"}`을 검사해 적는다.
- 키는 test case id(`l1:…`, `web:<spec>:<테스트 이름>`, `android:<구간>:<흐름>`, `l3:<클라이언트>`)다. 테스트 이름을 바꾸면 키도 바꿔야 한다.

읽는 곳: 1단계는 `parity/build/test-results/`, `cutover-state/replay-*/findings.json`, 앱별 API 목록(`parity/src/test/resources/cutover/clients`). 2단계는 `cutover-state/run-all/<시각>-<머신>/`, 정의는 `cutover/web/tests`, `cutover/{android,ios}/maestro`. 3단계는 `cutover-state/explore/<시각>/result.json`(`cutover/explore/explore.sh`가 쓴다. 클라이언트마다 가장 최근 시험). 설명 문구(단계, 방법, 페르소나, 흐름 이름)는 `guide.mjs`에 있다.

## 실시간 화면

- Android: 대시보드가 요청마다 `adb exec-out screencap -p`를 부른다. 에뮬레이터가 떠 있으면 시험과 상관없이 보인다.
- 웹: `LIVE_SHOT_DIR`가 있으면 Playwright 픽스처(`cutover/web/lib/live.ts`)가 마지막으로 연 페이지를 1초마다 `web-<worker>.jpg`로 남긴다. `run-all.sh`는 `cutover-state/live`로 켜고, `LIVE_SHOT=0`이면 끈다. 기준 스크린샷 비교 중에는 찍지 않는다.
- iOS는 실시간 화면이 없다. 결과(`<회차>/ios/`)는 Android 와 같은 모양으로 읽어 test case 에 붙는다.
