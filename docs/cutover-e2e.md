# 컷오버 E2E(cutover lab, replay 스위트, 클라이언트 E2E)

운영 전환은 Mongo 스냅샷을 뜨고 v1을 내린 뒤 `migration`을 돌려(약 30분) 같은 호스트에 v2를 띄우는 순서다. 배포된 앱(Android 3.13.2·3.13.3-rc, iOS 4.3.3·4.4.0 beta·3.11.0, PC 웹, 강의평 웹뷰, 테마 마켓 웹뷰)은 업데이트되지 않고, 저장해 둔 v1 토큰과 캐시한 id로 같은 호스트를 계속 부른다. 여기서 막아야 할 것은 기존 사용자가 로그아웃되거나, 앱이 켜지다 죽거나, 쓰지 못하게 되는 것이다.

이 문서는 그 전환을 재현하는 것들을 다룬다.

| 무엇 | 어디 | 판정 |
|---|---|---|
| cutover lab: 고정 포트 하나 뒤에서 v1 → down → v2를 바꿔 끼우는 오래 떠 있는 환경 | `parity/src/test/kotlin/.../cutover/lab` | 없음(환경) |
| replay 스위트: lab을 JVM 안에서 띄워 클라이언트 소스에서 뽑은 요청을 보낸다 | `parity/src/test/kotlin/.../cutover/replay`, `./gradlew cutoverTest` | 응답이 클라이언트 디코더·v1과 맞는지 |
| 웹 E2E: 배포된 PC 웹·강의평 웹·테마 마켓을 Playwright로 | [`cutover/web`](../cutover/web/README.md) | 화면 단언, 기준 글자·스크린샷, 트래픽 |
| Android E2E: 출시 APK(설정만 바꾼 liveRelease)를 에뮬레이터에서 Maestro로 | [`cutover/android`](../cutover/android/README.md) | Maestro 단언, 저장된 토큰, 스크린샷, 트래픽 |
| iOS E2E: 출시 태그 빌드를 시뮬레이터에서 Maestro로(맥만. 리눅스에서 작성했고 맥에서 아직 돌려 보지 않았다) | [`cutover/ios`](../cutover/ios/README.md) | 같음 |
| 한 번에 돌리기: lab 하나에 웹, Android, iOS(맥) 중 고른 것을 붙여 pre → down → 컷오버 → post. 대시보드에서도 띄운다 | `cutover/run-all.sh` | 사람이 상태를 정하지 않은 FAIL이 있으면 실패 |
| 대시보드: 1~3단계 test case와 결과, 돌고 있는 실행의 실제 화면, 사람이 정하는 상태 | [`cutover/dashboard`](../cutover/dashboard/README.md) | 없음(보기와 상태 기록) |
| 3단계 자유 사용 시험: 컷오버 뒤 Android 앱을 agent가 자유롭게 쓴다 | `cutover/explore/explore.sh`, skill `/cutover-explore` | 랩 트래픽 이상 응답, logcat 크래시 |

lab과 replay는 [parity](parity.md)의 v1 컨테이너(snutt, snutt-ev), 시드, 실제 migration 단계를 그대로 쓴다. 필요한 것도 parity와 같다(Docker, JDK 25, v1 jar 빌드용 GitHub Packages 토큰).

## cutover lab

### 띄우기

```bash
./gradlew :parity:cutoverLab
```

약 30초 뒤 `cutover lab 준비됨`이 찍힌다. Ctrl+C(또는 프로세스 종료)로 끄면 v2와 컨테이너도 내려간다. 포트가 고정이라 한 머신에 하나만 띄운다.

| 설정(`-D…`) | 기본값 | 내용 |
|---|---|---|
| `cutover.front-host` / `cutover.front-port` | `0.0.0.0` / `18080` | 앱이 붙는 앞단. Android 에뮬레이터는 `http://10.0.2.2:18080`, 브라우저는 `http://localhost:18080` |
| `cutover.control-host` / `cutover.control-port` | `127.0.0.1` / `18081` | 제어 API |
| `cutover.down-mode` | `UNAVAILABLE_503` | down 단계 기본 응답(아래). `REFUSED`, `RESET` |
| `cutover.cors-origins` | `http://localhost:*,http://127.0.0.1:*` | CORS를 허용할 Origin. `*` 하나는 아무 문자열 |
| `cutover.public-base-urls` | `http://10.0.2.2:18080,http://localhost:18080` | `/status`에 안내로만 나오는 주소 |
| `cutover.out` | `cutover-state` | 트래픽 기록, 로그, 리포트 위치(git 에 올리는 범위는 `cutover-state/.gitignore`) |
| `cutover.heap` | `1536m`(외부 덤프면 `6g`) | lab JVM 힙(v2가 같은 JVM에서 뜬다) |
| `cutover.source.mongo-archive`, `cutover.source.ev-dump`, `cutover.source.mongo-database` | 없음 | 시드 대신 외부 덤프를 넣는다(아래 "외부 덤프") |
| `cutover.source.personas`, `cutover.source.persona-pins` | `true` / 없음 | 외부 덤프에서 `dump-*` 페르소나를 고를지, 고정할 사용자 YAML(아래 "외부 덤프") |
| `cutover.mysql-buffer-pool` | 외부 덤프면 `2G`, 아니면 MySQL 기본값 | v2 MySQL(EV 원본 DB와 같은 서버) InnoDB 버퍼 풀. 기동 뒤 `SET GLOBAL`로 바꾼다 |

메모리: v1 단계에는 v1 컨테이너 둘(각 `-Xmx384m`), Mongo, MySQL, Valkey 둘, lab JVM이 뜬다. 컷오버 때 v1 컨테이너를 먼저 내리고 v2를 띄운다. Mongo와 v1 Valkey는 이관 원본이라 남는다.

### 단계

| 단계 | 앞단이 하는 일 |
|---|---|
| `v1` | v1 snutt 컨테이너로 넘긴다. 운영 v1처럼 `/v1/ev-service/**`, `/ev-service/**`는 snutt가 snutt-ev로 프록시한다. snutt-ev를 같은 호스트에 직접 노출하는 경로는 운영에도 없다 |
| `down` | 서버가 없는 상태. 방식은 셋이다. `UNAVAILABLE_503`: HTTP 503 `text/plain` `no healthy upstream`. `REFUSED`: 포트를 닫아 연결 거부. `RESET`: 연결을 받고 요청을 읽기 전에 RST로 끊는다 |
| `v2` | 이관 뒤 같은 JVM에서 뜬 v2(v1compat 포함)로 넘긴다 |
| `freeze` | 단계적 컷오버. v1으로 넘기되 조회(GET, HEAD, OPTIONS, 강의·테마 검색 POST)만 넘기고 나머지는 앞단이 운영 점검 본문(503, `errcode 0`)으로 답한다 |
| `verify` | 단계적 컷오버. 공개 앞단은 `freeze` 그대로이고, 이관을 마친 v2가 `/status`의 `backends.v2`로만 닿는다 |
| `switch` | 단계적 컷오버. 조회는 v2로 넘기고 쓰기는 계속 503이다 |

### 단계적 컷오버

운영 전환은 PR #109(이 저장소 `scripts/snutt-prod.sh`)와 waffle-world-oci #219의 순서를 따른다. v1을 내리지 않고 Istio VirtualService로
쓰기만 막은 채(조회는 v1) 이관하고, 내부에서 v2를 확인한 뒤 조회를 v2로 넘기고, 마지막에 쓰기를 연다. Android 앱은 시작할 때 시간표를 읽지
못하면 로그아웃할 수 있어 조회를 끊지 않는다. lab은 Kubernetes·Istio·Argo CD 없이 앞단 프록시가 같은 동작을 한다.

| 운영 | lab |
|---|---|
| `snutt-prod.sh freeze`: VirtualService에 `freeze.yaml`(조회 match + `snutt-maintenance` directResponse 503) | `POST /phase/freeze` |
| `snutt-migration.sh run prod`: Job이 Mongo·강의평 MySQL을 읽어 `snutt_v2_prod`에 쓴다 | `POST /phase/migrate`의 이관(v1 컨테이너는 떠 있다) |
| `snutt-prod.sh verify`: v2 replicas 2, port-forward로 확인 | 같은 호출에서 v2 기동, `backends.v2`로 확인 |
| `snutt-prod.sh switch`: `route-v2.yaml`로 목적지를 `snutt-api`로 | `POST /phase/switch` |
| `snutt-prod.sh open`: `freeze.yaml` 제거 | `POST /phase/open` |

옮기지 않은 것: 메시 안 쓰기 차단(AuthorizationPolicy), v1 스케줄러·CronJob 정지(lab의 v1에는 돌지 않는다), `resume`·`retire`·`refreeze`,
점검 공지(관리자 API). 트래픽 요약은 앞단이 막은 503을 `serverErrors`가 아니라 `frozenWrites`로 센다.

