# iOS 컷오버 E2E

출시된 iOS 앱(4.3.3, App Store)을 그대로 빌드해 시뮬레이터에 한 번 설치하고, 컷오버 랩이 백엔드를 v1 → down → v2(실제 이관)로 바꾸는 동안 다시 설치하지 않은 채 세 단계를 돈다. 가장 나쁜 결과인 기존 사용자의 강제 로그아웃, 크래시, 막힘을 잡는 것이 목적이다.

**이 디렉터리의 코드는 맥 없이 리눅스에서 앱 소스를 읽고 작성했다. 한 번도 빌드하거나 실행하지 않았다.** Maestro 플로 106개는 Maestro 2.13.0 `check-syntax` 를 통과했고 `lab.sh` 는 떠 있는 랩에 읽기 명령만, `check-traffic.sh`, `compare-screenshots.sh` 는 리눅스에서 가짜 랩 응답과 합성 이미지로만 돌려 봤다. 나머지는 아래 체크리스트로 맥에서 확인해야 한다.

## 구성

| 경로 | 내용 |
|---|---|
| `scripts/build-app.sh` | 출시 태그를 설정만 바꿔 시뮬레이터용 `SNUTT.app` 빌드 |
| `scripts/tls-proxy.sh` | 테스트 CA, Caddy TLS 종단 프록시, 시뮬레이터 CA 설치 |
| `scripts/sim.sh` | 페르소나별 시뮬레이터 생성, 언어 고정, 1회 설치 |
| `scripts/lab.sh` | 랩 제어 API 어댑터. 랩 JSON 모양은 이 파일에만 있다 |
| `scripts/run-cutover.sh` | 전체 순서(pre → down → post) 드라이버. Android `run-cutover.sh` 와 같은 test case 를 같은 순서로 돈다 |
| `scripts/run-post-features.sh` | post 의 기능 워크·링크·새 흐름(run-cutover.sh 가 source 한다. Android 의 같은 이름 파일과 짝) |
| `scripts/observe.sh` | down 단계 관찰(스크린샷, 화면 종류, 앱 pid. 판정 없음) |
| `scripts/links.sh` | 푸시 탭(= url_scheme 열기, `simctl openurl`), 실제 APNs 알림(`simctl push` 후 배너 탭), 카카오 초대 링크 확인 |
| `scripts/check-traffic.sh` | 단계마다 랩 트래픽 요약 확인(이 실행의 pre 시작 표시 뒤 요청만, 랩 `since=`). v2 에서 5xx, 404/405, errcode 8192~8194 면 실패 |
| `scripts/compare-screenshots.sh` | pre/down/post 스크린샷 비교(상태 바 가림) |
| `traffic-allowlist.tsv` | 앱 소스로 설명되는 이상 응답만 허용 |
| `maestro/common` | 실행, 시스템 경고창, 로그인, 로그아웃, 아이콘 선택자(`selectors.js`) |
| `maestro/features` | 기능별 플로 |
| `maestro/stages` | 단계 진입 플로와 스냅숏 |
| `maestro/links` | 링크/푸시 뒤 도착 화면 확인 |
| `maestro/v440` | 4.4.0 베타의 네이티브 강의평 화면 |
| `.github/workflows/cutover-e2e-ios.yml` | 수동 실행 전용 워크플로 |

선택자마다 주석에 근거(소스 파일:줄 또는 `Base.lproj` 키와 줄)를 달았다. 텍스트로 잡을 수 없는 곳은 `FRAGILE` 로 표시했다.

## 준비

