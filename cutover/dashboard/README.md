# 컷오버 E2E 대시보드

1~3단계 test case 목록과 PASS와 FAIL, 돌고 있는 시험의 실제 화면을 한 페이지에서 본다. 1단계(`./gradlew cutoverTest`), 2단계(`cutover/run-all.sh`), 3단계(`claude -p "/cutover-explore"`)를 단계마다 따로 띄우고 멈출 수도 있다. 랩 phase 를 직접 바꾸지 않는다. 쓰는 것은 `cutover-state/test-cases/` 와 대시보드가 띄운 실행의 `runner.json`, `console.log`(2단계는 회차 디렉터리, 1·3단계는 `cutover-state/stage1-runs/`, `stage3-runs/`)다.

```bash
node cutover/dashboard/server.mjs        # http://localhost:18095
```

의존성 없음(Node 18+). 환경 변수: `DASHBOARD_PORT`(18095), `DASHBOARD_HOST`(127.0.0.1), `LAB_CONTROL_URL`(http://127.0.0.1:18081), `ADB`, `ANDROID_SERIAL`, `DASHBOARD_ALLOW_REMOTE_RUN`(1 이면 다른 머신의 브라우저도 시험을 띄우고 멈출 수 있다), `SNUTT_DUMP_DIR`("운영 덤프로 실행"의 덤프 디렉터리 기본값. 없으면 `~/secure/snutt-prod-dump/` 아래 두 덤프 파일을 다 가진 가장 최근 디렉터리), `CLAUDE_BIN`(3단계에 쓸 claude CLI. 없으면 PATH 와 `~/.local/bin`). 대시보드가 띄운 run-all.sh 는 대시보드의 환경을 물려받으므로 `DUMP_PERSONAS` 같은 run-all.sh 설정도 대시보드를 띄울 때 줄 수 있다.

## 시험 실행

"실행과 2단계 회차" 탭 맨 위 "단계별 실행". 1·2·3단계 카드가 나란히 있고, 버튼 하나는 그 단계 하나만 돌린다. 2단계(run-all.sh)는 1단계와 3단계를 돌리지 않는다. 리눅스와 맥에서 같다.

- 카드마다 그 단계의 마지막 실행(시각과 얼마 전, test case PASS·FAIL 수, 그때의 git 커밋)을 보여 준다. 커밋은 대시보드가 띄울 때 `git rev-parse --short HEAD` 를 `runner.json` 의 `commit` 에 남긴 것이다. 터미널에서 돌렸거나 이 기능 전에 돈 결과는 "모름"이다.
- 한 번에 한 단계만 돈다. 1단계는 포트(18180)가 따로지만 docker 의 v1 컨테이너와 CPU 를 같이 쓰고, 3단계는 2단계가 남긴 랩과 에뮬레이터를 쓴다. 한 단계가 돌면 나머지 시작 버튼이 꺼지고 "N단계가 돌고 있다"가 보이며, 서버도 409 를 준다. 터미널에서 띄운 실행도 찾는다: 명령줄의 `cutoverTest`(gradle), `run-all.sh`, `claude … cutover-explore`, 2단계 회차 로그, 열린 3단계 기록(`cutover-state/explore/current`).
- 대시보드를 꺼도 실행은 계속되고(새 프로세스 그룹), 다시 띄우면 `runner.json` 의 pid 로 이어서 본다. 1·3단계는 명령을 `bash -c` 로 감싸 종료 코드를 실행 디렉터리의 `exit-code` 에도 남긴다.
- 대시보드가 띄운 실행만 대시보드에서 멈춘다. 터미널에서 띄운 실행은 그 터미널에서 Ctrl+C 로 멈춘다.
- 시작과 중지는 대시보드를 띄운 머신에서 온 요청만, `x-dashboard: run` 헤더가 있을 때만 받는다(다른 사이트가 보내는 요청을 막는다).

### 1단계 실행

- `./gradlew :parity:cutoverTest :parity:cutoverKnownFailureTest --continue` 를 저장소 루트에서 띄운다. 재현 테스트(`cutoverKnownFailureTest`, test case `l1:repro:…`)는 끌 수 있다. 약 1분 30초, 처음이면 v1 jar 빌드로 더 걸린다. 필요한 것은 java 와 docker 다.
- 재현 테스트는 v1과의 차이가 남아 있으면 실패하는 테스트라 종료 코드가 0이 아닐 수 있다. 결과는 종료 코드가 아니라 `parity/build/test-results/` 와 `cutover-state/replay-*/` 로 읽는다.
- 출력은 `cutover-state/stage1-runs/<시각>-<머신>/console.log`. "중지"는 프로세스 그룹에 SIGTERM 을 보내고, 1분 안에 끝나지 않으면 SIGKILL 을 보낸다.

### 2단계 실행

- 환경을 여러 개 고른다: 웹(Playwright), Android(에뮬레이터), iOS(시뮬레이터, 맥만). 대시보드가 이 머신에서 필요한 명령과 설정(docker, java, fnm, Android SDK, maestro, Xcode, caddy, bash 4 등)을 확인해 모자란 환경은 고를 수 없게 하고 무엇이 없는지 보여 준다.
- "2단계(클라이언트 E2E) 실행"은 `CLIENTS=<고른 것> ANDROID_VERSION=… KEEP_RUNNING=… cutover/run-all.sh` 를 새 프로세스 그룹으로 띄운다. 이미 떠 있는 랩은 처음 상태로 다시 시드한다. 출력은 회차 디렉터리(`cutover-state/run-all/<시각>-<머신>/`)의 `console.log`.
- "실패·미실행만 다시 돌리기": 보고 있는 회차("볼 2단계 회차")의 FAIL·미실행 2단계 test case 를 체크박스 목록으로 보여 준다. 기본으로 모두 체크하고, 다시 돌릴 수 없는 것(iOS, 운영 덤프 전용, 단계적 컷오버 전용, 이 머신에서 못 도는 환경)은 끄고 이유를 붙인다. 누르면 고른 id 를 회차 디렉터리의 `only-request.txt` 에 쓰고 `ONLY_FILE=… cutover/run-all.sh` 를 띄운다(docs/cutover-e2e.md "선택 실행"). 클라이언트는 고른 id 에서 정하고, Android 버전과 "끝나도 둔다"는 위 폼 값을 쓴다. 시작·중지, 동시에 하나만, `runControlAllowed` 규칙은 같다.
- 선택 실행 회차를 고르면 고르지 않은 2단계 test case 는 "고르지 않음"으로 흐리게 보이고 PASS·FAIL 집계와 `--check` 에서 빠진다. 골랐지만 돌지 못한 것은 "건너뜀"과 이유로 보인다.
- "2단계 중지"는 프로세스 그룹에 SIGTERM 을 보낸다. run-all.sh 가 정리하고 끝나며, 3분 안에 끝나지 않으면 SIGKILL 을 보낸다.
- 데이터를 "운영 덤프로 실행"으로 바꾸면 덤프 디렉터리(`snutt.archive.gz`, `snutt-ev.sql.gz`가 있는 절대 경로)를 적는다. 서버가 두 파일이 있는지 보고 없으면 400을 준다. `DUMP_DIR=<경로>`로 run-all.sh 를 띄우고(docs/cutover-e2e.md "운영 덤프 모드"), 웹·iOS는 고를 수 없다(run-all.sh 도 SKIP 으로 남긴다). `runner.json`에는 경로 없이 `"dump": true`만 남는다.
- 덤프 lab이 떠 있으면 머리글에 "운영 덤프 lab"이, "실행과 2단계 회차" 탭에 dump 페르소나 목록(이름, 선정 설명, 기대)과 분포 리포트 링크가 보인다. 덤프 회차를 고르면 그 회차의 `dump-personas.json`, `dump-profile.md`, SKIP 한 클라이언트를 보여 준다. 토큰·이메일·닉네임·시간표 제목은 API 가 내지 않는다(`/api/live`의 `lab`, `/api/model`의 `run`). 그래도 회차 디렉터리의 스크린샷과 로그(`/files/…`)에는 실제 사용자 화면이 있으므로 대시보드를 127.0.0.1 밖에 열지 않는다.

### 3단계 실행

- `claude -p "/cutover-explore 사용자 <페르소나>, <분>분" --dangerously-skip-permissions --output-format stream-json --verbose` 를 저장소 루트에서 띄운다(skill `.claude/skills/cutover-explore`). 사용자(기본 rich)와 시간(기본 25분)을 고른다. 권한 프롬프트에 답할 사람이 없어 권한 검사를 끈다. skill 은 `cutover/explore/explore.sh` 와 adb 만 쓰고 랩 단계를 바꾸지 않는다. 판정은 explore.sh 가 한다.
- 전제: claude CLI, 랩 `/status` 의 phase 가 `v2`, `cutover/android/config.env` 의 에뮬레이터(`emulator-<EMU_PORT>`)가 떠 있고 앱(`APP_ID`)이 깔려 있음, 열린 3단계 기록이 없음. 하나라도 안 맞으면 버튼이 꺼지고 카드에 이유가 보이며, 서버도 400 을 준다. 2단계를 "끝나도 랩과 에뮬레이터를 둔다"로 끝까지 돌리면 전제가 맞는다.
- 출력은 `cutover-state/stage3-runs/<시각>-<머신>/console.log`(stream-json). 카드의 로그는 그중 agent 가 한 말과 부른 도구만 보여 준다. 결과는 explore.sh 가 쓰는 `cutover-state/explore/<시각>/result.json` 이다.
- "중지"는 프로세스 그룹에 SIGTERM 을 보내고, 열린 기록을 판정하지 않고 접는다(`explore.sh abort`, `result.json` 은 invalid). 대시보드 밖에서 시작해 끝내지 못한 기록은 "열린 기록 접기"로 같은 abort 를 한다.

### 결과가 어느 실행에서 왔는지

화면의 test case 는 따로 돈 세 실행의 결과를 합친 것이다. 2단계는 오른쪽 위 "볼 2단계 회차"에서 고른 회차, 1단계와 3단계는 회차와 상관없이 가장 최근 실행이다.

- 개요의 "결과 출처"에 세 실행(시각, PASS·FAIL 수, 커밋)이 나란히 보인다.
- 1·3단계 test case 의 카드, 상세 패널, 개요의 방법 표에는 "이 회차와 따로 돈 결과(<시각>)" 배지가 붙는다. 고른 회차보다 먼저 돈 결과면 주황색 "회차보다 N일 전 결과"로 바뀌고, 상세 패널에 "1단계 다시 돌리기" 버튼이 있다(단계별 실행으로 간다).

### API

| 요청 | 내용 |
|---|---|
| `GET /api/stages` | 지금 도는 단계(`busy`: 단계, 대시보드가 띄웠는지, 회차나 pid), 단계별 마지막 실행과 결과(`s1`, `s2`, `s3`: 시각, PASS·FAIL 수, 커밋, 로그 꼬리), 3단계 전제(`s3.ready`)와 열린 기록(`s3.open`) |
| `POST /api/stages/1/start` | 1단계를 띄운다. 바디 `{"repro": false}` 면 `cutoverKnownFailureTest` 를 뺀다 |
| `POST /api/stages/1/stop` | 대시보드가 띄운 1단계를 멈춘다 |
| `POST /api/stages/3/start` | 3단계를 띄운다. 바디 `{"persona": "rich", "minutes": 25}`. 전제가 맞지 않으면 400 |
| `POST /api/stages/3/stop` | 대시보드가 띄운 3단계를 멈추고 기록을 접는다. 대시보드가 띄운 것이 없으면 열린 기록만 접는다 |
| `GET /api/runner`, `POST /api/runner/start`, `POST /api/runner/stop` | 2단계(run-all.sh). 환경 확인, 시작(`{clients, androidVersion, keepRunning, dump, dumpDir, only}`, `only` 는 선택 실행할 2단계 test case id 배열), 중지(`{id}`) |

시작이 다른 단계와 겹치면 409, 입력이나 전제가 맞지 않으면 400, `runControlAllowed`(이 머신, `x-dashboard: run`)를 통과하지 못하면 403 이다.

## 화면

처음 보는 사람이 개요 → 흐름 → test case 순서로 따라오게 짰다. "1~3단계"는 따로 도는 세 시험 방법(API 응답 비교, 실제 앱, AI agent 자유 사용 시험), "구간"은 2단계 회차 하나(run-all.sh 1회)가 지나는 pre → down → 컷오버 → post 다. 주소(`#scenarios?id=…`)에 상태가 남아 링크로 공유할 수 있다.

| 탭 | 보여 주는 것 |
|---|---|
| 개요 | 목적과 상태를 정하지 않은 FAIL 수, 결과 출처(1·2·3단계 각각의 마지막 실행), 구조도(클라이언트 → 랩 고정 주소 → v1, 중단, v2), 네 구간 흐름과 구간별 결과, 세 가지 시험 방법, 페르소나, 결과 읽는 법 |
| 실행과 2단계 회차 | 단계별 실행(1·2·3단계 버튼과 마지막 실행), 고른 2단계 회차의 구간 타임라인(웹, Android, 랩 레인)과 구간 표, 시험 중이면 Android 에뮬레이터와 웹 테스트의 실제 화면, 랩 트래픽, Android 컷오버 전후 화면 |
| test case | 1~3단계의 모든 test case를 pre → down → 컷오버 → post 보드에 클라이언트별로 놓는다. 1·3단계 카드에는 고른 회차와 따로 돈 결과라는 배지가 붙는다. 카드를 누르면 오른쪽 패널이 Given(서버 상태, 앱, 사용자, 시작 조건), When(하는 일), 기대결과, 실제결과(페르소나별, 브라우저 설정별 결과, 오류, 스크린샷), 상태, 중요도, 원인 순서로 열린다. Given, When, 기대결과는 손으로 적지 않고 구간, 클라이언트, 테스트 이름과 주석, 판정 방식에서 만든다(`server.mjs`의 `addGwt`) |

## 상태, 중요도, 원인

- 테스트가 낸 결과(PASS, FAIL, 기록용, 건너뜀, 미실행)를 그대로 보여 준다. 선택 실행 회차에서 고르지 않은 2단계 test case 는 "고르지 않음"이다. 다른 플로가 runFlow 로만 부르는 하위 플로(`snapshots_rich` 등)는 부모 플로 안에서 돌아 따로 test case 로 두지 않는다. Android·iOS 의 `failures.txt` 에 `<단계>/<묶음>/<플로>:<이유>` 로 남은 판정은 그 플로의 FAIL 로 붙는다. `…:skipped:<이유>` 는 앞 단계(행 위치 찾기 등)가 실패해 그 플로를 돌리지 못한 것으로, 미실행이 아니라 FAIL 로 보인다. 1단계 앱별 응답 비교는 v1과 다른 곳이 하나라도 있으면 FAIL이다.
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
