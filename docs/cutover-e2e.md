# 컷오버 E2E(cutover lab, replay 스위트)

운영 전환은 Mongo 스냅샷을 뜨고 v1을 내린 뒤 `migration`을 돌려(약 30분) 같은 호스트에 v2를 띄우는 순서다. 배포된 앱(Android 3.13.2·3.13.3-rc, iOS 4.3.3·4.4.0 beta·3.11.0, PC 웹, 강의평 웹뷰, 테마 마켓 웹뷰)은 업데이트되지 않고, 저장해 둔 v1 토큰과 캐시한 id로 같은 호스트를 계속 부른다. 여기서 막아야 할 것은 기존 사용자가 로그아웃되거나, 앱이 켜지다 죽거나, 쓰지 못하게 되는 것이다.

이 문서는 그 전환을 재현하는 두 가지를 다룬다.

- cutover lab: 고정 포트 하나 뒤에서 v1 → down → v2를 바꿔 끼우는 오래 떠 있는 환경. 실제 앱(에뮬레이터, 브라우저)을 붙여 UI 테스트를 돈다.
- replay 스위트: 같은 lab을 JVM 안에서 띄워 클라이언트 소스에서 뽑은 요청을 그대로 보내고, 각 클라이언트가 받을 수 있는 응답인지 본다.

둘 다 [parity](parity.md)의 v1 컨테이너(snutt, snutt-ev), 시드, 실제 migration 단계를 그대로 쓴다. 필요한 것도 parity와 같다(Docker, JDK 25, v1 jar 빌드용 GitHub Packages 토큰).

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
| `cutover.out` | `cutover/out` | 트래픽 기록, 로그, 리포트 위치(gitignore) |
| `cutover.heap` | `1536m` | lab JVM 힙(v2가 같은 JVM에서 뜬다) |
| `cutover.source.mongo-archive`, `cutover.source.ev-dump`, `cutover.source.mongo-database` | 없음 | 시드 대신 외부 덤프를 넣는다(아래 "외부 덤프") |

메모리: v1 단계에는 v1 컨테이너 둘(각 `-Xmx384m`), Mongo, MySQL, Valkey 둘, lab JVM이 뜬다. 컷오버 때 v1 컨테이너를 먼저 내리고 v2를 띄운다. Mongo와 v1 Valkey는 이관 원본이라 남는다.

### 단계