- macOS, Xcode 26.2(4.3.3 배포 워크플로의 `XCODE_VERSION`), iOS 26.2 시뮬레이터 런타임
- Homebrew: `brew install bash jq caddy imagemagick mint mise` (스크립트는 bash 4 이상이 필요하다. macOS 기본 bash 는 3.2)
- Maestro 2.13.0: `curl -fsSL https://get.maestro.mobile.dev | bash`
- 랩: 같은 맥(Docker 필요)이나 리눅스 호스트에서 `./gradlew :parity:cutoverLab`. iOS 는 랩의 iOS 전용 묶음(`iosrich`, `iosfriend`, `iosmulti`, `iosnewbie`, `iosunverified`)을 쓰므로 Android E2E(rich 등), 웹 E2E(webrich 등)와 한 랩을 같이 써도 된다. 스크립트는 역할 이름(rich …)을 쓰고 `lab.sh` 가 `PERSONA_PREFIX`(기본 `ios`)를 붙여 찾는다. 맥에서 앞단(18080)과 제어 API(18081)에 닿아야 한다. 제어 API 는 기본으로 127.0.0.1 에 바인드되고 인증이 없으니 사설망이나 SSH 터널로만 연다(예: `ssh -N -L 18080:127.0.0.1:18080 -L 18081:127.0.0.1:18081 <lab-host>`).
- 비밀값은 필요 없다. API 키는 랩 `/status` 의 테스트 키를 쓰고 소셜 키와 Firebase 는 더미다.

## 입력

`config.example.env` 를 `config.env` 로 복사해 고친다(커밋하지 않는다). 주요 값:

| 변수 | 기본값 | 설명 |
|---|---|---|
| `LAB_CONTROL_URL` | `http://127.0.0.1:18081` | 랩 제어 API |
| `LAB_API_UPSTREAM` | `http://127.0.0.1:18080` | 랩 앞단(평문). Caddy 가 여기로 넘긴다 |
| `LAB_SNUEV_WEB_UPSTREAM`, `LAB_THEME_WEB_UPSTREAM` | 빈 값 | 강의평·테마 마켓 웹 프런트. 비우면 웹뷰 플로를 건너뛴다 |
| `IOS_REPO`, `IOS_TAG` | GitHub, `appstore/v4.3.3-fix-kakao-login` | 빌드할 앱 |
| `PERSONAS` | `rich friend multi newbie unverified` | 랩 페르소나 이름. 하나당 시뮬레이터 하나 |
| `URL_SCHEME` | `snutt` | 출시 앱 스킴. v2 prod 프로필의 DeeplinkResolver 와 같다 |
| `SIM_RUNTIME`, `SIM_DEVICE_TYPE` | `iOS-26-2`, `iPhone 16` | |

## 실행

```bash
cp cutover/ios/config.example.env cutover/ios/config.env   # 값 수정
cutover/ios/scripts/build-app.sh                           # 한 번
cutover/ios/scripts/run-cutover.sh all                      # 또는 pre / down / post 를 따로(post 의 하위 단계 post-survival 등도 따로 된다)
```

맥에서 랩까지 한 번에: `CLIENTS="ios" cutover/run-all.sh`(웹·Android 와 같이: `CLIENTS="web android ios"`), 또는 대시보드(`node cutover/dashboard/server.mjs`)의 "시험 실행"에서 iOS 를 고른다. 이때 결과는 `cutover-state/run-all/<시각>-<머신>/ios/`, 빌드와 테스트 CA 는 `cutover/ios/.build/`(`IOS_BUILD_DIR`)에 두고 회차마다 재사용한다. 시뮬레이터는 회차마다 새로 만든다(앞 회차의 같은 이름 시뮬레이터는 지운다).

플로 하나가 실패해도 멈추지 않고 `failures.txt` 에 남긴 뒤 다음 확인으로 간다(Android 와 같은 모양: `<단계>/<페르소나>/<플로>`, `traffic/<이름>`). 시뮬레이터, 프록시, 랩 오류는 그대로 멈춘다. 실패가 하나라도 있으면 종료 코드 1.

결과는 `cutover-state/ios/` 에 남는다: 단계·페르소나별 JUnit 과 Maestro 디버그 출력, `pre|post/shots/<persona>/*.png` 와 `diff/`, `down/<모드>/observations.tsv`, `notif-taps.tsv`, `reset-unverified-email.tsv`, `app-findings.txt`, `skipped.txt`, `traffic/*.tsv`, `migration-report.json`, `state.env`(RUN_TAG, UDID, 설치 여부).

## 단계와 페르소나