한 번에 돌리기: `CUTOVER_FLOW=staged cutover/run-all.sh`(웹·Android). 범위는 이관 결과와 기존 사용자 생존이다.

| 순서 | 랩 | 하는 일 |
|---|---|---|
| pre | `v1` | 기존과 같다(웹·Android 페르소나 로그인, 데이터 만들기, 보관) |
| freeze | `freeze` | API(`cutover/staged/check-api.sh freeze`): 모든 페르소나의 v1 토큰으로 내 정보·시간표·알림 조회, 값을 남긴다. 쓰기 5종은 503 점검 본문, 검색 POST는 통과. Android: 페르소나마다 pre 보관본을 되돌려 콜드 스타트 생존과 토큰 유지, rich는 탭 이동 뒤에도 유지, 마지막 rich를 백그라운드에 둔다 |
| migrate·verify | `verify` | 이관(v1은 계속 조회를 받는다). API: 내부 v2에서 같은 토큰으로 조회하고 freeze 때 v1 값(사용자, 시간표 id·제목·학기·강의 id, 알림 수)과 비교 |
| switch | `switch` | API: 공개 주소(v2)에서 같은 비교와 쓰기 503. Android: `post-survival`(백그라운드 rich 재개, 페르소나별 콜드 스타트 생존·스크린샷 비교, 트래픽 판정) |
| open | `v2` | API: 모든 토큰이 살아 있고 시간표 만들기·읽기·지우기가 된다. 웹: `post-survival` |

API 확인 결과는 회차 디렉터리의 `staged/<단계>.tsv`이고, FAIL이 있으면 `summary.md`의 실패 표에 `api`로 나오며 종료 코드가 1이다.

down 기본값을 503으로 둔 이유: 운영은 Istio ingress gateway 뒤에 있고(CORS도 Istio가 답한다), 파드가 없는 서비스로 가는 요청에 Envoy는 연결을 끊지 않고 `503 no healthy upstream`을 돌려준다. 앱 프로세스를 직접 노출하던 구성이라면 `REFUSED`가 가깝다. 이 판단은 레포 밖 인프라 설정에 기댄 추론이다.

v2 단계의 v2는 프로파일 `test,prod`로 뜬다. `prod`가 있어야 딥링크 scheme이 운영과 같은 `snutt://`가 되고(`DeeplinkResolver`), `test`가 JWT·apikey 테스트 키를 준다. FCM, OCI 메일·스토리지 빈은 빼고 메일·푸시는 lab이 잡는다. 외부 HTTP(소셜 제공자, GitHub 피드백 이슈)는 WireMock stub으로 답한다.

### 제어 API

응답은 모두 JSON이다. 파라미터는 쿼리나 JSON 바디로 준다.

| 요청 | 내용 |
|---|---|
| `GET /status` | 단계, 앞단 주소, apikey, 페르소나, 링크, 시드 경고, 마지막 이관 결과, 트래픽 기록 경로 |
| `POST /phase/down?mode=503\|refused\|reset` | down으로 바꾼다 |
| `POST /phase/v1` | down에서 v1으로 돌아간다(컷오버 전만) |
| `POST /phase/v2?mode=…` | 컷오버. 앞단을 down으로 바꾸고, v1 컨테이너를 내리고, 그 순간의 Mongo·EV 데이터(v1 단계에서 앱이 쓴 것 포함)를 실제 migration 단계로 옮긴 뒤 v2를 띄운다. 끝날 때까지 기다렸다가 `{startedAt, stopV1Ms, migrationMs, v2StartMs, totalMs, failure, resolutions}`를 준다. 이관이 실패하면 down에 머문다 |
| `POST /phase/freeze` | 단계적 컷오버. `v1`에서 쓰기를 막는다 |
| `POST /phase/migrate` | 단계적 컷오버. `freeze`에서 v1을 띄워 둔 채 이관하고 v2를 띄워 `verify`가 된다. 응답은 `/phase/v2`와 같은 이관 결과(`stopV1Ms`는 0). 실패하면 `freeze`에 머문다 |
| `POST /phase/switch` | 단계적 컷오버. `verify`에서 조회를 v2로 넘긴다 |
| `POST /phase/open` | 단계적 컷오버. `switch`에서 쓰기를 열어 `v2`가 되고 v1 컨테이너를 내린다 |
| `POST /reset` | v2를 내리고 DB를 지운 뒤 v1과 시드를 처음부터 다시 띄운다. 트래픽 기록은 새 파일(`traffic-<runId>-reset<n>.jsonl`)로 바뀐다(`/status`의 `trafficLog`) |
| `GET /mail?to=&after=<seq>` | 서버가 보낸 메일(v1·v2). `code`는 본문의 숫자 6자리 |
| `GET /mail/latest-code?to=<email>` | 가장 최근 인증 코드 |
| `GET /push?persona=&server=v1\|v2&after=<seq>` | 서버가 보낸 푸시. `urlScheme`(FCM data의 `url_scheme`), `data`, `raw`(원래 호출 인자) |
| `POST /trigger/notification?persona=&title=&message=&deeplink=&push=true&type=0` | 알림(+푸시). v1은 관리자 API `insert_noti`(deeplink를 주면 서버가 만드는 모양의 알림 문서를 넣고 푸시는 없음), v2는 관리자 API와 같은 `PushService` |
| `POST /trigger/vacancy?persona=` | 빈자리 알림. v1은 배치가 보내므로 알림 문서만, v2는 배치와 같은 메시지 모양으로 `PushService` |
| `POST /trigger/friend-request?from=&to=` | 지금 단계의 서버 API로 친구 요청(받는 사람에게 푸시) |
| `POST /trigger/diary` | 강의 일기장 알림 배치를 지금 돌린다. v2 배치는 오늘 요일에 수업이 있는 대표 시간표만 고르고 그중 `snutt.diary.push-sample-rate` 비율만 표본으로 보내므로 특정 사용자에게 오지 않을 수 있다(rich의 대표 시간표는 월~목) |
| `POST /trigger/deeplink?persona=&kind=timetable-lecture\|bookmarks\|diary&push=true` | v2 단계만. v2가 실제로 만드는 딥링크(`DeeplinkResolver`, v2 숫자 PK)로 알림+푸시. `timetable-lecture`·`bookmarks`는 수강편람 동기화(batch, lab의 v2에는 없다)의 강의 변경·관심강좌 알림, `diary`는 일기장 배치와 같은 딥링크다. 응답에 `urlScheme` |
| `POST /traffic/mark?label=` | 트래픽 기록에 표시 줄을 넣는다. 응답은 `{ok, file, seq}` |
| `GET /traffic/summary?phase=&client=&since=<label>&after=<seq>&afterTs=<ISO-8601>` | 트래픽 요약(아래). `since`는 그 이름의 마지막 표시 뒤에 받은 요청만, `after`는 그 번호 뒤의 줄만, `afterTs`는 그 시각 뒤에 받은 요청만 본다. 없는 표시 이름이면 400 |
| `GET /feedback` | v2가 GitHub에 만든 피드백 이슈(요청 바디). GitHub 이슈 생성은 WireMock stub이 201로 답한다 |
| `GET /links` | `/status`의 `links` |

`/status`의 모양:

```json
{
  "phase": "v1",
  "busy": null,
  "runId": "20261213-141317",
  "frontPort": 18080,
  "baseUrls": ["http://10.0.2.2:18080", "http://localhost:18080"],
  "downMode": "UNAVAILABLE_503",
  "corsOrigins": ["http://localhost:*", "http://127.0.0.1:*"],
  "apiKeys": {"ios": "eyJ…", "android": "eyJ…", "web": "eyJ…"},
  "headers": {"apiKey": "x-access-apikey", "token": "x-access-token", "clientLabelOverride": "x-cutover-client"},
  "backends": {"v1": "http://localhost:…", "v2": null},
  "personas": [
    {"name": "rich", "description": "…", "userId": "<v1 ObjectId>", "token": "<v1 x-access-token>",
     "localId": "labrich", "password": "labpass12", "email": "labrich@snu.ac.kr", "emailVerified": true,
     "nickname": "…#0855", "social": {}, "socialLoginTokens": {}, "fcmRegistrationId": "fcm-lab-rich",
     "timetables": [{"id": "…", "year": 2026, "semester": 3, "title": "가을 메인", "primary": true, "themeId": null,
                     "lectures": [{"timetableLectureId": "…", "lectureId": "…", "courseTitle": "운영체제"}]}],
     "ids": {"customThemeId": "…", "downloadedThemeId": "…", "friendId:friend": "…"}}
  ],
  "links": {"friendLinkTokens": {"rich": "…"}, "notificationDeeplinks": {"rich": ["snutt://…"]}, "pushUrlSchemes": [{"server": "v1", "seq": 2, "urlScheme": "snutt://friends?openDrawer=true"}]},
  "seedWarnings": [],
  "migration": null,
  "phaseLog": [{"at": "…", "phase": "v1", "detail": null}],
  "trafficLog": "…/cutover-state/traffic-<runId>.jsonl"
}
```

