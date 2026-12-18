# Android 컷오버 E2E

출시된 Android 앱(3.13.2, 3.13.3-rc.2)을 설정만 바꿔 빌드하고, 에뮬레이터에 한 번 설치한 채로 컷오버 랩이 백엔드를
v1 → down → v2(실제 이관)로 바꾸는 동안 세 단계를 돈다. 기존 사용자가 로그아웃되거나 쓸 수 없게 되는지를 본다.
웹 E2E 와 같은 랩에 붙여 한 번에 돌리려면 `cutover/run-all.sh`(docs/cutover-e2e.md "한 번에 돌리기").

## 구성

| 경로 | 내용 |
|---|---|
| `scripts/build-app.sh` | 출시 커밋을 체크아웃해 설정만 바꾸고 `liveRelease` APK 를 만든다. 다른 점을 `build-info.txt` 에 남긴다 |
| `scripts/emu.sh` | 테스트 전용 AVD(`.build/avd`, google_apis 36.1 이미지, adb root)를 만들고 띄운다. 앱 언어 ko-KR 고정, 웹뷰용 `adb reverse`(15174, 15175, 18080) |
| `scripts/lab.sh` | 랩 기동(이 저장소의 `:parity:cutoverLab`, 기본 포트 18080/18081)과 제어 API 어댑터. 랩 JSON 모양은 이 파일에만 있다 |
| `scripts/appstate.sh` | 저장된 토큰 확인(SharedPreferences), 페르소나별 앱 데이터 보관/복원(root) |
| `scripts/run-cutover.sh` | 전체 드라이버와 단계별 진입점 |
| `scripts/run-post-features.sh` | post 기능 워크, 링크, 새 흐름(run-cutover.sh 가 source) |
| `scripts/links.sh` | 푸시 탭(`am start` + `url_scheme` extra)과 카카오 초대 링크(VIEW 인텐트) |
| `scripts/observe.sh` | down 측정: 화면(home/onboarding/other), 저장된 토큰, 앱 pid, 스크린샷 |
| `scripts/check-traffic.sh` | 단계마다 랩 트래픽 요약(`android/<버전>`). v2 에서 5xx, 404/405, errcode 8192~8194 면 실패 |
| `scripts/compare-screenshots.sh` | pre/post 스크린샷 픽셀 비교(상태 바 80px 가림) |
| `scripts/ui.sh` | 설명 없는 서랍 행 버튼(⋮, 복사)을 누르려고 행 제목 위치를 읽는다 |
| `scripts/summarize.sh` | 실행 하나의 결과(실패, 앱 동작, down 관찰, 링크, 트래픽)를 한 화면으로 모은다 |
| `overlay/` | 빌드 때 `app/src/liveRelease/` 로 복사하는 매니페스트·리소스 |
| `maestro/common`, `features`, `stages`, `links` | Maestro 플로 |
| `traffic-allowlist.tsv` | 트래픽 판정 허용 목록(비어 있음) |

## 준비

- JDK 21(`JAVA_HOME_ANDROID`), Android SDK(emulator, platform-tools, build-tools 36.1.0), 리눅스는 `/dev/kvm`
- Maestro 2.13.0(`~/.maestro/maestro/bin`), `jq`, `magick`, `curl`, `python3`, `perl`
- 리눅스와 맥(Apple Silicon)에서 돈다. 에뮬레이터 이미지는 호스트에 맞춰 x86_64 또는 arm64-v8a 를 받는다(`EMU_ABI`). 비워 둔 SDK·JDK 경로는
  리눅스 `~/Android/Sdk`, 맥 `~/Library/Android/sdk`, JDK 는 `~/.jdks/graalvm-jdk-21.0.7` → 맥 `java_home -v 17+` → `JAVA_HOME` 순서로 고른다.