| 단계 | 랩 | 하는 일 |
|---|---|---|
| pre | v1 | 페르소나마다(rich 마지막) 시뮬레이터 생성 → 언어 `ko`/`ko_KR` 고정 → CA 설치 → 앱 설치(유일한 설치) → 로그인 → 기대 시간표를 현재 시간표로 선택(`pre_login`) → rich 는 상태 만들기(`pre_state_rich`: 시간표 `E2E표<tag>`, 직접 만든 강의 `E2E직접<tag>`, unverified 에게 친구 요청)와 웹뷰 → 읽기 전용 화면 스크린샷(basic: 시간표·시간표 메뉴·설정, rich: + 관심강좌·친구·시간표 테마·빈자리 알림) → rich 알림함 탭 3개의 v1 기준선(`notif-taps.tsv`) → unverified 비밀번호 재설정 메일 기준선(`reset-unverified-email.tsv`, 측정 뒤 다시 로그인) |
| down | down | rich 만. 모드(503, refused, reset)마다 v1 에서 메인을 띄워 백그라운드로 보내고 down → 재개 관찰 → 탭 이동(`down_navigate`, 로그아웃되면 실패) → 콜드 스타트 두 번 관찰(`observe.sh`, `down/<모드>/observations.tsv`). 끝에 v1 에서 띄운 rich 인스턴스를 백그라운드에 둔 채 down(503)으로 둔다(시뮬레이터는 켜 둔다, `HANDOFF_PID`) |
| post | v2 | Android 와 같은 하위 단계를 차례로 돌고 단계마다 트래픽을 판정한다. post-survival: rich 는 컷오버를 넘긴 프로세스 재개(`post_resume`) → 콜드 스타트 생존(`post_survival`: 시간표·첫 강의·시간표 메뉴·설정의 닉네임) → 스크린샷 비교, 다른 페르소나도 콜드 스타트 생존 → 스크린샷 비교. post-features: unverified 가 iOS 가 v1 에 만든 요청 수락, friend 가 rich 시간표 보기, multi 의 SNS 연동 상태, rich 기능 워크(아래)·이관된 알림 탭·웹뷰, newbie 가 rich 의 새 요청 거절. post-links: rich 링크/푸시. post-fresh: newbie 가 rich 의 v1 카카오 초대 토큰, unverified 재설정 메일(pre 기준선과 비교), newbie 시뮬레이터에서 새 가입 → 비밀번호 변경 → 콜드 스타트 → 로그아웃 → 새 비밀번호 로그인 → 탈퇴 → 탈퇴 계정 로그인 거부, rich 로그아웃·재로그인 → 아이디 찾기(메일) → 비밀번호 재설정(메일 코드) → 새 비밀번호 로그인 |

기능 워크(`scripts/run-post-features.sh` `stage_post_features`, Android 와 같은 순서·같은 플로 이름): 친구 요청 수락·친구 보기·친구 이름 설정·친구 삭제·새 친구 요청 → v1 데이터 확인(관심강좌, 빈자리 알림, 일기 목록·상세, 알림함, 강의 상세) → pre 의 직접 만든 강의 확인·수정·삭제, 새 직접 강의 → 검색·필터·추가·제거, 검색 강의 상세, 필터(학년·분류), 빈 결과 → 시간 겹침(강제 추가 취소), 비고·색 고치기 → 관심강좌 담기·시간표로·빼기 → 빈자리 알림 신청·해제 → 리마인더(강의 상세, 리마인더 화면) → 일기 쓰기(`snutt://diary`)·지우기 → 시간표 이름 변경·대표 지정/해제·복사·삭제·만들기, 학기 바꾸기, 시간표 메뉴의 테마 → 내 테마 만들기·고치기·지우기, v1 비공개 테마 상세·복제·색 추가, 담은 테마 상세, 제공 테마 적용 → 푸시 설정, 리마인더, 약관·개인정보·개발자 정보·시간표 설정·색상 모드 → 내 계정, 시간표 설정(교수 표시), 색상 모드, 피드백(랩 `GET /feedback` 로 확인), SNS 연동 상태 → 닉네임 변경 → 알림함 탭 3개 → 웹뷰(웹 업스트림이 있을 때).