apikey는 lab의 v1과 v2가 같은 테스트 비밀키로 검증하는 레거시 apikey(JWT)다. 운영 apikey는 통하지 않으므로 앱 빌드에 이 값을 넣는다.

### 페르소나

parity 시드(수강편람 2025-2학기~2026-2학기, 강의평 데이터, 레거시의 이상한 모양 사용자) 위에 v1 API로 만든다. 로컬 사용자의 토큰은 v1 가입·로그인 응답의 토큰이고, API로 만들 수 없는 것만 v1 문서 모양 그대로 Mongo에 넣는다.

| 이름 | 로그인 | 내용 |
|---|---|---|
| `rich` | `labrich` / `labpass12` | 이메일 인증(v1이 보낸 메일의 코드로), 시간표 5개(2026-2학기 대표 포함, 1학기, 작년, 가입 때 생기는 기본 시간표), 직접 만든 강의, 북마크, 내 테마(시간표에 지정, 공개)와 받은 테마, 빈자리 알림, 강의 일기장, 리마인더, 딥링크가 든 알림 6개, 강의평 2개, 친구 초대 링크 |
| `webrich` | `labwebrich` / `labpass12` | rich와 같은 데이터(친구 관계·친구 초대 링크 빼고). 웹 E2E가 쓴다. 한 lab에서 Android·iOS가 rich를, 웹이 webrich를 바꿔 서로의 기준 화면이 흔들리지 않게 |
| `friend` | `labfriend` / `labpass12` | 이메일 인증, rich와 친구(수락), 대표 시간표, 내 테마(색 3개, `ids.customThemeId`) |
| `newbie` | `labnewbie` / `labpass12` | 가입만 함 |
| `unverified` | `labunverified` / `labpass12` | 이메일을 등록했지만 인증하지 않음 |
| `kakao`, `google`, `apple`, `facebook` | 소셜만 | Mongo에 v1 소셜 가입 문서 모양으로 넣었다. 토큰은 v1과 같은 방식(credential JSON의 HMAC-SHA256)으로 만든 값이다 |
| `multi` | `labmulti` / `labpass12` + 카카오 + 구글 | 로컬 가입 뒤 소셜 필드를 더했다. rich에게 친구 요청(대기), 내 테마(색 3개). 이메일은 인증하지 않았다 |
| `admin` | `labadmin` / `labadmin1` | 관리자. 트리거가 v1 관리자 API를 부를 때 쓴다 |
| `iosrich`, `iosfriend`, `iosmulti`, `iosnewbie`, `iosunverified` | `lab<이름>` / `labpass12` | iOS E2E 전용 묶음. rich·friend·multi·newbie·unverified와 같은 데이터와 관계(iosrich ↔ iosfriend 친구, iosmulti → iosrich 요청 대기, iosrich 친구 초대 링크). iosrich만 공개하지 않은 커스텀 테마 `랩 비공개 테마`(색 2개)를 더 가진다(iOS 4.3.3의 시간표 테마 화면이 공개한 테마를 보여 주지 않아서). Android와 iOS를 한 lab에서 돌려도 서로의 사용자를 바꾸지 않게 한다. `:parity:cutoverLab`은 기본으로 만들고(`-Dcutover.ios-personas=false`로 끈다), replay 스위트는 만들지 않는다 |
| `seed-alice` 등 | parity 시드 | `isEmailVerified` 없는 계정(carol), 이메일 없는 Apple 계정(dave), 같은 학기 대표 시간표 둘(dave) 등 레거시 모양(docs/parity.md "시드") |

`socialLoginTokens`는 v2의 소셜 제공자 stub(WireMock)만 받는 가짜 토큰이다. 컷오버 뒤 "다시 로그인"을 API로 볼 때 `POST /v1/auth/login/{kakao,google,facebook,apple}`에 `{"token": …}`으로 보낸다. Apple과 Facebook id token은 lab이 만든 RSA 키로 서명하고 JWKS를 stub한다. v1 단계의 v1은 실제 제공자를 부르므로 통하지 않는다.

### 트래픽 기록

앞단을 지난 요청마다 `cutover-state/traffic-<runId>.jsonl`에 한 줄을 바로 쓴다. 이 기록이 UI 테스트의 판정 기준이다.

- 필드: `seq`(lab 프로세스 안에서 쓴 순서), `ts`(요청을 받은 시각. 줄은 응답을 끝낸 순서로 쓰이므로 줄 순서와 다를 수 있다), `phase`(`v1`/`down`/`v2`), `client`, `method`, `path`, `template`(ObjectId → `{oid}`, 숫자 → `{n}`, 긴 토큰·FCM 등록 토큰 → `{token}`, `/user/device/`·`/accept-link/` 다음 세그먼트 → `{token}`. 요약은 템플릿만 쓰므로 원래 토큰이 리포트에 남지 않는다), `query`, `requestHeaders`(`x-access-token`·`authorization`·`cookie`는 `sha256:` 앞 12자), `requestBody`, `status`, `responseHeaders`(content-type 등), `responseBody`, `responseBodyEncoding`(`text`: UTF-8이고 gzip이면 푼 것, `base64`: 바이너리), `responseBytes`, `errcode`(JSON 바디의 errcode), `durationMs`, `note`(down 응답 방식, 백엔드 연결 실패, CORS preflight).
- `client`는 `x-cutover-client` 헤더가 있으면 그 값, 없으면 `<x-os-type>/<x-app-version>`, 그것도 없으면 `web:<Origin>`, 그 밖에는 User-Agent로 추정한다. UI 테스트가 자기 요청을 구별하려면 `x-cutover-client`를 붙인다.
- down `REFUSED`는 연결이 없으므로 기록이 남지 않는다. `RESET`은 연결마다 `note`가 있는 줄을 남긴다.
- 단계를 바꾸면 `method: MARK` 줄이 들어간다.

`GET /traffic/summary`는 단계·클라이언트별로 `serverErrors`(5xx), `notServed`(404·405), `authErrors`(errcode 8192·8193·8194 = 0x2000 apikey 틀림, 0x2001 토큰 없음, 0x2002 토큰 틀림), `otherClientErrors`(그 밖의 4xx를 경로 템플릿·상태·errcode로 묶음), `endpoints`(본 METHOD + 템플릿 목록)를 준다.

### CORS

웹 앱은 다른 Origin에서 커스텀 헤더를 붙여 부르고, 운영은 Istio가 CORS를 답한다. lab도 앞단이 답한다. preflight(`OPTIONS` + `Access-Control-Request-Method`)는 백엔드로 넘기지 않고 204로 답하며, 허용 Origin이면 모든 응답에 `Access-Control-Allow-Origin`(요청 Origin), `Allow-Credentials`, `Vary: Origin`을 붙인다. 백엔드가 준 `Access-Control-*`는 버린다. 그래서 v1, down(503), v2에서 CORS 동작이 같고 CORS 때문에 실패가 생기지 않는다. 허용 목록은 `-Dcutover.cors-origins`.

### 외부 덤프

```bash
./gradlew :parity:cutoverLab -Dcutover.source.mongo-archive=/path/snutt.archive.gz -Dcutover.source.ev-dump=/path/snutt-ev.sql
```

덤프 형식은 [parity.md](parity.md) "외부 데이터 형식"에 있다. 이때는 parity 시드와 lab 페르소나를 넣지 않는다. 대신 덤프의 실제 사용자를 골라 `dump-*` 페르소나와 `admin`으로 둔다([`DumpPersonas`](../parity/src/test/kotlin/com/wafflestudio/snutt/parity/cutover/lab/DumpPersonas.kt)). 덤프는 한 글자도 고치지 않는다. 페르소나의 토큰은 덤프의 credentialHash이고 `localId`·`password`는 없다(로그인 화면 대신 토큰 주입만 쓴다). `-Dcutover.source.personas=false`면 고르지 않는다.

#### 덤프 페르소나 선정

덤프 복원 뒤 lab Mongo와 EV MySQL을 사용자별로 집계해 고른다. 큰 컬렉션(시간표, 알림 등)을 사용자별 `$group`으로 먼저 줄이고 합친다. 운영 덤프(사용자 22만, 시간표 75만, 알림 227만)에서 집계가 10초 안팎이다. 기준 시각은 현재 시계가 아니라 덤프 안 최대 활동 시각이라 같은 덤프면 같은 사용자를 고른다.