- `config.example.env` 를 `config.env` 로 복사해 경로를 고친다. `APP_CONFIG_SRC` 는 운영 설정(`app/src/live/` 의
  `google-services.json`, `res/values/strings.xml`)이 있는 디렉터리다. 빌드 복사본에서 `api_server`, `api_key`,
  `review_base_url`, `theme_market_base_url` 만 바꾼다. 값은 출력하지 않는다.
- 랩은 이 저장소에서 띄운다(`LAB_DIR` 을 주면 그 디렉터리). 메모리: 랩 + 에뮬레이터(2GB) + Maestro 로 약 6GB.
- 웹뷰 플로(강의평 탭, 강의 상세의 강의평 시트, 테마 마켓)는 `cutover/web` 의 강의평(15174)·테마 마켓(15175) 서버가 떠 있을 때만 돈다
  (`node cutover/web/build/serve.mjs ev-web lab`, `theme-market lab`, 또는 run-all). 없으면 `skipped.txt` 에 남기고 건너뛴다.

## 실행

```bash
cd cutover/android
scripts/build-app.sh d81abb79          # 3.13.2 (Google Play 출시본, 태그 없음)
scripts/build-app.sh 577ae610          # 3.13.3-rc.2 (origin/release-3.13.3)
scripts/lab.sh start                   # 없으면 run-cutover.sh 가 띄운다. 새로 시드하려면 lab.sh reset
APP_VERSION=3.13.2 scripts/run-cutover.sh all
# 단계별: pre | down | post | post-survival | post-features | post-links | post-fresh
#   이어서 돌릴 때는 같은 REPORTS_DIR 을 준다. pre 는 랩이 v1 이어야 하고, 한 번의 pre→post 마다 lab.sh reset 이 필요하다.
scripts/emu.sh stop; scripts/lab.sh stop
```

결과는 `reports/<버전>-<시각>/`: 단계·페르소나별 Maestro JUnit 과 디버그 출력(실행 순번이 붙는다), `pre|post/shots/<persona>/*.png`
와 `diff/`, `down/<mode>/observations.tsv` 와 스크린샷, 단계별 `logcat.txt`(`.all` 은 전체), `traffic/<stage>.{tsv,summary.json,evidence.jsonl}`,
`migration-report.json`, `failures.txt`, `state.env`.

## 설계

에뮬레이터 하나에 앱 설치 하나라 세션은 한 번에 하나다. pre 에서 페르소나마다 로그인한 뒤 앱 데이터 디렉터리를
통째로 보관하고(`.build/state/pre-<persona>.tar`, 토큰이 들어 있어 git 밖) 뒤 단계에서 되돌린다. APK 는 pre 에서 한 번만 설치한다.

3.12.4 부터 서버가 내려가 있을 때 콜드 스타트하면 앱이 스스로 로그아웃한다(`RootActivity.onCreate` → `InitializeHomeUseCase`
실패 → `performLogout`). 그래서 down 실험은 보관본을 되돌린 복사본에서 하고, 생존 확인은 down 실험 뒤 v1 에서 다시 띄워
백그라운드에 둔 rich 프로세스로 한다. 이 프로세스는 down 동안 콜드 스타트되지 않고 컷오버를 넘긴다.

| 단계 | 랩 | 하는 일 |
|---|---|---|
| pre | v1 | 새로 설치 → 소셜 전용 kakao, google, apple, facebook 은 v1 토큰을 앱 저장소에 넣고(`appstate.sh inject-token`) 콜드 스타트 → friend, multi, newbie, unverified, rich 순서로 UI 로그인 → 대표 시간표(없으면 기본 이름이 아닌 것)를 현재 시간표로 → rich: 시간표 `E2E표<tag>`, 직접 만든 강의 `E2E직접<tag>`, unverified 에게 친구 요청 → (rich) 웹뷰 확인 → 기준 스크린샷 → 알림함 탭 기준선 → 토큰 확인 → 보관. unverified 는 미인증 이메일로 비밀번호 재설정 기준선 |
| down | down | 모드(503, refused, reset)마다: v1 에서 rich 를 띄워 백그라운드 → down → 재개(3초, 18초, 탭 이동 뒤) 관찰 → 콜드 스타트(5초, 25초) 관찰 → 두 번째 콜드 스타트 관찰. 판정하지 않고 기록한다. 끝에 생존 확인용 rich 를 v1 에서 띄워 백그라운드에 두고 down(503) |
| post | v2 | 컷오버를 넘긴 rich 프로세스 재개 → 같은 데이터로 콜드 스타트 생존 → 스크린샷 비교 → 다른 페르소나 보관본 복원 후 콜드 스타트 생존·비교 → 기능 워크 → 링크/푸시 → 새 흐름 |