링크(`run-post-features.sh` `stage_post_links`, 결과 `post/links/<이름>/`): 랩이 컷오버 직전에 다시 읽은 v1 알림 deeplink 전부(`push-v1-<i>-<host>`)와 `notifications`·`friends` 고정 링크(`push-fixed-*`)를 푸시 탭과 같은 경로로 연다(4.3.3 은 알림을 누르면 url_scheme 을 그대로 연다, `AppDelegate+Notifications.swift:102-110`). 랩이 v2 빈으로 만든 빈자리·일기장 푸시와 v2 딥링크 모양(강의 변경, 관심강좌, 일기장, 랩 `/trigger/deeplink`)은 캡처한 페이로드를 `simctl push` 로 보내 배너를 누른다(`push-v2-<j>-<host>`). 카카오 초대 링크(`kakao<키>://kakaolink?type=add-friend-kakao&requestToken=<v1 토큰>`)는 post-fresh 에서 newbie 가 연다.

판정은 결정적인 것만 쓴다: Maestro 단언, 스크린샷 픽셀 비교(상단 180px 가림, fuzz 3%, 다른 픽셀 0.3% 이하), 랩 트래픽 요약.

## TLS: 로컬 종단 프록시 + 시뮬레이터에만 넣는 CA

앱 Info.plist 템플릿은 `API_SERVER_URL`, `SNUEV_WEB_URL`, `THEME_WEB_URL` 앞에 `https://` 를 고정으로 붙이고(`Tuist/ProjectDescriptionHelpers/InfoPlist.swift`) ATS 예외가 없다. 랩은 평문 HTTP 다.

- 고른 방식: 맥에서 Caddy 가 `https://localhost:18443` 을 받아 랩 18080 으로 넘긴다. 인증서는 스크립트가 만든 테스트 루트 CA 로 서명하고 CA 는 `xcrun simctl keychain <udid> add-root-cert` 로 그 시뮬레이터에만 넣는다. 앱 바이너리, Info.plist, ATS 가 출시본과 같다. URLSession 과 WKWebView(쿠키 인증 웹뷰) 모두 실제와 같은 TLS 경로를 탄다. 비용은 Caddy 하나와 CA 설치 한 단계다.
- 대안: Info.plist 템플릿을 `http://` 로 바꾸고 `NSAllowsArbitraryLoads` 를 넣는 방법. 더 간단하지만 출시본과 다른 Info.plist 로 빌드하게 되고 ATS 동작이 바뀌며, 웹뷰 쿠키(`Secure` 여부)와 리다이렉트 처리도 달라질 수 있다. 소스 변경 없이 하라는 조건에도 어긋난다.
- 제약: 쿠키 도메인이 웹 URL 의 호스트(`localhost`)가 된다. WebKit 이 `localhost` 도메인 쿠키를 어떻게 다루는지 확인하지 못했다. 웹뷰 인증이 안 되면 `/etc/hosts` 에 `127.0.0.1 snutt-lab.test` 를 넣고 `TLS_HOST=snutt-lab.test` 로 다시 빌드한다(시뮬레이터는 맥의 리졸버를 쓴다).

## 빌드가 출시본과 다른 점

- 설정: xcconfig(랩 호스트, 랩 API 키, 더미 소셜 키), 더미 Firebase plist. `MARKETING_VERSION` 은 태그 버전으로 덮어쓴다. 태그의 `Base.xcconfig` 는 4.2.0 으로 남아 있고 배포 레인(fastlane `update_version`)이 빌드 직전에 고치기 때문이다. 이 값이 `x-app-version` 헤더가 되고 랩 트래픽 로그의 클라이언트 이름(`ios/4.3.3`)이 된다.
- OpenAPI 코드는 커밋된 `OpenAPI/openapi-prod.json` 으로 만든다. 배포 레인의 `just openapi-prod` 도 스펙 파일이 있으면 내려받지 않으므로(`Scripts/OpenAPIDownloader.swift`) 출시 빌드와 같은 입력이다. 다만 생성기 버전은 저장소가 고정하지 않아(`mint run apple/swift-openapi-generator`) 출시 당시 버전을 알 수 없다. `OPENAPI_GENERATOR_VERSION` 으로 고정할 수 있고 쓴 버전은 `out/build/build-info.txt` 에 남는다.
- 서명: 인증서 없이 ad-hoc(`CODE_SIGN_IDENTITY=-`). 서명을 끄면 엔타이틀먼트가 빠져 시뮬레이터 키체인 쓰기가 실패할 수 있다(토큰은 키체인에 저장된다).
- 번들 ID 는 `com.wafflestudio.snutt` 그대로다. 앱 그룹 이름을 `group.<bundle id>` 로 계산하는데(`TimetableUseCase.swift:71`) 엔타이틀먼트에는 `group.com.wafflestudio.snutt` 가 고정돼 있다.
- Firebase 가 더미라 FCM 토큰이 나오지 않는다. 기기 등록(`POST /v1/user/device/{id}`)과 실제 푸시 수신은 검증하지 않는다. 푸시는 랩이 캡처한 페이로드를 `simctl push` 로 재생한다.