- 활동 시각: `max(users.lastLoginTimestamp, 그 사용자 시간표 updated_at 최대, 삭제 안 된 userDevice updatedAt 최대)`.
- 로그인 수단: `credential.{localId, kakaoSub, googleSub, appleSub, fbId}` 중 비어 있지 않은 문자열인 것. 하나도 없으면 guest(`credential.tempSeed`만 있는 임시 계정).
- 후보: 활성, 관리자 아님, 로그인 수단 있음, credentialHash를 다른 사용자(비활성 포함)와 공유하지 않음.
- 셀 안에서 고르는 법(중앙값은 앞선 페르소나가 가져간 사용자를 뺀 셀에서 계산한다): 시간표 수, 시간표 강의 총합, 직접 만든 강의 수(`lecture_id` 없는 시간표 강의), 북마크 강의 수, 개인 알림 수, 수락 친구 수마다 셀 중앙값과의 `log1p` 차이를 더한 거리가 가장 작은 사용자. 동률은 `_id` 순. 한 사용자는 페르소나 하나만 맡는다(먼저 나온 셀이 가져간다).
- 조건에 맞는 사용자가 없으면 그 페르소나는 건너뛰고 `seedWarnings`에 남긴다.

| 이름 | 모집단 | 셀 |
|---|---|---|
| `dump-local-ios`, `dump-local-android`, `dump-kakao-ios`, `dump-kakao-android`, `dump-google-android`, `dump-apple-ios` | 후보, 최근 90일 활동 | 로그인 수단 하나 + 삭제 안 된 기기 osType 하나 |
| `dump-light` | 〃 | 덤프 기준 연도에 가입, 시간표 1개, 친구·내 테마·북마크 없음 |
| `dump-heavy` | 〃 | 시간표 수와 강의 총합이 모두 p90 이상, 직접 만든 강의·북마크 있음 |
| `dump-social` | 〃 | 수락 친구 3명 이상 + 내 테마(`timetableTheme.isCustom`) 있음 |
| `dump-multi-auth` | 후보, 최근 365일 활동 | 로컬 + 소셜 |
| `dump-apple-transfer` | 〃 | `credential.appleTransferSub` 있음 |
| `dump-ev-missing` | 〃 | 이메일 있고 `isEmailVerified` 필드 없음 |
| `dump-no-email` | 〃 | 이메일 없음 |
| `dump-unverified` | 〃 | 이메일 있고 `isEmailVerified=false` |
| `dump-facebook` | 〃 | 페이스북 단독 |
| `dump-extreme` | 〃 | 시간표 수 p99~p99.9이고 최댓값보다 작은 사용자 중 강의 총합 최대 |
| `dump-features` | 〃 | 빈자리 알림·리마인더·일기장·푸시 설정 중 둘 이상 |
| `dump-evaluator` | 〃 | EV 강의평 작성 + 강의평 공감 |
| `dump-no-device` | 〃 | 삭제 안 된 userDevice 없음 |
| `dump-shared-token` | 활성, 관리자 아님, 로그인 수단 있음, 최근 365일 활동(토큰 공유 포함) | credentialHash를 다른 활성 사용자와 공유. 이관은 같은 토큰의 활성 사용자가 여럿이면 `LEGACY_TOKEN_AMBIGUOUS`로 토큰을 옮기지 않으므로 v2에서 이 토큰은 통하지 않는 것이 기대값이다. 그런 사용자가 없으면 비활성 사용자와만 공유하는 사용자로 대신한다(이관은 활성 사용자의 토큰만 보므로 이 사용자에게 옮긴다). 2026-12-14 운영 덤프는 활성 사용자끼리 공유하는 토큰이 없어 대신한 쪽이다 |
| `dump-guest` | 활성, 관리자 아님(최근성 조건 없음) | guest이고 이관 규칙상 토큰이 옮겨지지 않으며(빈 문자열 로그인 키도 없음) 토큰을 혼자 가진 사용자. 이관은 로그인 수단이 없는 사용자의 토큰을 옮기지 않으므로 v2에서 이 토큰은 통하지 않는 것이 기대값이다 |
| `admin` | 활성 | `isAdmin`, 토큰 단독인 사용자 중 가장 최근에 활동한 사람. 트리거가 v1 관리자 API에 쓴다 |

`description`에는 고른 셀, 셀 크기와 모집단 비율, 핵심 수치, 이관 뒤 토큰 기대값이 있다(개인정보 없음). `ids.legacyTokenMigrated`는 이관이 그 토큰을 옮기는지, `ids.timetableCount`는 전체 시간표 수다. `timetables`는 최근 학기 순 6개까지만 담는다. `social`은 제공자 이름만 담고 값은 빈 문자열이다.

특정 사용자를 고정하려면 `-Dcutover.source.persona-pins=/path/pins.yml`(`dump-heavy: "<users._id>"`처럼 이름 → `_id`)을 준다. 고정한 사용자는 셀 규칙을 거치지 않는다.

#### 분포 리포트

선정에 쓴 모집단 분포(로그인 수단, 플랫폼, 이메일 상태, 최근성, 가입 연도, 친구·테마·기능 사용, 시간표 수 등의 분위)와 페르소나별 셀 비율을 `cutover-state/dump-profile-<runId>.md`에 쓴다(`/status`의 `dumpProfile`). 집계값만 있고 고른 사용자 한 사람의 수치는 넣지 않는다(작은 셀에서 준식별자가 된다. 그 수치는 `/status`의 `description`에만 있다). 그래도 운영 분포이므로 밖에 공유하지 않는다.

#### 규모 설정

외부 덤프를 주면 lab JVM 힙 기본값은 `6g`(migration 리허설과 같다), v2 MySQL 버퍼 풀 기본값은 `2G`다. 운영 덤프 기준 복원과 선정까지 약 2분이 걸린다. 메모리가 넉넉하면 `-Dcutover.mysql-buffer-pool=4G`로 키운다. 운영 덤프 Mongo 데이터는 풀린 크기 약 2.9GB이고 Mongo 컨테이너 캐시가 그만큼 더 쓴다. 2026-12-14 운영 덤프를 이 기본값으로 이 PC(i7-12700F, NVMe)에서 돌리면 컷오버가 약 4분 30초다(v1 내리기 0.5초, 이관 4분 21초, v2 기동 5초). 이 시간은 운영 다운타임이 아니다. lab은 Mongo·MySQL·이관 JVM이 한 머신에 있어 네트워크가 없고 자원 제한도 없다. 운영은 Mongo pod(메모리 1Gi), 다른 서비스와 함께 쓰는 OCI MySQL, ARM 노드, v2 배포 기동에 좌우되므로 클러스터 안 리허설로 따로 잰다. 페르소나 결과는 `dump-guest`(v2 403, 기대값)를 빼고 모두 v1·v2에서 `GET /v1/user/info` 200이었다.

#### Android 생존 확인

덤프 lab은 로그인 페르소나가 없으므로 `run-cutover.sh`를 소셜 전용 사용자 경로로만 돌린다. pre에서 토큰을 주입하고(`appstate.sh inject-token`) 홈·기본 스크린샷·토큰을 확인하고, post-survival에서 그 보관본을 되돌려 콜드 스타트 생존을 본다. down 단계(rich 전용)와 post 기능 워크는 돌리지 않는다.

```bash
D=/path/to/dump
export LAB_ARGS="-Dcutover.source.mongo-archive=$D/snutt.archive.gz -Dcutover.source.ev-dump=$D/snutt-ev.sql.gz"
export PERSONAS= SOCIAL_PERSONAS="dump-local-android dump-kakao-android dump-google-android dump-heavy dump-extreme"
export LAB_CUTOVER_TIMEOUT=3600       # lab.sh set-phase v2 가 이관을 기다리는 초
cutover/android/scripts/run-cutover.sh pre
cutover/android/scripts/lab.sh set-phase v2
cutover/android/scripts/run-cutover.sh post-survival
cutover/explore/explore.sh start dump-heavy 25   # 3단계 자유 사용(그 사용자 보관본을 appstate.sh restore pre-dump-heavy 로 되돌린 뒤)
```

`PERSONAS=`(빈 값)는 로그인 페르소나를 돌리지 않는다는 뜻이다(빈 배열을 다루므로 bash 4.4 이상). `lab.sh start`는 `LAB_ARGS`를 Gradle에 넘기고 `LAB_START_TIMEOUT`초(기본 600)까지 기다린다. iOS 스크립트에는 토큰 주입 경로가 없어 덤프 페르소나를 쓸 수 없다(iOS는 로그인 화면으로 들어간다).

