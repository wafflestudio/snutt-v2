# iOS 컷오버 E2E

출시된 iOS 앱(4.3.3, App Store)을 그대로 빌드해 시뮬레이터에 한 번 설치하고, 컷오버 랩이 백엔드를 v1 → down → v2(실제 이관)로 바꾸는 동안 다시 설치하지 않은 채 세 단계를 돈다. 가장 나쁜 결과인 기존 사용자의 강제 로그아웃, 크래시, 막힘을 잡는 것이 목적이다.

**이 디렉터리의 코드는 맥 없이 리눅스에서 앱 소스를 읽고 작성했다. 한 번도 빌드하거나 실행하지 않았다.** Maestro 플로 55개는 Maestro 2.13.0 `check-syntax` 를 통과했고 `lab.sh`, `check-traffic.sh`, `compare-screenshots.sh` 는 리눅스에서 가짜 랩 응답과 합성 이미지로만 돌려 봤다. 나머지는 아래 체크리스트로 맥에서 확인해야 한다.

## 구성

| 경로 | 내용 |
|---|---|
| `scripts/build-app.sh` | 출시 태그를 설정만 바꿔 시뮬레이터용 `SNUTT.app` 빌드 |
| `scripts/tls-proxy.sh` | 테스트 CA, Caddy TLS 종단 프록시, 시뮬레이터 CA 설치 |
| `scripts/sim.sh` | 페르소나별 시뮬레이터 생성, 언어 고정, 1회 설치 |
| `scripts/lab.sh` | 랩 제어 API 어댑터. 랩 JSON 모양은 이 파일에만 있다 |
| `scripts/run-cutover.sh` | 전체 순서(pre → down → post) 드라이버 |
| `scripts/links.sh` | 딥링크(`simctl openurl`)와 푸시(`simctl push`) 확인 |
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

결과는 `cutover-state/ios/` 에 남는다: 단계·페르소나별 JUnit 과 Maestro 디버그 출력, `pre|down|post/shots/<persona>/*.png` 와 `diff/`, `traffic/*.tsv`, `migration-report.json`, `state.env`(RUN_TAG, UDID, 설치 여부).

## 단계와 페르소나

| 단계 | 랩 | 하는 일 |
|---|---|---|
| pre | v1 | 페르소나마다 시뮬레이터 생성 → 언어 `ko`/`ko_KR` 고정 → CA 설치 → 앱 설치(유일한 설치) → 로그인 → 대표 시간표(없으면 첫 시간표)를 현재 시간표로 선택 → rich 는 커스텀 테마 생성과 unverified 에게 친구 요청 → 읽기 전용 화면 7장 스크린샷 |
| down | down | 콜드 스타트 두 번, 탭 이동. 첫 화면으로 가지 않고 캐시된 시간표가 보여야 하며 시간표 화면이 pre 와 같아야 한다 |
| post | v2 | Android 와 같은 하위 단계를 차례로 돌고 단계마다 트래픽을 판정한다. post-survival: 전원 콜드 스타트 생존 → 스크린샷 비교(알림함만 경고). post-features: unverified 가 iOS 가 v1 에 만든 요청 수락, friend 가 rich 시간표 보기, rich 가 multi 의 v1 요청 수락·기능 워크·이관된 알림 탭·웹뷰, multi 가 rich 친구 확인. post-links: rich 링크/푸시. post-fresh: rich 재로그인, newbie 가 rich 의 v1 카카오 초대 토큰·비밀번호 변경·재로그인·계정 삭제·새 가입, friend 가 아이디 찾기(메일)·비밀번호 재설정(메일 코드)·새 비밀번호 로그인 |

기능 워크(`stages/post_walk_primary.yaml`): 시간표 목록·만들기·이름 변경·복사·대표 지정/해제·선택·삭제, 검색(필터 포함)·추가·제거·관심강좌, 관심강좌 목록, 빈자리 알림 목록, 직접 추가·삭제, 강의 상세·편집 취소, pre 테마 확인, 테마 만들기·수정·삭제, 알림함, 푸시 설정 토글, 리마인더, 강의 일기장, 약관·개인정보·개발자 정보·시간표 설정·색상 모드, 닉네임 변경.