## 맥에서 먼저 확인할 것

1. `build-app.sh` 가 끝까지 도는지. 특히 `mise install`(Tuist 4.82.3), `tuist install/generate`, `swift Scripts/OpenAPIDownloader.swift prod` 가 네트워크 없이 스펙을 재사용하는지, 생성기 버전이 런타임 1.4.0 과 맞는지, ad-hoc 서명 빌드가 되는지.
2. 더미 Firebase plist 로 앱이 실행 직후 죽지 않는지(`GOOGLE_APP_ID` 형식 검사), 더미 Facebook 클라이언트 토큰으로 SDK 가 죽지 않는지.
3. `tls-proxy.sh check` 통과 후 앱 로그인이 되는지. 안 되면 CA 가 시뮬레이터에 들어갔는지(`simctl keychain`), 인증서 SAN 과 `TLS_HOST` 가 같은지.
4. `maestro hierarchy` 로 `maestro/common/selectors.js` 의 아이콘 레이블 확인. 가정: 에셋 이미지는 에셋 이름(`nav.menu`, `nav.plus`, `menu.ellipsis`, `menu.duplicate`, `search.filter`, `nav.bookmark`, `guide.popup.xmark`, `trash`)이 레이블이다. SF Symbol(`checkmark`, `line.3.horizontal`, `person.badge.plus`)의 시스템 레이블은 모른다. 시트 확인 버튼(`sheetConfirm`)은 시간표 만들기·이름 변경·시간표 테마·친구 요청·친구 이름 설정에 쓰인다.
5. `index`/`below`/`rightOf` 로 고른 곳: 강의명·교수·비고 입력칸(`custom_lecture_create`, `custom_lecture_delete`, `lecture_remark_edit`), 색상 미리보기 버튼(`lecture_color_edit`), 테마명 입력칸(`theme_custom`), 닉네임·문의 내용 입력칸(`account_nickname`, `feedback_send`), 시간표 행의 …·복사 버튼(`timetable_rename|primary|copy|delete|theme_drawer`), 친구 행의 …·수락·거절(`friends_*`), 일기 카드의 휴지통(`diary_delete`), 검색 결과 동작 버튼(강의명 아래 가장 가까운 것), 리마인더 선택지(강의명 아래), SNS 연동 버튼(`social_link_state`), 경고창 버튼(`logout`, `delete_account`, `custom_lecture_delete`, `vacancy_remove`, `friends_delete`, `feedback_send`). 상대 선택자 안의 `${...}` 는 Maestro 2.13.0 `ElementSelector.evaluateScripts` 가 재귀로 치환한다(jar 바이트코드로 확인, 실행해 보지는 않았다).
6. 좌표로 누르는 곳: 시간표·친구 메뉴 닫기(`95%,50%`, 닫기 버튼이 `Image(uiImage:)` 라 레이블이 없다), 동작 시트 닫기(`50%,12%`, `close_action_sheet`), 읽기 전용 테마 상세 닫기(쓸어내리기, `theme_builtin_apply`), 강의평 웹 검색 버튼(`94%,9%`, `reviews_search`), 푸시 배너(`50%,7%`).
7. `takeScreenshot` 파일이 `maestro_run` 의 작업 디렉터리에 떨어지는지(Maestro 2.x 에서 `--test-output-dir` 기본 동작이 바뀌었으면 `compare-screenshots.sh` 가 못 찾는다). 상단 가림 높이 180px 가 iPhone 16 상태 바를 덮는지.
8. 알림 권한 경고창 버튼이 `허용` 인지, iOS 26 에서 Maestro 가 시스템 경고창을 보는지.
9. 언어 고정(`defaults write -g AppleLanguages`)이 앱에 먹는지. 앱 문자열은 `Base.lproj`(한국어)와 `en.lproj` 뿐이고 개발 지역이 `ko` 다.
10. 랩 데이터 의존(Android 와 같은 값): 검색 `대학 글쓰기`/`2학점`, `박구조`→컴퓨터구조(운영체제와 겹침), `컴공` 학년·분류 필터, 빈자리 알림 신청 기간. 미리보기에서 운영체제 블록이 교수 줄까지 그릴 만큼 높은지(`timetable_settings`).
11. 직접 추가 강의를 시간 없이 저장할 수 있는지(v1·v2 모두).
12. 시간표 메뉴의 학기 묶음이 접혀 있으면 `open_menu.yaml` 이 학기 머리글(`2026년 1학기` 등)을 눌러 펼친다. 머리글 레이블이 그 글자인지.
13. 동작 시트(이름 변경·상세 수정·친구 이름 설정 뒤 남는 시트)가 `close_action_sheet.yaml` 로 닫히는지, 안내 팝업(빈자리 알림, 친구)이 `guide.popup.xmark` 로 닫히는지.
14. 제공 테마 이름이 `fall` 처럼 내부 이름으로 보이는지(`Theme+BuiltIn.swift`), 공개한 `랩 테마` 가 시간표 테마 화면에 없고 시간표 메뉴의 테마 시트에는 있는지.
15. down: `simctl launch` 가 백그라운드 프로세스를 그대로 앞으로 가져오는지(재개), `launchctl list` 의 `UIKitApplication:<bundle id>` 로 pid 를 읽는지, 랩이 down 동안 v2 이관 사이에 rich 시뮬레이터 프로세스가 살아 있는지.
16. 검색 결과 뒤에 깔린 시간표 블록 레이블이 강의명과 통째로 맞지 않는지(`search_filter` 의 사라짐 판정).