post-survival은 `/status`의 페르소나 `ids.legacyTokenMigrated`가 `false`인 사용자(이관 규칙상 토큰을 옮기지 않는 사용자, 예: `dump-guest`)를 생존 확인 대신 로그아웃 확인(`stages/post_expect_logout.yaml`, 콜드 스타트 뒤 온보딩 화면)으로 본다. 그 사용자가 일으킨 인증 오류는 기대한 것이라 트래픽 판정(`traffic/post-survival`) 뒤에 돌리고 `traffic/expected-logout.txt`에 기록만 한다. 로그인이 유지되면 FAIL이다.

`cutover/run-all.sh`에 `DUMP_DIR`를 주면 위 순서를 한 번에 돈다(아래 "한 번에 돌리기"의 "운영 덤프 모드").

#### 개인정보

운영 덤프에는 실제 토큰과 개인정보가 있다. `/status`(토큰, 이메일, 닉네임, 시간표 제목), 트래픽 기록, `cutover/android/reports`의 스크린샷, logcat, explore 기록에 실명·이메일·시간표 제목이 남는다. 이것들을 공유하지 않고, 이슈·PR·대화에 붙이지 않는다. 분포 리포트는 집계값이지만 운영 분포라 역시 밖에 내지 않는다.

lab이 떠 있는 동안 덤프 전체가 Docker 컨테이너 안에 있다. 쓰지 않으면 lab을 끈다. Mongo·MySQL 이미지는 데이터를 익명 볼륨에 쓰므로, lab 프로세스가 정상 종료되지 않았으면 볼륨이 남는다. 끝나면 `docker volume ls -f dangling=true`로 그날 만든 볼륨이 없는지 보고 지운다. `run-all.sh`의 덤프 모드도 같다. 정상 종료와 대시보드 "중지"에서는 lab을 내리지만, 실행이 SIGKILL로 끝났거나 Gradle 데몬이 죽었으면 볼륨이 남을 수 있다.

덤프 경로는 레포 파일에 적지 않는다. `DUMP_DIR` 환경 변수나 대시보드 입력으로 주고, 대시보드 기본값은 대시보드를 띄울 때의 `SNUTT_DUMP_DIR` 환경 변수다. 대시보드가 남기는 `runner.json`에는 덤프 모드였다는 것만 있고 경로는 없다.

## replay 스위트

```bash
./gradlew cutoverTest              # 약 1분 30초. 리포트: cutover-state/replay-<runId>/
./gradlew cutoverKnownFailureTest  # 찾은 차이를 하나씩 떼어 재현한다. v2가 v1과 다르게 동작하는 동안 실패한다
```

`./gradlew test`에는 들어가지 않는다(태그 `cutover`, `cutover-known-failure`). 스위트는 lab을 JVM 안에서 앞단 `:18180`으로 띄우므로 따로 띄운 lab(`:18080`)과 겹치지 않는다.

### 순서

`CutoverReplayTest`는 한 lab으로 아래를 차례로 돈다.

1. v1: 모든 클라이언트 매니페스트의 GET과 기동 호출을 모든 페르소나로 보내 기준 응답을 남긴다(약 2,600개). v1에서 비밀번호를 바꾸면 이전 토큰이 어떻게 되는지도 남긴다.
2. down: 세 방식마다 각 클라이언트의 기동 호출이 받는 것을 `down-phase.md`에 표로 남긴다. Android 콜드 스타트 로그아웃 위험을 사람이 판단할 입력이다.
3. 컷오버: `POST /phase/v2`와 같은 동작.
4. v2 세션 유지: 1과 같은 요청을 컷오버 전 토큰으로 보낸다. 결함으로 보는 것: 인증 에러(8192~8194, v1과 다를 때), 5xx, v1이 받던 요청의 404·405, 2xx 여부가 v1과 다름, 클라이언트가 성공으로 받지 않는 상태, 매니페스트 `response.fields` 위반, iOS 4.x OpenAPI 문서 위반(required, 타입, enum, 앱의 날짜 파싱 규칙), 앱이 캐시하는 id(시간표, 친구, 테마, 내 정보, 북마크, 알림, 빈자리 알림)의 값·순서가 v1과 다름. 디코더 위반은 v1 응답도 같은 자리에서 같은 규칙을 어기면 v2 문제로 보지 않고 리포트에만 적는다. 정적 페이지가 같은 호스트로 301을 주면 따라간 결과로 본다.
5. 브라우저 E2E가 찾은 차이: 1의 v1 단계에서 rich의 "색 실험" 시간표(받은 테마, 색 2개)에 팔레트 번호 5·3을 주고, 검색 결과, 마스킹된 이메일·인증하지 않은 이메일(unverified)의 재설정 요청을 v1에서 남긴 뒤 v2와 비교한다(이관된 강의 색, 팔레트보다 큰 색 번호로 바꾸기, 검색 결과의 빈 필드와 `snuttEvLecture`, 강의평 메인 태그, 내 테마의 `publishInfo`, 재설정 메일). 요청은 `BrowserCases`에 있다.
   클라이언트별 함정: Android 콜드 스타트(모든 페르소나의 마지막 시간표와 최근 시간표가 10초 안에 디코딩 가능한 200), PC 웹 수강편람 목록, 테마 마켓의 `users/me` id와 테마 `userId`, 강의평 웹의 EV 강의·강의평·태그 id와 시간표 강의 `evLectureId`.
6. 이어 쓰기: 컷오버 전 시간표·강의·테마·북마크·빈자리 알림·친구·강의평을 옛 경로로 고치고 지운다.
7. 링크: v1이 발급한 친구 초대 링크, 컷오버 전 알림의 딥링크(v1과 같은지, 안의 id가 v1 경로로 열리는지), v2가 만드는 푸시 `url_scheme`과 딥링크, 서버가 주는 URL(약관·개인정보·회원 페이지, 설정, 강의계획서 URL).
8. 새 세션: 로컬 로그인, 가입, 로그아웃, 탈퇴, 비밀번호 변경(이전 토큰의 운명이 v1과 같은지), 아이디 찾기, 비밀번호 재설정, 이메일 인증(잡은 메일의 코드로), 이관된 소셜 사용자의 소셜 로그인.

기동 호출(`startup: true`)의 v2 응답 바디는 `cutover-state/responses/<페르소나>/<클라이언트>/<이름>.json`에 남는다. 실제 클라이언트 디코더(Android Moshi 클래스, Swift 생성 타입)에 넣어 보는 별도 작업의 입력이다.

Finding이 하나라도 있으면 그 테스트는 실패한다. 테스트가 차이를 걸러 주는 목록은 없다. 리포트 `findings.md`는 클라이언트별 차이와 단계별 메모를 담고 `findings.json`은 차이를 기계가 읽는 형태로 담는다.

### 실패를 어떻게 보나

테스트와 스크립트는 실패를 분류하지 않는다. FAIL인 test case를 KNOWN ISSUE나 이슈 아님으로 볼지는 사람이 대시보드에서 정하고 `cutover-state/test-cases/<id>.json`(test case 마다 파일 하나)에 남는다. 상태는 정할 때의 실패 내용에만 붙어, 실패 내용이 바뀌면 풀린다. 같은 파일의 중요도와 원인은 처음에 비어 있고, agent가 skill `/cutover-triage`로 조사해 채운 제안이다(조사할 때의 실패 내용이 바뀌면 다시 빈다).

### 재현 테스트

`CutoverKnownFailureTest`는 시험에서 본 차이 중 서버 동작이 v1과 다른 것을 하나씩 떼어, v1처럼 동작하기를 기대하는 테스트다. 고쳐지면 PASS가 되고, 그때 테스트를 `@CutoverTest`로 옮긴다. 차이를 고칠지, 그대로 둘지는 사람이 정한다.

재현 테스트가 보는 차이:

| 테스트 | 내용 | 근거 |
|---|---|---|
| `ios-3.11-unprefixed-paths` | iOS 3.11.0이 `/v1` 없이 부르는 경로(`/course_books`, `/notification`, `/tags/…`, `/search_query`, `/tables/{id}/lecture…`, `/feedback`)를 v1compat이 받지 않아 404 | v1은 모든 컨트롤러를 두 경로에 매핑했다 |
| `ios-3.11-empty-instructor` | 강사가 빈 문자열인 강의를 v2가 `instructor` 없이 내려 iOS 3.11.0이 시간표를 디코딩하지 못한다 | `TimetableDto.swift:34` `let instructor: String` |
| `notification-deeplink-v2-ids` | 이관된 알림 deeplink와 v2가 새로 만드는 딥링크의 id가 v2 숫자 PK | PR #90 |
| `v1-friend-link` | v1이 발급한 친구 초대 링크를 v2가 받지 않는다 | PR #91 |
| `custom-theme-color-out-of-range` | 색이 적은 사용자 테마 시간표에서 팔레트 크기보다 큰 번호의 강의가 이관 뒤 첫 색으로 바뀐다(v1 colorIndex 5·3 → v2 colorIndex 0 + `#222222`) | migration `TimetableStep.kt` 236-247, v1compat `LegacyTimetableDtos.kt` 16-24 |
| `web-pc-undefined-instructor` | 빈 강사를 v2가 생략해 PC 웹 검색 목록에 "undefined / 2학점"이 보인다 | `main-lecture-listitem/index.presenter.ts` 113 |
| `masked-email-reset-silent` | PC 웹이 마스킹된 이메일로 재설정 메일을 요청하면 v1은 400 40021(앱 업데이트 안내), v2는 200을 주고 메일을 보내지 않는다 | `V1CompatAuthController.kt` 128-134 |
| `unverified-email-reset-silent` | 인증하지 않은 이메일로 재설정 메일을 요청하면(Android·iOS 비밀번호 재설정) v1은 404 16388로 막아 앱이 오류를 보여 줬고, v2는 200을 주고 메일을 보내지 않는다. 앱은 코드 입력 화면에서 오지 않는 코드를 기다린다 | `PasswordResetService.requestReset`(인증된 이메일만 찾는다), Android E2E |

### 외부 덤프로 전수 검사

```bash
./gradlew cutoverTest -Dcutover.source.mongo-archive=/path/snutt.archive.gz -Dcutover.source.ev-dump=/path/snutt-ev.sql [-Dcutover.snapshot.max-users=N]
```

덤프를 주면 `CutoverReplayTest`는 건너뛰고 `CutoverSnapshotTest`가 돈다. 컷오버 뒤 덤프의 활성 사용자(구 토큰이 하나뿐인 사용자) 모두에 대해 `GET /v1/tables/recent`와 그 사용자의 모든 시간표를 Android 3.13.2, iOS 3.11.0 매니페스트 규칙과 iOS 4.3.3 OpenAPI 문서로 본다. 시간표 하나라도 디코딩에 실패하면 그 사용자는 Android에서 로그아웃되므로 표본이 아니라 전수로 본다. 결과는 `cutover-state/snapshot-<runId>.md`이고, 덤프에는 v1 응답이 없어 v1에서도 같았던 위반을 가리지 않는다. parity 시드를 같은 형식의 덤프로 내보내 이 경로를 돌려 봤다. 시드의 직접 만든 강의 하나(학점 없음)가 iOS 3.11.0 규칙에 걸리는데, v1 응답에도 학점이 없는 기존 데이터 문제다.

## 클라이언트 매니페스트

[`cutover/clients/`](../parity/src/test/resources/cutover/clients/)의 YAML 하나가 클라이언트 버전 하나다. 형식은 같은 폴더의 README.md에 있다. 클라이언트 소스의 고정 ref에서 뽑았고 `source.ref`, 엔드포인트마다 `source`(파일:줄)가 있다.

| 파일 | 클라이언트 | ref |
|---|---|---|
| `android-3.13.2.yml`, `android-3.13.3-rc.yml` | snutt-android | 3.13.2 릴리스 커밋, 3.13.3-rc |
| `ios-4.3.3.yml` | snutt-ios(OpenAPI `openapi/ios-4.3.3.json`) | `appstore/v4.3.3-fix-kakao-login` |
| `ios-4.4.0-beta.yml` | snutt-ios(+ EV 클라이언트 `openapi/ios-4.4.0-beta-ev.json`, base `/v1/ev-service`) | `testflight/dev/v4.4.0-evaluations-3` |
| `ios-3.11.0.yml` | snutt-ios `SNUTT-2022` Router | `appstore/v3.11.0-release.4` |
| `web-pc.yml`, `web-theme-market.yml`, `rn-friends.yml` | snutt-frontend(웹 클라이언트, 테마 마켓, 친구 RN 번들) | 파일의 `source.ref` |
| `web-ev.yml` | snutt-ev-web | 파일의 `source.ref` |

### 클라이언트 버전 더하기

1. 클라이언트 레포의 해당 태그·커밋에서 API 정의(Retrofit 인터페이스, OpenAPI 문서와 그 호출부, Router, API 함수)와 응답 DTO를 읽어 README 형식의 YAML을 만든다. 헤더는 그 클라이언트가 실제로 붙이는 이름과 값 그대로, 로그인 전 토큰 헤더 처리(`tokenWhenLoggedOut`)도 적는다.
2. 디코더가 예외를 던지는 것만 `response.fields`에 적는다(필수 필드, 모르는 값에 예외를 던지는 enum, 날짜 파싱 형식). TypeScript 타입처럼 런타임에 검사하지 않는 것은 적지 않는다.
3. iOS 4.x처럼 OpenAPI 생성 타입으로 디코딩하는 클라이언트는 그 문서를 `openapi/`에 두고 `spec`으로 가리킨다. 엔드포인트 `name`은 operationId와 같아야 한다.
4. `ClientManifest.files`에 파일 이름을 더한다.
5. 경로 변수 값은 `ReplayValues.resolve`가 페르소나에서 고른다. 새 변수 이름이 나오면 거기에 더한다. 값을 고를 수 없는 요청은 그 페르소나에서 건너뛴다.

## 클라이언트 E2E

실제 클라이언트를 lab에 붙여 같은 세 단계를 돈다. 자세한 것은 각 README에 있고, 여기서는 공통 규칙만 적는다.

- 같은 lab(앞단 `:18080`, 제어 `:18081`)을 쓴다. 웹은 `http://localhost:18080`, Android 에뮬레이터는 `http://10.0.2.2:18080`.
- 단계마다 `POST /traffic/mark`로 시작 표시를 남기고 판정은 `GET /traffic/summary?client=…&phase=…&since=<그 표시>`로 그 실행의 요청만 센다. v2에서 5xx, 404·405, errcode 8192~8194는 실패, v1·down은 기록만 한다.
- 페르소나를 나눠 쓴다: 웹은 `webrich`·`newbie`·`kakao`·`multi`·`friend`·`unverified`·`admin`, Android는 `rich`와 나머지(newbie·multi·friend·unverified를 생존 확인과 읽기에만, 새 흐름은 그 자리에서 가입한 계정으로), iOS는 자기 묶음 `iosrich`… (스크립트는 역할 이름을 쓰고 `PERSONA_PREFIX=ios`를 붙여 찾는다). iOS는 Android와 같은 test case를 같은 순서로 돌고, 소셜 전용 페르소나가 맡던 친구 요청 거절과 v1 카카오 초대 링크는 `iosnewbie`가, 새 흐름(가입·비밀번호 변경·탈퇴)은 그 시뮬레이터에서 가입한 계정이 한다(`cutover/ios/README.md` "검증하지 않은 범위").
- 웹뷰: 웹 빌드는 브라우저 쪽 API 주소(`LAB_API_URL`, `http://localhost:18080`)를 굽는다. Android 에뮬레이터는 `adb reverse`로 자기 localhost의 15174(강의평)·15175(테마 마켓)·18080을 호스트로 잇고, 앱의 `review_base_url`·`theme_market_base_url`을 `http://localhost:15174`·`http://localhost:15175/download`로 빌드한다. 그래서 빌드 하나를 데스크톱 Playwright와 에뮬레이터 WebView가 같이 쓴다. 앱은 연 웹뷰마다 `x-access-token`·`x-access-apikey` 쿠키를 심고 웹은 그 쿠키로 API를 부른다(Next SSR은 호스트에서 같은 주소로).
- iOS는 맥이 필요하다. 같은 포트와 `since=`를 쓰고, 앱이 https만 부르므로 맥의 Caddy가 TLS를 받아 lab으로 넘긴다(`cutover/ios/README.md`). 시뮬레이터 웹뷰 플로는 run-all에서 돌리지 않는다(https 페이지가 http lab API를 부르면 WKWebView가 막는다).

## 한 번에 돌리기

```bash
cutover/run-all.sh                      # CLIENTS="web android"(기본, 고를 수 있는 것: web android ios), ANDROID_VERSION=3.13.3-rc.2, KEEP_RUNNING=1, FRESH_LAB=0
node cutover/dashboard/server.mjs       # 또는 대시보드 "시험 1회 흐름" 탭의 "시험 실행"에서 환경을 골라 띄우고 멈춘다
```

리눅스와 맥에서 돈다. iOS는 맥에서만 고를 수 있다. 맥에서 Android는 arm64-v8a 에뮬레이터 이미지를 쓴다.