| 단계 | 앞단이 하는 일 |
|---|---|
| `v1` | v1 snutt 컨테이너로 넘긴다. 운영 v1처럼 `/v1/ev-service/**`, `/ev-service/**`는 snutt가 snutt-ev로 프록시한다. snutt-ev를 같은 호스트에 직접 노출하는 경로는 운영에도 없다(docs/v1-compat-audit.md "EV") |
| `down` | 서버가 없는 상태. 방식은 셋이다. `UNAVAILABLE_503`: HTTP 503 `text/plain` `no healthy upstream`. `REFUSED`: 포트를 닫아 연결 거부. `RESET`: 연결을 받고 요청을 읽기 전에 RST로 끊는다 |
| `v2` | 이관 뒤 같은 JVM에서 뜬 v2(v1compat 포함)로 넘긴다 |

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
| `POST /reset` | v2를 내리고 DB를 지운 뒤 v1과 시드를 처음부터 다시 띄운다. 트래픽 기록은 새 파일(`traffic-<runId>-reset<n>.jsonl`)로 바뀐다(`/status`의 `trafficLog`) |
| `GET /mail?to=&after=<seq>` | 서버가 보낸 메일(v1·v2). `code`는 본문의 숫자 6자리 |
| `GET /mail/latest-code?to=<email>` | 가장 최근 인증 코드 |
| `GET /push?persona=&server=v1\|v2&after=<seq>` | 서버가 보낸 푸시. `urlScheme`(FCM data의 `url_scheme`), `data`, `raw`(원래 호출 인자) |
| `POST /trigger/notification?persona=&title=&message=&deeplink=&push=true&type=0` | 알림(+푸시). v1은 관리자 API `insert_noti`(deeplink를 주면 서버가 만드는 모양의 알림 문서를 넣고 푸시는 없음), v2는 관리자 API와 같은 `PushService` |
| `POST /trigger/vacancy?persona=` | 빈자리 알림. v1은 배치가 보내므로 알림 문서만, v2는 배치와 같은 메시지 모양으로 `PushService` |
| `POST /trigger/friend-request?from=&to=` | 지금 단계의 서버 API로 친구 요청(받는 사람에게 푸시) |
| `POST /trigger/diary` | 강의 일기장 알림 배치를 지금 돌린다 |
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
  "trafficLog": "…/cutover/out/traffic-<runId>.jsonl"
}
```

apikey는 lab의 v1과 v2가 같은 테스트 비밀키로 검증하는 레거시 apikey(JWT)다. 운영 apikey는 통하지 않으므로 앱 빌드에 이 값을 넣는다.

### 페르소나

parity 시드(수강편람 2025-2학기~2026-2학기, 강의평 데이터, 레거시의 이상한 모양 사용자) 위에 v1 API로 만든다. 로컬 사용자의 토큰은 v1 가입·로그인 응답의 토큰이고, API로 만들 수 없는 것만 v1 문서 모양 그대로 Mongo에 넣는다.

| 이름 | 로그인 | 내용 |
|---|---|---|
| `rich` | `labrich` / `labpass12` | 이메일 인증(v1이 보낸 메일의 코드로), 시간표 5개(2026-2학기 대표 포함, 1학기, 작년, 가입 때 생기는 기본 시간표), 직접 만든 강의, 북마크, 내 테마(시간표에 지정, 공개)와 받은 테마, 빈자리 알림, 강의 일기장, 리마인더, 딥링크가 든 알림 6개, 강의평 2개, 친구 초대 링크 |
| `friend` | `labfriend` / `labpass12` | 이메일 인증, rich와 친구(수락), 대표 시간표, 내 테마(색 3개, `ids.customThemeId`) |
| `newbie` | `labnewbie` / `labpass12` | 가입만 함 |
| `unverified` | `labunverified` / `labpass12` | 이메일을 등록했지만 인증하지 않음 |
| `kakao`, `google`, `apple`, `facebook` | 소셜만 | Mongo에 v1 소셜 가입 문서 모양으로 넣었다. 토큰은 v1과 같은 방식(credential JSON의 HMAC-SHA256)으로 만든 값이다 |
| `multi` | `labmulti` / `labpass12` + 카카오 + 구글 | 로컬 가입 뒤 소셜 필드를 더했다. rich에게 친구 요청(대기), 내 테마(색 3개). 이메일은 인증하지 않았다 |
| `admin` | `labadmin` / `labadmin1` | 관리자. 트리거가 v1 관리자 API를 부를 때 쓴다 |
| `seed-alice` 등 | parity 시드 | `isEmailVerified` 없는 계정(carol), 이메일 없는 Apple 계정(dave), 같은 학기 대표 시간표 둘(dave) 등 레거시 모양(docs/parity.md "시드") |

`socialLoginTokens`는 v2의 소셜 제공자 stub(WireMock)만 받는 가짜 토큰이다. 컷오버 뒤 "다시 로그인"을 API로 볼 때 `POST /v1/auth/login/{kakao,google,facebook,apple}`에 `{"token": …}`으로 보낸다. Apple과 Facebook id token은 lab이 만든 RSA 키로 서명하고 JWKS를 stub한다. v1 단계의 v1은 실제 제공자를 부르므로 통하지 않는다.

### 트래픽 기록

앞단을 지난 요청마다 `cutover/out/traffic-<runId>.jsonl`에 한 줄을 바로 쓴다. 이 기록이 UI 테스트의 판정 기준이다.

- 필드: `seq`(lab 프로세스 안에서 쓴 순서), `ts`(요청을 받은 시각. 줄은 응답을 끝낸 순서로 쓰이므로 줄 순서와 다를 수 있다), `phase`(`v1`/`down`/`v2`), `client`, `method`, `path`, `template`(ObjectId → `{oid}`, 숫자 → `{n}`, 긴 토큰 → `{token}`), `query`, `requestHeaders`(`x-access-token`·`authorization`·`cookie`는 `sha256:` 앞 12자), `requestBody`, `status`, `responseHeaders`(content-type 등), `responseBody`, `responseBodyEncoding`(`text`: UTF-8이고 gzip이면 푼 것, `base64`: 바이너리), `responseBytes`, `errcode`(JSON 바디의 errcode), `durationMs`, `note`(down 응답 방식, 백엔드 연결 실패, CORS preflight).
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

덤프 형식은 [parity.md](parity.md) "외부 데이터로 돌리기"와 같다. 이때는 parity 시드와 lab 페르소나를 넣지 않는다(토큰은 덤프의 credentialHash). 운영 덤프에는 실제 토큰과 개인정보가 있으므로 `cutover/out`을 공유하지 않는다.

## replay 스위트

```bash
./gradlew cutoverTest              # 약 1분 30초. 리포트: cutover/out/replay-<runId>/
./gradlew cutoverKnownFailureTest  # 알려진 v2 결함 재현. 고쳐지기 전까지 실패한다
```

`./gradlew test`에는 들어가지 않는다(태그 `cutover`, `cutover-known-failure`). 스위트는 lab을 JVM 안에서 앞단 `:18180`으로 띄우므로 따로 띄운 lab(`:18080`)과 겹치지 않는다.

### 순서

`CutoverReplayTest`는 한 lab으로 아래를 차례로 돈다.

1. v1: 모든 클라이언트 매니페스트의 GET과 기동 호출을 모든 페르소나로 보내 기준 응답을 남긴다(약 2,600개). v1에서 비밀번호를 바꾸면 이전 토큰이 어떻게 되는지도 남긴다.
2. down: 세 방식마다 각 클라이언트의 기동 호출이 받는 것을 `down-phase.md`에 표로 남긴다. Android 콜드 스타트 로그아웃 위험을 사람이 판단할 입력이다.
3. 컷오버: `POST /phase/v2`와 같은 동작.
4. v2 세션 유지: 1과 같은 요청을 컷오버 전 토큰으로 보낸다. 결함으로 보는 것: 인증 에러(8192~8194, v1과 다를 때), 5xx, v1이 받던 요청의 404·405, 2xx 여부가 v1과 다름, 클라이언트가 성공으로 받지 않는 상태, 매니페스트 `response.fields` 위반, iOS 4.x OpenAPI 문서 위반(required, 타입, enum, 앱의 날짜 파싱 규칙), 앱이 캐시하는 id(시간표, 친구, 테마, 내 정보, 북마크, 알림, 빈자리 알림)의 값·순서가 v1과 다름. 디코더 위반은 v1 응답도 같은 자리에서 같은 규칙을 어기면 v2 문제로 보지 않고 리포트에만 적는다. 정적 페이지가 같은 호스트로 301을 주면 따라간 결과로 본다.
5. 브라우저 E2E가 찾은 차이: 1의 v1 단계에서 rich의 "색 실험" 시간표(받은 테마, 색 2개)에 팔레트 번호 5·3을 주고, 검색 결과, 마스킹된 이메일의 재설정 요청을 v1에서 남긴 뒤 v2와 비교한다(이관된 강의 색, 팔레트보다 큰 색 번호로 바꾸기, 검색 결과의 빈 필드와 `snuttEvLecture`, 강의평 메인 태그, 내 테마의 `publishInfo`, 재설정 메일). 요청은 `BrowserCases`에 있다.
   클라이언트별 함정: Android 콜드 스타트(모든 페르소나의 마지막 시간표와 최근 시간표가 10초 안에 디코딩 가능한 200), PC 웹 수강편람 목록, 테마 마켓의 `users/me` id와 테마 `userId`, 강의평 웹의 EV 강의·강의평·태그 id와 시간표 강의 `evLectureId`.
6. 이어 쓰기: 컷오버 전 시간표·강의·테마·북마크·빈자리 알림·친구·강의평을 옛 경로로 고치고 지운다.
7. 링크: v1이 발급한 친구 초대 링크, 컷오버 전 알림의 딥링크(v1과 같은지, 안의 id가 v1 경로로 열리는지), v2가 만드는 푸시 `url_scheme`과 딥링크, 서버가 주는 URL(약관·개인정보·회원 페이지, 설정, 강의계획서 URL).
8. 새 세션: 로컬 로그인, 가입, 로그아웃, 탈퇴, 비밀번호 변경(이전 토큰의 운명이 v1과 같은지), 아이디 찾기, 비밀번호 재설정, 이메일 인증(잡은 메일의 코드로), 이관된 소셜 사용자의 소셜 로그인.

기동 호출(`startup: true`)의 v2 응답 바디는 `cutover/out/responses/<페르소나>/<클라이언트>/<이름>.json`에 남는다. 실제 클라이언트 디코더(Android Moshi 클래스, Swift 생성 타입)에 넣어 보는 별도 작업의 입력이다.

리포트 `findings.md`는 새 결함, 알려진 결함, 의도한 차이, 단계별 메모를 담고 `findings.json`은 같은 내용을 기계가 읽는 형태로 담는다.

### 알려진 결함

[`cutover/known-failures.yml`](../parity/src/test/resources/cutover/known-failures.yml)에 둔다. 필드는 `id`, `check`·`client`·`request`·`detail`(정규식), `reason`, `ref`, `accepted`다.

- v2 결함(`accepted` 없음): `cutoverTest`는 실패하지 않고 리포트의 "알려진 결함"에 남긴다. 같은 결함을 `CutoverKnownFailureTest`가 목록 없이 재현해 실패한다. 고치면 항목과 재현 테스트를 지운다.
- 의도한 차이(`accepted: true`): parity `allowed-diffs.yml`에 같은 근거로 등록된 것만 둔다. 지금은 친구·북마크·테마 순서, 같은 이름 설정, 검색 결과의 빈 비고·교양 영역 생략, 강의평 없는 강의의 `snuttEvLecture`, 강의평 메인 태그 교양(317), 내 테마의 `publishInfo`다.
- 실제 버그를 `accepted`로 두거나 검사를 느슨하게 해서 통과시키지 않는다.

지금 열려 있는 것:

| id | 내용 | 근거 |
|---|---|---|
| `ios-3.11-unprefixed-paths` | iOS 3.11.0이 `/v1` 없이 부르는 경로(`/course_books`, `/notification`, `/tags/…`, `/search_query`, `/tables/{id}/lecture…`, `/feedback`)를 v1compat이 받지 않아 404 | v1은 모든 컨트롤러를 두 경로에 매핑했다 |
| `ios-3.11-empty-instructor` | 강사가 빈 문자열인 강의를 v2가 `instructor` 없이 내려 iOS 3.11.0이 시간표를 디코딩하지 못한다 | `TimetableDto.swift:34` `let instructor: String` |
| `notification-deeplink-v2-ids` | 이관된 알림 deeplink와 v2가 새로 만드는 딥링크의 id가 v2 숫자 PK | PR #90 |
| `v1-friend-link` | v1이 발급한 친구 초대 링크를 v2가 받지 않는다 | PR #91 |
| `custom-theme-color-out-of-range` | 색이 적은 사용자 테마 시간표에서 팔레트 크기보다 큰 번호의 강의가 이관 뒤 첫 색으로 바뀐다(v1 colorIndex 5·3 → v2 colorIndex 0 + `#222222`) | migration `TimetableStep.kt` 236-247, v1compat `LegacyTimetableDtos.kt` 16-24 |
| `color-index-over-palette` | 그런 시간표에서 colorIndex 9로 색을 바꾸면 v2는 400 40002, v1은 200. PC 웹은 기본 팔레트 1~9를 보여 준다 | `TimetableLectureService.kt` 303 |
| `web-pc-undefined-instructor` | 빈 강사를 v2가 생략해 PC 웹 검색 목록에 "undefined / 2학점"이 보인다 | `main-lecture-listitem/index.presenter.ts` 113 |
| `masked-email-reset-silent` | PC 웹이 마스킹된 이메일로 재설정 메일을 요청하면 v1은 400 40021(앱 업데이트 안내), v2는 200을 주고 메일을 보내지 않는다 | `V1CompatAuthController.kt` 128-134 |