## 앱 소스에서 확인한 컷오버 관련 동작

- 4.3.3 태그는 4.3.2 의 자손이 아니다. 4.3.2 에만 있는 수정이 빠져 있다: 북마크 딥링크의 학기 이름 해석(`c6096775`), 로그아웃 뒤 안 읽은 알림 수 재조회 방지(`41c9247e`). 반대로 "새로고침 실패 시 최근 시간표로" 수정은 둘 다 있다.
- v2 의 북마크 딥링크는 `semester=SPRING|SUMMER|AUTUMN|WINTER`(`core/.../push/Deeplink.kt` `Bookmarks.query`) 인데 4.3.3 은 `Int(semesterString)` 만 받는다(`MainContentViewModel+URLScheme.swift handleBookmarkScheme`). v2 가 보낸 북마크 알림을 누르면 "올바르지 않은 정보입니다." 토스트가 뜬다. 랩 시드의 v1 북마크 알림도 `semester=AUTUMN` 이라 `push-v1-*-bookmarks`, `notif-bookmarks`(pre 기준선도 실패하면 `app-findings.txt`), `push-v2-*-bookmarks` 가 이걸 확인한다(실패 예상).
- v2 의 `timetable-lecture`·`diary` 딥링크는 v2 내부 Long id 를 넣는다. v1compat 이 알림 deeplink 를 그대로 돌려주므로(`V1CompatNotificationController`) 4.3.3 은 그 id 로 `GET /v1/tables/{id}` 를 부른다. `/v1/deeplinks/resolve` 는 4.3.3 이 부르지 않는다. v1compat 이 Long id 경로를 받지 않으면 "존재하지 않는 시간표입니다." 가 된다.
- 랩 v2 가 prod 프로필이 아니면 딥링크 스킴이 `snutt-dev://` 다. 출시 앱은 `snutt` 만 등록하므로 `links.sh` 가 스킴을 바꿔 연다(로그에 남긴다).
- 강제 로그아웃은 응답 JSON 의 errcode 8193/8194 뿐이다(`AuthenticationMiddleware.swift`). 5xx 는 errcode 를 보기 전에 서버 오류로 바뀐다(`ErrorDecodingMiddleware.swift:24-26`). errcode 는 상태 코드와 관계없이 2xx 응답에서도 읽힌다.
- 비밀번호 변경 응답의 새 토큰을 버린다(`MyAccountViewModel.swift:65-67`). 서버가 변경 때 기존 토큰을 무효화하면 다음 요청에서 강제 로그아웃된다. `change_password.yaml` 이 변경 뒤 콜드 스타트로 확인한다.
- 카카오 초대 수락 실패를 삼킨다(`FriendsViewModel.swift:59 try?`). 또 친구 탭 뷰모델이 아직 없으면 메시지를 놓칠 수 있어 링크 전에 친구 탭을 한 번 연다.
- `vacancy` 딥링크는 4.3.3 에서 아무것도 하지 않는다(`case "vacancy": break`).
- 콜드 스타트 중 들어온 URL 은 SceneDelegate 가 처리하지 않는다(`willConnectTo` 가 `urlContexts` 를 보지 않음). 링크 확인은 앱이 떠 있을 때만 한다.
- 비밀번호 재설정 코드는 v2 에서 base64url 8자다. 랩의 메일 코드 추출은 6자리 숫자만 잡으므로 `lab.sh mail-code` 가 html 에서 8자 토큰을 따로 찾는다.
- iOS 26 미만에서는 시간표·검색·강의 상세 툴바가 다른 코드 경로(`#available(iOS 26, *)`)다. 플로는 iOS 26 기준이다.