0. 고른 환경에 필요한 명령(docker, java, jq, fnm, adb, emulator, maestro, xcrun, caddy 등)이 있는지 보고 없으면 인프라 오류로 끝낸다.
1. lab을 띄운다(`:parity:cutoverLab`). 이미 떠 있으면 처음 상태로 다시 시드한다(`/reset`, `FRESH_LAB=0`이면 v1일 때 그대로 쓴다).
2. 없거나 맞지 않는 빌드를 만든다: 웹 세 앱(`cutover/web/build/build.sh <app> lab`, API 주소·키가 lab과 다르면 다시, Android만 골라도 웹뷰 둘은 만든다), Android APK(`api_server`가 다르면 다시), iOS 앱(`cutover/ios/.build`, 태그·lab API 키가 다르면 다시).
3. 강의평(15174)·테마 마켓(15175) 서버를 띄우고 에뮬레이터를 켠다(`REUSE_SERVERS=1`로 Playwright가 같은 서버를 쓴다).
4. pre(v1): 웹 → Android → iOS. down(503): 웹 → Android(모드 503·refused·reset을 차례로 보고 down에서 끝낸다) → iOS(같은 모드를 iosrich로 차례로 보고 down(503)에서 끝낸다). 컷오버(`POST /phase/v2`, 실제 이관). post(v2): Android → iOS → 웹. 같은 사용자를 바꾸는 단계가 겹치지 않는 순서다.
5. 모든 리포트를 `cutover-state/run-all/<시각>-<머신>/`에 모으고 `summary.md`를 만든다. iOS 결과는 `ios/`(시뮬레이터는 페르소나마다 하나, 회차마다 새로 만든다).

대시보드에서 띄운 실행은 `<시각>/runner.json`(pid, 고른 환경)과 `console.log`를 남긴다. "중지"는 그 프로세스 그룹에 SIGTERM을 보내고, run-all.sh는 정리(에뮬레이터·TLS 프록시·lab 끄기, `KEEP_RUNNING=1`이면 두기) 뒤 종료 코드 2로 끝난다. 실행을 바꾸는 API는 대시보드를 띄운 머신에서 온 요청만 받는다.

종료 코드: 0 = 사람이 상태를 정하지 않은 FAIL이 없다, 1 = 그런 FAIL이 있다(`node cutover/dashboard/server.mjs --check <시각>`이 정한다), 2 = 인프라 오류(lab, 빌드, 서버, 에뮬레이터, 이관).

### 선택 실행

실패하거나 돌지 않은 test case 몇 개만 다시 볼 때 쓴다. 전체(약 1시간) 대신 고른 것과 그것이 기대는 준비만 돈다.

```bash
ONLY_FILE=ids.txt cutover/run-all.sh       # 대시보드 test case id 를 한 줄에 하나씩
ONLY="$(printf '%s\n' 'android:post:timetable_theme_drawer' 'web:traffic:theme-market:post-survival')" cutover/run-all.sh
```

id는 대시보드 test case id다(`web:<spec 경로>:<테스트 이름>`, `web:traffic:<앱>:<단계>`, `android:<구간>:<플로>`, `android:<구간>:check:<스크립트 판정>`, `android:<구간>:traffic/<단계>`). 웹 테스트 이름에 쉼표가 있어 쉼표가 아니라 줄로 나눈다. 대시보드 2단계 카드의 "실패·미실행만 다시 돌리기"도 같은 것을 띄운다.

- lab은 전체 실행처럼 처음 상태로 다시 시드하고 phase도 같은 순서(v1 → down(503) → 이관 → v2)로 바꾼다. 시드 lab, 기본 흐름(`CUTOVER_FLOW=down`)에서만 돈다.
- 고른 것이 없는 클라이언트는 붙이지 않는다(웹만 고르면 에뮬레이터를 켜지 않는다).
- 웹: 고른 테스트가 있는 앱의 pre 스펙 전체(post·down 스펙이 그 상태와 기준 화면을 읽는다), 그다음 고른 테스트만(Playwright `--grep`). 트래픽 판정(`web:traffic:…`)을 고르면 그 앱·단계의 화면 스펙 전체를 돈다(그 구간 요청을 다 봐야 판정이 뜻이 있다). 화면 스펙 일부만 돈 단계의 트래픽 판정도 `stage.mjs` 가 같이 내지만 고르지 않은 것이라 판정에 넣지 않는다.
- Android(`run-cutover.sh` 의 `ANDROID_ONLY`): pre는 고른 플로가 쓰는 페르소나만 로그인·데이터 만들기·보관한다(rich는 늘. 친구·연동 플로는 그 상대 페르소나도). 기준 스크린샷·웹뷰·알림함 기준선은 그것을 쓰는 것을 골랐을 때만. 생존 확인을 고르지 않았으면 pre 보관본을 post 보관본으로 쓴다(기능 워크는 보관본을 되돌린 뒤 콜드 스타트로 시작한다). 기능 워크는 고른 플로와 앞 플로(`only_deps`: 예를 들어 `timetable_delete` 는 이름 변경·복사·만들기, `friends_decline` 은 친구 요청·닉네임 변경)만, 서랍 행 동작은 그 플로의 서랍 열기·행 찾기만 돈다. pre·down 플로, 생존 확인(`post_survival`, `post_resume`, `snapshots`), 트래픽 판정, 링크(`expect`), 스크립트 판정을 고르면 그 하위 단계를 통째로 돈다. 하위 단계 일부만 돌면 그 단계 트래픽 판정은 하지 않는다.
- down: 고른 down test case 가 없으면 건너뛴다. Android 생존 확인(`post_resume`)을 고르면 모드 실험 없이 생존 확인용 인스턴스만 넘긴다.
- 못 도는 것은 이유와 함께 SKIP 한다: iOS(전체 실행으로), 운영 덤프 전용(`android:post:post_expect_logout`), 단계적 컷오버 전용(`android:freeze:…`), 1·3단계.
- 회차 디렉터리에 `only.txt`(고른 id), `only-skipped.tsv`(id, 이유)를 남기고 run.log 와 summary.md "선택 실행" 절에 적는다. 대시보드에서 띄우면 `runner.json` 의 `only` 에도 남는다. 대시보드는 고르지 않은 2단계 test case 를 "고르지 않음"으로 흐리게 보이고 집계·`--check`(종료 코드)에서 뺀다.

### 운영 덤프 모드

```bash
DUMP_DIR=/path/to/dump CLIENTS=android cutover/run-all.sh   # <dir>/snutt.archive.gz, <dir>/snutt-ev.sql.gz
DUMP_PERSONAS="dump-local-android dump-heavy dump-guest"     # 바꿀 때(기본은 아래 8명)
```

`DUMP_DIR`를 주면 시드 대신 운영 덤프로 lab을 띄워(위 "외부 덤프") 같은 순서를 돈다. 달라지는 것:

- lab: 떠 있는 lab이 시드 lab(rich가 있다)이면 내리고 덤프로 다시 띄운다. 덤프 lab이 떠 있으면 시드 lab과 같은 `FRESH_LAB` 규칙으로 처음 상태로 되돌린다(`/reset`이 덤프를 다시 복원하고 페르소나를 다시 고른다). 떠 있는 덤프 lab이 같은 덤프인지는 보지 않는다. 반대로 덤프 없이 돌리는데 덤프 lab이 떠 있으면 내리고 시드로 띄운다. 기동은 `LAB_START_TIMEOUT`(덤프 모드 기본 1800초), 컷오버는 `LAB_CUTOVER_TIMEOUT`(덤프 모드 기본 3600초)까지 기다린다. 힙 같은 lab 설정은 `LAB_ARGS`에 더 준다(`-Dcutover.heap=…`).
- 웹·iOS: 시드 페르소나 로그인에 묶여 있어 돌지 않는다. 골라도 `skipped.tsv`에 남기고 summary.md 단계 표에 SKIP으로 적는다(FAIL이 아니다). Android를 고르지 않으면 lab 기동과 컷오버(이관 시간, 해소 건수)만 잰다.
- Android: `DUMP_PERSONAS`(기본 `dump-local-android dump-kakao-android dump-google-android dump-heavy dump-extreme dump-multi-auth dump-unverified dump-guest`) 중 lab에 있는 페르소나를 토큰 주입으로 띄운다. pre(v1) → 컷오버 → post-survival이고, down(rich 전용)은 SKIP, 기능 워크·링크·새 흐름은 돌리지 않는다. 웹뷰 빌드와 웹뷰 서버도 띄우지 않는다. `ids.legacyTokenMigrated == false`인 페르소나(`dump-guest`)는 로그아웃이 기대값이다(위 "Android 생존 확인").
- 회차 디렉터리에 `dump-personas.json`(이름, 선정 설명, 기대), `dump-profile.md`(분포 리포트 복사본, 집계값), `migration-report.json`(이관 시간과 `resolutions`)을 남긴다. summary.md에 "운영 덤프" 절(페르소나별 기대, pre, post 결과)과 이관 시간·해소 건수가 붙는다. 토큰·이메일·닉네임·시간표 제목은 회차 디렉터리의 이 파일들에 남기지 않는다(스크린샷, logcat, 트래픽 기록, `android/lab.log`에는 있다).
- `KEEP_RUNNING=1`이 아니면 끝날 때 lab을 내린다. 이미 떠 있던 덤프 lab을 다시 시드해 썼어도 내린다(덤프가 컨테이너에 남지 않게).