기능 워크(기능마다 플로를 나눠 test case 하나씩):

| 기능 | 플로 |
|---|---|
| 친구 | 요청 수락(v1 에 앱이 보낸 요청, v1 시드의 대기 요청), 친구 시간표, 친구 이름 설정, 친구 삭제, 닉네임으로 요청 보내기 → google 이 거절 |
| 강의 검색 | 학점 필터·추가·제거, 자세히(강의 상세), 학년·분류 필터, 결과 없음 |
| 시간표 작성 | 직접 만든 강의 확인·수정·삭제·새로 만들기, 겹치는 강의 추가(덮어쓰기 확인 → 취소), 강의 비고·색 고치기, 강의 상세, 시간표 이름 변경·대표 지정/해제·복사·삭제·만들기, 다른 학기 시간표로 바꾸기, 서랍에서 시간표 테마 설정 |
| 관심강좌 | v1 에서 담은 목록, 검색에서 담기, 목록에서 시간표에 추가·삭제, 목록에서 빼기 |
| 빈자리 알림 | v1 에서 신청한 목록, 검색에서 신청, 편집으로 해제 |
| 강의 리마인더 | 리마인더 화면(수업 시작 시·없음, 10분 후·10분 전), 강의 상세에서 바꾸기 |
| 강의 일기장 | v1 에서 쓴 일기 목록·펼쳐 보기, 푸시(snutt://diary)로 연 일기 쓰기 → 지우기 |
| 강의평(웹뷰) | 강의평 탭·내 강의평, 강의 상세의 강의평 시트, 강의평 탭 검색 → 강의 강의평, 검색 결과의 강의평 시트 |
| 커스텀 테마 | 만들기(현재 시간표에 적용)·수정·삭제, v1 테마 상세(색 2개)·복제·색 추가, v1 에서 담은 테마 상세, 제공 테마 적용, 테마 마켓 담기 |
| 설정 | 푸시 설정, 약관·개인정보·개발자 정보(웹), 시간표 설정(교수 표시), 화면 모드, 내 계정(아이디·이메일), SNS 연동 상태(multi: 카카오·구글 연동 해제 표시), 닉네임 변경, 개발자 괴롭히기(랩 `/feedback` 에 닿는지) |
| 알림 | 알림함, 알림함에서 컷오버 전 알림 탭 |

고른 test case 만 pre → post 로 다시 돌리려면 `cutover/run-all.sh` 의 `ONLY`(docs/cutover-e2e.md "선택 실행")를 쓴다. run-all 이 `ANDROID_ONLY` 로 넘기면 `run-cutover.sh` 가 필요한 페르소나, 보관본, 앞 플로(`only_deps`)만 돈다.

플로 하나만 다시 돌리려면 `scripts/run-cutover.sh flow <보관본|-> <persona> features/<플로>.yaml [-e K=V ...]`(보관본을 되돌리고 앱을 띄운 뒤 돈다).

웹뷰(pre·post): 강의평 탭(앱이 심은 쿠키로 인증된 둘러보기·"내가 남긴 강의평"), 강의 상세 → 강의평 시트, 테마 마켓.
post 는 웹 E2E 의 webrich 가 올린 테마를 웹에서 담고 네이티브 "시간표 테마"의 담은 테마에 보이는지 본다.

링크: v1 시절 알림 deeplink 와 고정 링크를 푸시 탭으로 열고 도착 화면을 본다. v2 가 보내는 푸시(빈자리, 랩 `/trigger/deeplink`
로 만든 v2 모양의 timetable-lecture·bookmarks·diary)를 랩 캡처에서 꺼내 탭한다. rich 가 v1 에서 발급한 카카오 초대 토큰을
kakao(소셜 전용)가 연다(그 뒤 친구 목록에 rich 가 있어야 한다).

새 흐름: 새 가입 → 이메일 인증(랩 메일 코드) → 비밀번호 변경 → 콜드 스타트 유지 → 로그아웃 → 새 비밀번호 로그인 → 탈퇴 →
탈퇴 계정 로그인 거부, unverified 비밀번호 재설정(v1 기준선과 비교), rich 로그아웃 → 로그인 → 아이디 찾기(메일) →
비밀번호 재설정(8자 코드) → 새 비밀번호 로그인. 같은 랩의 웹 E2E 가 newbie·multi 를 바꾸므로 Android 는 이들을 생존 확인과 읽기에만 쓴다.

판정은 결정적인 것만: Maestro 단언, 스크린샷 픽셀 비교, 저장된 토큰 해시(`appstate.sh assert-token`), 랩 트래픽 요약.
알림함 탭은 pre(v1)에서 같은 확인을 돌려 기준선(`notif-taps.tsv`)을 남긴다. post 에서 실패했는데 v1 에서도 실패했으면 컷오버와
무관한 앱 동작으로 `app-findings.txt` 에, v1 에서 되던 것이 실패하면 `failures.txt` 에 남긴다.
트래픽 판정은 랩 `GET /traffic/summary?since=<pre 시작 표시>` 로 이 실행의 요청만 센다.

## 빌드가 출시본과 다른 점

- 빌드 타입은 출시본과 같은 `liveRelease`(R8, 리소스 축소, debuggable 아님, `BuildConfig.DEBUG=false`). 서명만 테스트 키(`.build/signing`)다.
- `app/src/live/` 설정 복사본에서 `api_server`(`http://10.0.2.2:18080/`), `api_key`(랩 `apiKeys.android`), 웹뷰 두 주소(`http://localhost:15174`, `http://localhost:15175/download`)만 바꾼다.
- 오버레이(`app/src/liveRelease/`): 랩 호스트(10.0.2.2, localhost, 127.0.0.1)만 평문 HTTP 허용하는 `networkSecurityConfig`,
  Firebase Analytics·Crashlytics 수집 끔(운영 Firebase 프로젝트로 테스트 이벤트가 가지 않게). Crashlytics 매핑 업로드 태스크 제외.
- 앱 소스 코드와 Gradle 스크립트는 그대로다(`git status` 가 깨끗한지 빌드가 확인한다).
- debug 빌드를 쓰지 않는 이유: `BuildConfig.DEBUG` 일 때만 도는 네트워크 로그 인터셉터(`NetworkLogger.createNewNetworkLog`)가
  down 의 평문 503 본문을 JSON 으로 읽다가 OkHttp 스레드에서 죽는다. 출시본에는 없는 동작이다.
- 에뮬레이터: Play 이미지가 아니라 google_apis 이미지(adb root). 시스템 언어는 en-US, 앱별 언어만 ko-KR.
  Gboard 를 끈다(앱 언어 힌트로 한국어 자판이 되어 Maestro 키 입력을 한글로 조합한다).

## 확인하지 못한 것

- 소셜 로그인 자체(카카오·구글·페이스북 SDK). 소셜 전용 사용자의 세션은 v1 토큰을 넣어 세우고 생존만 본다.
- 실제 FCM 수신: 랩이 FCM 대신 캡처한다. 푸시 탭은 서비스가 만드는 인텐트를 흉내 낸다.
- 홈 화면 위젯: 런처에 위젯을 놓는 단계가 런처 UI 끌어 놓기라 자동화하지 않았다.