## 4.4.0 베타

`testflight/dev/v4.4.0-evaluations-3` 는 Xcode 27.1, Tuist 4.214.0, mise 2026.8.0 이상을 쓴다. 네이티브 강의평은 `FEATURE_NATIVE_EVALUATIONS` 플래그가 Dev 구성에만 켜져 있어 `BUILD_CONFIGURATION=Dev` 로 빌드해야 한다(Dev 는 `DEBUG` 라 `x-app-type: debug`, 알림 셀에 딥링크 디버그 문구가 붙는다). API 는 `{API_SERVER_URL}/v1/ev-service/v1/...` 이고 새로 `GET /v1/user/email/verification`, `POST /v1/user/email/verification/code` 를 부른다.

```bash
IOS_TAG=testflight/dev/v4.4.0-evaluations-3 BUILD_CONFIGURATION=Dev OUT_DIR=./cutover-state/ios-440 \
  cutover/ios/scripts/build-app.sh
# 시뮬레이터를 따로 두고(OUT_DIR 이 다르면 state.env 도 따로다) 4.3.3 플로와 함께 v440/reviews_native.yaml 을 돈다(-e SEARCH_QUERY=<강의명>).
# 트래픽 판정의 클라이언트 이름도 바꾼다: LAB_CLIENT=ios/4.4.0
```

4.4.0 화면에 4.3.3 플로가 그대로 맞는지는 확인하지 않았다(강의평 탭 외 변경은 diff 로만 봤다).

## v3(3.11.0) 타당성

- 빌드: `SNUTT-2022/` 의 Xcode 프로젝트(CocoaPods 는 Alamofire 하나, 나머지 SPM), `deploy-legacy.yml` 의 Xcode 16.1. 설정은 `DebugConfig.xcconfig`/`ReleaseConfig.xcconfig`(API_SERVER_URL, API_KEY, SNUEV/THEME 웹, 카카오·구글·페이스북, `NAVER_MAP_CLIENT_ID`, `ACCESS_TOKEN_TEST`, URL_SCHEME)와 Firebase plist 둘. 같은 방식으로 만들 수 있다.
- TLS: Info.plist 가 `https://${API_SERVER_URL}` 이지만 `NSAllowsArbitraryLoads` 가 켜져 있다. 같은 프록시+CA 로 된다.
- 접근성 식별자 0개, UI 가 4.x 와 완전히 달라 선택자를 새로 써야 한다. 핵심(콜드 스타트 생존, 시간표 제목)만이면 플로 3~4개 수준이다.
- 장점: 토큰을 앱 그룹 UserDefaults(`group.<bundle id>`, JSON 인코딩 문자열 `accessToken`)에 두므로(`Repositories/UserDefaultsRepository.swift`, 4.x 의 `migrateV3AuthIfNeeded` 가 읽는 곳) 랩 `/status` 의 토큰을 시뮬레이터 plist 에 써 넣어 소셜 전용 페르소나의 세션도 만들 수 있다. 4.x 는 토큰이 키체인에 있어 로컬 로그인 가능한 페르소나만 세울 수 있다.
- 강제 로그아웃 조건은 같다(errcode 0x2001/0x2002, `Services/GlobalUIService.swift:255`).
- 판단: 생존 확인만이면 하루 안쪽 작업으로 보인다. 기능 워크까지는 비용 대비 효과가 작다. 이번에는 플로를 쓰지 않았다.