대시보드 "시험 실행"에서 "운영 덤프로 실행"을 고르면 같은 것을 띄운다(아래 "대시보드"). 메모리: lab, 에뮬레이터(2GB), Next 서버 둘, Playwright Chromium으로 약 8GB. lab은 Gradle 데몬 아래에서 돌아 메모리가 모자라면 데몬째 죽는다(그때는 `infra-errors.txt`).

### 요약 읽기

`summary.md`:

- 단계 표: 클라이언트·단계별 종료 코드와 시간. 웹은 통과·실패 테스트 수.
- 실패 표: 실패를 분류하지 않고 한 줄씩 적는다. Android 트래픽은 post 단계의 이상 응답 줄(경로 템플릿, 상태, errcode)도 적는다.
- 상태를 정하지 않은 FAIL: 그 회차의 2단계 test case 중 사람이 상태를 정하지 않은 FAIL 목록.
- v1 기준선에서도 같은 앱 동작: Android가 pre(v1)에서 같은 확인을 돌려 v1에서도 실패한 것(서버와 무관).
- 자세한 증거: 웹 `web/<stage>/<앱>/ui/html/index.html`, Android `android/`(`cutover/android/scripts/summarize.sh`), 트래픽 증거 `android/traffic/<stage>.evidence.jsonl`.

결과는 대시보드(`node cutover/dashboard/server.mjs`, http://localhost:18095)에서도 볼 수 있다. 실행 중에는 에뮬레이터 화면과 웹 테스트가 보는 페이지가 실시간으로 뜬다. 운영 덤프로 돌리려면 "시험 1회 흐름" 탭의 "시험 실행"에서 데이터를 "운영 덤프로 실행"으로 바꾸고 덤프 디렉터리를 적는다(기본값은 대시보드를 띄울 때의 `SNUTT_DUMP_DIR`). 웹·iOS는 고를 수 없게 된다. 덤프 lab이 떠 있거나 덤프 회차를 고르면 "운영 덤프 lab" 표시, dump 페르소나의 이름·선정 설명·기대, 분포 리포트 링크가 보인다. 토큰·이메일·닉네임·시간표 제목은 대시보드 API가 내지 않는다.

새 실패가 나오면 v1에서도 같은지(fresh lab, pre 단계) 먼저 본다. 원인을 찾았으면 대시보드에서 그 test case의 상태를 정한다. 서버 동작이 v1과 다르면 `BrowserCases`나 `CutoverKnownFailureTest`에 재현을 더한다. 앱 자체 동작이면 그 클라이언트 README에 적는다.

## 실행 기록

2026-12-14, `cutover/run-all.sh`(Android 3.13.2, 웹 세 앱): `cutover/out/run-all/20261214-061949/summary.md`. 실패 18건(당시 하네스는 known-failures.yml로 이 실패들을 모두 알려진 것으로 보고 종료 코드 0을 냈다. 그 목록은 이후 지웠다).
Android: 9개 페르소나(로컬 5, 소셜 전용 4)가 컷오버를 넘어 콜드 스타트로 홈에 남고 저장된 토큰이 v1 토큰과 같았다. 컷오버 전부터 백그라운드에 있던 프로세스도 재개해 그대로 썼다.
기능 워크, 웹뷰(강의평 탭, 강의평 시트, 테마 마켓에서 담은 테마가 네이티브 목록에 보임), 링크, 새 흐름은 위 재현 테스트가 보는 차이 말고 통과했다.
down에서는 세 방식 모두 재개는 로그인을 유지하고 콜드 스타트는 5초 안에 로그아웃(저장된 토큰 삭제)했다. 3.13.3-rc.2는 통합 전 별도 실행에서 3.13.2와 같았다(cutover/android/README.md).
replay: 당시 `cutoverTest` 25 통과, 1 건너뜀(목록이 차이를 걸러 준 결과다. 목록을 지운 지금은 차이가 있는 클라이언트마다 실패한다), `cutoverKnownFailureTest` 9개가 모두 실패한다.

## 3단계 자유 사용 시험

1·2단계 스크립트가 정한 흐름 밖에서 컷오버 뒤 v2에 붙은 Android 앱을 쓴다. 앱을 쓰는 것은 agent(skill [`/cutover-explore`](../.claude/skills/cutover-explore/SKILL.md))지만, 기록과 판정은 스크립트가 한다.

```bash
cutover/explore/explore.sh start rich 25        # 랩 v2, 앱 확인 → 트래픽 표시 explore-<시각>, logcat 비우기
cutover/explore/explore.sh note '<해 본 것>' '<본 것>' [스크린샷 이름]
cutover/explore/explore.sh finish               # 0 = PASS, 1 = FAIL, 2 = 판정할 수 없음
```

판정: 표시 뒤 `android/*` 클라이언트 요청의 5xx, 404/405, 인증 errcode(8192~8194) 중 `cutover/android/traffic-allowlist.tsv` 밖의 것이 하나라도 있거나, logcat에 앱의 `FATAL EXCEPTION`이나 ANR이 있으면 FAIL이다. 그 밖의 4xx는 기록만 한다. 결과는 `cutover-state/explore/<시각>/`(`session.json`, `actions.jsonl`, `result.json`, `traffic-summary.json`, `logcat.txt`, `shots/`)에 남고 대시보드 test case `l3:android`에 보인다. 웹뷰 안의 요청(`web:` 클라이언트)은 판정에 넣지 않는다.

### explore.sh 전 수동 기록

2026-12-14, 3.13.2, rich, 약 25분. 판정은 lab 트래픽 요약(`since=android-explore-1`)과 logcat 크래시만 썼다.

| 해 본 것 | 결과 |
|---|---|
| 강의 상세에서 리마인더 바꾸기, 강의계획서(외부 브라우저), 강의 색 바꾸기(SNUTT 7) | 200 |
| 검색 결과에서 관심강좌 담기, 빈자리 알림 신청, 자세히, 강의평 | 200 |
| 개발자 괴롭히기(피드백 보내기) | 200, lab `GET /feedback`에 GitHub 이슈가 잡혔다 |
| 시간표 설정 토글, 화면 모드(다크 ↔ 라이트), 오픈소스 라이선스 | 요청 없음 또는 200 |
| v1 일기장 딥링크 푸시로 일기 쓰기 → 질문 → 제출 | `POST /v1/diary` 400 40028 "오늘 이미 강의 일기장을 작성했습니다". fresh lab의 v1도 같은 응답이라 회귀가 아니다(시드가 같은 날 같은 강의 일기를 썼다). 앱은 오류를 보이지 않고 화면에 머문다 |
| 빈자리 알림 편집 → 선택 삭제, 관심강좌 목록 | 200 |
| 친구 이름 설정 | 200 |
| 서랍에서 현재가 아닌 시간표의 "시간표 테마 설정" | 요청 없음(앱이 현재 시간표만 허용) |

5xx·404/405·인증 오류·크래시 0건. 탐색 중 lab 경로 템플릿이 `/v1/vacancy-notifications/lectures`를 `/v1/{token}/lectures`로 접는 것을 찾아 고쳤다.
같은 실행에서 웹 E2E의 트래픽 판정에 걸린 `GET /v1/tables/{oid}` 404(삭제한 시간표를 PC 웹이 다시 읽음)도 v1에서 같은 404였다. 웹 스위트는 이미 그 요청을 예상 실패로 등록하고 있었는데 실제 경로와 템플릿을 비교해 빼지 못했다(고쳤다).

## 한계

- v1 단계의 소셜 로그인은 실제 제공자를 부르므로 lab에서 할 수 없다. v2 단계만 stub으로 본다.
- lab의 v2는 v1 snutt와 같은 Valkey의 같은 db(0)를 쓴다. 운영 OCI Vault(`snutt-timetable-*`, `snutt-v2-*`)가 둘 다 `snutt-valkey` db 0을 가리키는 데 맞췄다. snutt-ev는 운영에서도 db 0이지만 lab에서는 parity와 같이 db 1에 둔다.
- 시각은 실제 시각이다. 수강편람 동기화 배치, 빈자리 배치는 돌지 않는다(트리거로 같은 모양의 알림·푸시만 만든다).
- iOS 4.x OpenAPI 검사는 `$ref`, `allOf`/`oneOf`/`anyOf`, `required`, 타입, 문자열 enum, `date-time`만 본다.
