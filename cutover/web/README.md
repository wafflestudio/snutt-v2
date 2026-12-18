# 컷오버 E2E: 웹 클라이언트

지금 운영에 배포된 웹 클라이언트 세 개가 v1 → (이관 중단) → v2 컷오버를 넘어도 계속 동작하는지 본다.
같은 브라우저 상태(토큰·쿠키)를 단계 사이에 넘겨서, "이미 로그인해 있던 사용자"가 다시 로그인하지 않고도 쓸 수 있는지가 핵심이다.

| 앱 | 배포 ref (`build/refs.sh`) | 포트 | 흉내 내는 환경 |
|---|---|---|---|
| PC 웹 `apps/snutt-webclient` | `snutt-webclient-prod-26.11.28-1` | 15173 | 데스크톱 Chrome |
| 강의평 웹뷰 `snutt-ev-web` | `prod/26.10.15-1` | 15174 | Android/iOS 앱 웹뷰 (쿠키·브릿지·`changeTheme`) |
| 테마 마켓 `apps/theme-market` | `theme-market-prod-26.11.08.1` | 15175 | Android/iOS 앱 웹뷰 (쿠키·`changeTheme`) |

## 준비

- `fnm` 에 Node 20, 22 (빌드는 운영과 같은 메이저로 한다: PC 웹·강의평 22, 테마 마켓 20)
- `npm ci && npx playwright install chromium`
- 원본 저장소: 기본은 GitHub. 로컬 클론을 쓰려면 `SNUTT_FRONTEND_REPO`, `SNUTT_EV_WEB_REPO` 에 경로를 준다.

## 빌드

```sh
bash build/build.sh all lab    # 랩용. 랩이 떠 있어야 한다(API 키를 /status 에서 읽는다). 또는 LAB_API_KEY=... 를 준다
bash build/build.sh all mock   # 앱 자체 mock 모드 (PC 웹 build:mock, 강의평 APP_ENV=test, 테마 마켓은 로컬 스텁)
```

- 배포 workflow/Dockerfile 과 같은 명령으로 프로덕션 빌드한다. 바꾸는 것은 API 주소(`LAB_API_URL`, 기본 `http://localhost:18080`)와 API 키뿐이다.
- Truffle(에러 수집): 강의평은 `NEXT_PUBLIC_ENABLE_TRUFFLE=false`, PC 웹은 키 없이 빌드하고 테스트가 `truffle-api.wafflestudio.com` 요청을 막아 건수만 센다.
- 소스와 산출물은 `.build/`(git 제외). 무엇을 빌드했는지는 `.build/out/<app>-<lab|mock>.json` (ref, 커밋, Node, API 주소, API 키 해시).
- 빌드 하나씩 순서대로 돈다. 강의평 빌드가 가장 무겁다(메모리 1~2GB).

## 띄우기

`node build/serve.mjs <webclient|ev-web|theme-market> <lab|mock>` 로 하나씩 띄울 수 있지만, 단계 명령이 Playwright `webServer` 로 알아서 띄우고 끝나면 내린다.
`cutover/run-all.sh` 는 Android 앱 웹뷰도 같은 서버를 쓰게 강의평·테마 마켓을 먼저 띄우고 `REUSE_SERVERS=1` 로 Playwright 가 그 서버를 쓰게 한다.
PC 웹은 S3/CloudFront 처럼 정적 파일 + SPA 폴백, 두 Next 앱은 `next start` 다.
Next 의 SSR 요청에는 `build/ssr-tag.cjs` 가 `x-cutover-client: ev-web-ssr|theme-market-ssr` 헤더를 붙인다(앱 소스는 그대로).

## 단계와 랩 phase

랩 주소는 환경변수로 준다(기본 `LAB_API_URL=http://localhost:18080`, `LAB_CONTROL_URL=http://127.0.0.1:18081`). 빌드할 때와 같은 `LAB_API_URL` 이어야 한다.

| 순서 | 랩 | 명령 | 하는 일 |
|---|---|---|---|
| 0 | `POST /reset` | | 새 v1 + 시드 |
| 1 | phase `v1` | `npm run stage:pre` | UI 로 로그인(웹뷰는 네이티브처럼 `login_local` 후 쿠키), 데이터 생성, 기준 글자·스크린샷, storage state 저장 |
| 2 | `POST /phase/down` | `npm run stage:down` | 저장된 상태로 다시 열고 보이는 화면을 기록. 토큰을 잃지 않는지만 판정 |
| 3 | `POST /phase/v2` | `npm run stage:post` | Android·iOS 와 같은 하위 단계를 차례로 돈다(하나만: `npm run stage:post-survival` 등). post-survival: 다시 로그인하지 않고 상태 복원 → 로그인 유지·기준 화면 일치. post-features: 만든 데이터 확인·수정·삭제, 기능 한 바퀴. post-links: 웹에는 없다(건너뜀). post-fresh: 새 흐름(탈퇴, 로그인, 가입, 찾기, 변경). 하위 단계마다 트래픽 판정 |

- 단계 명령은 랩 phase 와 빌드에 넣은 API 키가 맞는지 먼저 확인한다(`FORCE=1` 로 phase 확인만 건너뜀). 화면 스펙이 끝나면 트래픽 판정을 따로 한 번 더 돈다.
- 메모리가 빠듯하면 앱 하나씩 돈다. `stage:pre` 는 `.state/` 를 지우므로 두 번째 앱부터 `KEEP_STATE=1`:

```sh
APPS=webclient npm run stage:pre
KEEP_STATE=1 APPS=ev-web npm run stage:pre
KEEP_STATE=1 APPS=theme-market npm run stage:pre
# down, post 도 APPS 를 바꿔 가며 (상태를 지우지 않는다)
```

- 페르소나 데이터를 바꾸므로(비밀번호 변경, 탈퇴, 강의평 등) pre→post 한 번마다 랩을 `/reset` 한다.
- 랩의 `/traffic/summary` 에는 시간 범위 필터가 없고 `/reset` 이 기록을 비우지 않는다. 같은 랩 프로세스에서 cycle 을 여러 번 돌면 앞 cycle 의 같은 phase 기록이 트래픽 판정에 섞인다. 깨끗한 판정이 필요하면 랩을 새로 띄운다.
- `npm run mock`: mock 빌드에 대해 셀렉터·흐름만 확인한다(`mock/`). 랩 없이 돈다.

## 판정

1. 화면 단언 (로그인 상태, "인증정보가 올바르지 않아요" 대화상자 없음, 첫 화면 스피너에서 멈추지 않음, 만든 데이터 존재 등)
2. 기준 비교: pre 에서 `.state/text`, `.state/shots` 에 남긴 글자·스크린샷과 post 가 같아야 한다(픽셀 차이 0). 시간에 따라 바뀌는 화면은 기준으로 삼지 않는다.
3. 브라우저가 받은 응답: post 에서 5xx, 404/405, errcode 8192~8194 가 하나라도 있으면 실패. Truffle 로 보내려던 이벤트도 0 이어야 한다.
4. 랩 트래픽 분석(`tests/traffic`): post 는 클라이언트별(브라우저 + SSR) 5xx, 404/405, 인증 errcode 0건. pre·down 은 기록만.
   스펙이 일부러 낸 실패(탈퇴 계정·옛 비밀번호 로그인)는 `diag.expectFailure` 로 등록되어 `.state/expected/<stage>-<앱 묶음>.json` 을 거쳐 같은 건수만 빠진다.

## 리포트 읽기

- `reports/<stage>/<앱 묶음>/run.json`: 빌드 ref·커밋, 랩 주소·phase, 시작/끝, 종료 코드.
- `reports/<stage>/<앱 묶음>/ui/html/index.html`: 화면 스펙. 테스트마다 `diagnostics.json`(콘솔 오류, 실패한 요청, 4xx/5xx 응답 본문, Truffle 이벤트), 기준 글자·스크린샷, 실패 시 trace.
- `reports/<stage>/<앱 묶음>/traffic/html/index.html`: 트래픽 판정. 랩이 준 원본 JSON 이 붙고, 요약은 annotation 에 있다.
- down 단계는 `down-*.png`, `down-*-observed.json`(응답 코드, 랜딩/스피너/닫기 버튼 여부, 브릿지 메시지)을 본다.

## 랩과의 연결

랩 접근은 전부 `lib/lab.ts` 에 있다(랩 커밋 990eee22 기준). 경로·JSON 모양이 바뀌면 그 파일만 고친다.

- `GET /status`: `phase`, `apiKeys.{web,android,ios}`, `personas[]`. API 키는 랩을 다시 띄워도 같다. PC 웹·테마 마켓은 `web` 키로 빌드하고, 웹뷰 쿠키에는 `android`/`ios` 키를 넣는다.
- `GET /mail?to=`: `[{seq, at, server, to, subject, html, code}]`. 메일을 부르기 직전의 마지막 `seq` 를 잡아 두고 그 뒤 메일을 기다린다.
- `GET /traffic/summary?phase=&client=&since=`: `since` 는 단계 시작 표시(`web-e2e <stage> start <시각>`)라 그 단계의 요청만 센다. 클라이언트 라벨은 브라우저 요청 `web:http://localhost:<포트>`, Next SSR 요청 `ev-web-ssr`·`theme-market-ssr`, 네이티브 흉내 로그인 `native-emu-<android|ios>`.
- `POST /traffic/mark`: 단계 시작·화면 스펙 끝에 표지를 남긴다.
- 역할 → 페르소나(바꾸려면 `LAB_PERSONAS='{"web-main":"..."}'`):

| 역할 | 페르소나 | 쓰임 |
|---|---|---|
| `web-main` | webrich | PC 웹 주 사용자(로그인 유지). rich 와 같은 시드 데이터. 같은 랩에서 Android 가 rich 를 쓴다 |
| `web-delete` | newbie | 로그인 유지 없이 연 탭, post 에서 탈퇴 |
| `web-social` | kakao | 소셜 전용, 연동 표시·아이디/비밀번호 추가 |
| `web-password` | multi | 아이디 찾기, 비밀번호 재설정·변경 |
| `ev-android` / `ev-ios` | webrich / friend | 강의평 웹뷰 |
| `ev-unverified-android` / `-ios` | unverified / admin | post 에서 이메일 인증 흐름 |
| `tm-android` / `tm-ios` | webrich / friend | 테마 마켓. pre 에서 네이티브처럼 `POST /v1/themes` 로 커스텀 테마를 만들어 게시한다 |

## 알려진 제약

- iOS 웹뷰도 Chromium 에 iPhone 뷰포트·UA 로 흉내 낸다(WKWebView 엔진 차이는 보지 않는다).
- 소셜 로그인 버튼은 실제 제공자 계정이 필요해 다루지 않는다(연동 상태 표시만 본다).
- 강의평 mock 은 배포 ref 의 MSW 핸들러가 빠진 곳(단건 조회·수정·삭제, 검색, 태그)이 있어 mock 스펙이 일부를 직접 채우거나 요청 모양만 본다. 이 부분은 랩에서만 검증된다.