링크(`scripts/links.sh`): `notifications`, `vacancy`, `friends?openDrawer=true`, 랩이 컷오버 직전에 다시 읽은 v1 알림 deeplink 전부, 그중 bookmarks 를 v2 모양(`semester=AUTUMN`)으로 바꾼 합성 링크, `kakao<키>://kakaolink?type=add-friend-kakao&requestToken=<v1 토큰>`, 랩이 v2 빈으로 만든 빈자리·일기장 푸시(`simctl push` 후 배너 탭).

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
4. `maestro hierarchy` 로 `maestro/common/selectors.js` 의 아이콘 레이블 확인. 가정: 에셋 이미지는 에셋 이름(`nav.menu`, `nav.plus`, `menu.ellipsis`, `menu.duplicate`, `search.filter`, `nav.bookmark`)이 레이블이다. SF Symbol(`checkmark`, `line.3.horizontal`, `person.badge.plus`)의 시스템 레이블은 모른다. 시트 확인 버튼(`sheetConfirm`)은 시간표 만들기·이름 변경·친구 요청에 쓰인다.
5. `index`/`below`/`rightOf` 로 고른 곳: 강의명 입력칸(`custom_lecture.yaml`), 테마명 입력칸(`theme_create.yaml`), 닉네임 입력칸(`account_nickname.yaml`), 시간표 행의 …·복사 버튼(`timetable_menu.yaml`), 경고창 버튼(`logout.yaml`, `delete_account.yaml`, `find_id.yaml`).
6. 좌표로 누르는 곳: 시간표 메뉴 닫기(`95%,50%`, 닫기 버튼이 `Image(uiImage:)` 라 레이블이 없다), 푸시 배너(`50%,7%`).
7. `takeScreenshot` 파일이 `maestro_run` 의 작업 디렉터리에 떨어지는지(Maestro 2.x 에서 `--test-output-dir` 기본 동작이 바뀌었으면 `compare-screenshots.sh` 가 못 찾는다). 상단 가림 높이 180px 가 iPhone 16 상태 바를 덮는지.
8. 알림 권한 경고창 버튼이 `허용` 인지, iOS 26 에서 Maestro 가 시스템 경고창을 보는지.
9. 언어 고정(`defaults write -g AppleLanguages`)이 앱에 먹는지. 앱 문자열은 `Base.lproj`(한국어)와 `en.lproj` 뿐이고 개발 지역이 `ko` 다.
10. 랩 데이터 의존: 검색 강의(`lab.sh search-lecture rich`: 대표 시간표와 같은 학기의 다른 시간표에만 있는 강의)가 대표 시간표와 시간이 겹치지 않는지, 필터 `학점`/`3학점` 이 그 강의를 남기는지, 빈자리 알림 신청 기간이 열려 있는지.
11. 직접 추가 강의를 시간 없이 저장할 수 있는지(v1·v2 모두).
12. 시간표 메뉴에서 지난 학기 섹션이 접혀 있으면 `select_timetable.yaml` 이 대표 시간표를 못 찾는다.

## 앱 소스에서 확인한 컷오버 관련 동작

- 4.3.3 태그는 4.3.2 의 자손이 아니다. 4.3.2 에만 있는 수정이 빠져 있다: 북마크 딥링크의 학기 이름 해석(`c6096775`), 로그아웃 뒤 안 읽은 알림 수 재조회 방지(`41c9247e`). 반대로 "새로고침 실패 시 최근 시간표로" 수정은 둘 다 있다.
- v2 의 북마크 딥링크는 `semester=SPRING|SUMMER|AUTUMN|WINTER`(`core/.../push/Deeplink.kt` `Bookmarks.query`) 인데 4.3.3 은 `Int(semesterString)` 만 받는다(`MainContentViewModel+URLScheme.swift handleBookmarkScheme`). v2 가 보낸 북마크 알림을 누르면 "올바르지 않은 정보입니다." 토스트가 뜬다. `links.sh` 의 `v2shape-*-bookmarks` 가 이걸 확인한다(실패 예상).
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
# 시뮬레이터를 따로 두고(OUT_DIR 이 다르면 state.env 도 따로다) 4.3.3 플로와 함께 v440/reviews_native.yaml 을 돈다.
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

- 소셜 전용 사용자(카카오/구글/애플/페이스북만)의 세션 생존: 4.x 에서는 로컬 로그인으로 세울 수 없다.
- 실제 FCM 등록과 수신, 앱 평가 요청, 지도 앱 열기, 시간표 이미지 공유, 강의계획서 웹뷰.
- 시간표 블록 위치·색처럼 텍스트가 아닌 내용은 스크린샷 비교로만 본다.