## 검증하지 않은 범위

- 소셜 전용 사용자(카카오/구글/애플/페이스북만)의 세션 생존(Android pre/post 의 kakao·google·apple·facebook): 4.x 에서는 로컬 로그인으로 세울 수 없고 토큰이 키체인에 있어 밖에서 넣을 수 없다. 그들이 맡던 다른 확인은 로컬 페르소나로 대신한다: 친구 요청 거절(google → newbie, `friends_decline`), v1 카카오 초대 링크(kakao → newbie, `kakao-v1-token`). newbie 는 iOS 묶음(`iosnewbie`)이라 웹 E2E(`newbie` 를 탈퇴시킨다)와 겹치지 않는다.
- 저장된 토큰이 랩의 v1 토큰과 같은지(Android `token_check`, `<단계>/<페르소나>/token`): 4.x 는 토큰을 키체인에 둔다(`SecureRepository`). 대신 로그인 화면이 나오지 않는지로 본다.
- 앱 데이터 보관·복원(Android `appstate.sh save|restore`): 키체인을 보관할 수 없어 페르소나마다 시뮬레이터를 하나씩 두고 이어 쓴다. 그래서 pre 의 재설정 메일 측정 뒤에는 unverified 가 다시 로그인하고, down 은 rich 시뮬레이터 하나에서 모드를 차례로 돈다(Android 는 모드마다 pre 보관본에서 시작한다).
- 토큰을 옮기지 않는 덤프 사용자의 로그아웃(Android `post_expect_logout`, 운영 덤프 `dump-*`): 덤프에는 비밀번호가 없고 iOS 에는 토큰 주입 경로가 없다.
- 가입 직후 이메일 인증(Android `signup_verify_start`, `signup_verify_code`): 4.3.3 은 가입 응답의 토큰을 바로 저장해 메인 화면으로 바뀌므로(`AuthUseCase.swift:46-56`, `ContentView.swift:26-31`) 인증 안내(`RegisterLocalIDScene.swift:115-121` → `EmailVerificationPromptScene`)에 닿지 않고, 가입 모드의 코드 확인은 아무것도 하지 않는다(`VerificationCodeScene.swift:120-135`). 가입 메일 코드도 읽지 않는다.
- 공개한 커스텀 테마(`랩 테마`) 상세·복제·색 추가: 4.3.3 의 시간표 테마 화면은 `.customPrivate` 만 커스텀 테마로 보여 준다(`ThemeSettingsScene.swift:77-87`). 같은 확인을 랩이 iosrich 에게만 만드는 비공개 `랩 비공개 테마`(v1, 색 2개)로 한다. 시간표 메뉴의 테마 시트(`timetable_theme_drawer`)는 공개 테마도 보여 줘서 `랩 테마` 를 그대로 쓴다.
- 확인 대화상자 단계(Android 의 시간표 삭제·관심강좌 빼기·친구 요청 거절·테마 삭제 확인): 4.3.3 에는 그 확인창이 없다(`MenuEllipsisSheet.swift:278-283`, `LectureSearchViewModel.swift:272-275`, `FriendMenuContentView.swift:218-224`, `ThemeDetailSheet.swift:50-61`). 동작과 결과는 같게 본다.
- 웹뷰 플로(`reviews_web`, `review_from_lecture`, `reviews_search`, `review_from_search`, `theme_market`, `theme_market_download`): `LAB_SNUEV_WEB_UPSTREAM`·`LAB_THEME_WEB_UPSTREAM` 을 줄 때만 돈다. `run-all.sh` 는 주지 않는다(https 페이지가 http 랩 API 를 부르면 WKWebView 가 막는다). 건너뛰면 `skipped.txt` 에 남는다.
- 실제 FCM 등록과 수신, 앱 평가 요청, 지도 앱 열기, 시간표 이미지 공유, 강의계획서 웹뷰.
- 시간표 블록 위치·색처럼 텍스트가 아닌 내용은 스크린샷 비교로만 본다.