### 외부 덤프로 전수 검사

```bash
./gradlew cutoverTest -Dcutover.source.mongo-archive=/path/snutt.archive.gz -Dcutover.source.ev-dump=/path/snutt-ev.sql [-Dcutover.snapshot.max-users=N]
```

덤프를 주면 `CutoverReplayTest`는 건너뛰고 `CutoverSnapshotTest`가 돈다. 컷오버 뒤 덤프의 활성 사용자(구 토큰이 하나뿐인 사용자) 모두에 대해 `GET /v1/tables/recent`와 그 사용자의 모든 시간표를 Android 3.13.2, iOS 3.11.0 매니페스트 규칙과 iOS 4.3.3 OpenAPI 문서로 본다. 시간표 하나라도 디코딩에 실패하면 그 사용자는 Android에서 로그아웃되므로 표본이 아니라 전수로 본다. 결과는 `cutover/out/snapshot-<runId>.md`이고, 덤프에는 v1 응답이 없어 v1에서도 같았던 위반을 가리지 않는다. parity 시드를 덤프로 내보내(`-Dparity.dump-seed-to`, docs/parity.md) 이 경로를 돌려 봤다. 시드의 직접 만든 강의 하나(학점 없음)가 iOS 3.11.0 규칙에 걸리는데, v1 응답에도 학점이 없는 기존 데이터 문제다.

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

## 한계

- v1 단계의 소셜 로그인은 실제 제공자를 부르므로 lab에서 할 수 없다. v2 단계만 stub으로 본다.
- lab의 v1과 v2는 다른 Redis를 쓴다. 운영에서 두 서버가 같은 Redis를 쓰는지는 레포로 확인하지 못했다(친구 초대 링크, PR #91과 관련).
- 시각은 실제 시각이다. 수강편람 동기화 배치, 빈자리 배치는 돌지 않는다(트리거로 같은 모양의 알림·푸시만 만든다).
- iOS 4.x OpenAPI 검사는 `$ref`, `allOf`/`oneOf`/`anyOf`, `required`, 타입, 문자열 enum, `date-time`만 본다.
