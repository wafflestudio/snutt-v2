// 대시보드가 처음 보는 사람에게 보여 줄 설명. 근거는 docs/cutover-e2e.md 와 각 클라이언트 README.
// 값이 바뀌면(버전, 페르소나, 구간) 여기와 문서를 같이 고친다.

export const PURPOSE =
  'snutt(v1)에서 snutt-v2로 서버를 바꿀 때, 이미 배포된 앱과 웹이 다시 로그인하지 않고 그대로 동작하는지 확인한다. 특히 기존 사용자가 앱을 못 쓰게 되는 일(로그아웃, 무한 로딩, 크래시)을 막는 것이 목표다.';

export const CLIENTS = [
  { id: 'android', name: 'Android 앱', versions: '3.13.2(출시), 3.13.3-rc.2(출시 대기)', how: '출시 커밋을 랩 주소로만 바꿔 릴리스 빌드, 에뮬레이터에서 Maestro로 조작', ran: true },
  { id: 'ios', name: 'iOS 앱', versions: '4.3.3(출시), 4.4.0 베타, 3.11.0(iOS 15, 16 사용자)', how: '맥이 없어 스크립트만 있고 한 번도 돌지 않았다. 1단계 API 응답 비교에는 포함', ran: false },
  { id: 'webclient', name: 'PC 웹', versions: 'snutt-webclient-prod-26.11.28-1', how: '배포 태그를 랩 주소로 빌드, Playwright(Chromium)', ran: true },
  { id: 'ev-web', name: '강의평 웹뷰', versions: 'prod/26.10.15-1', how: '앱이 띄우는 웹뷰. 쿠키로 인증을 넘기는 것까지 흉내 낸다', ran: true },
  { id: 'theme-market', name: '테마 마켓 웹뷰', versions: 'theme-market-prod-26.11.08.1', how: '앱이 띄우는 웹뷰. 내 테마 인식(userId)까지 본다', ran: true },
];

/** 2단계 회차(run-all.sh 1회)가 지나는 구간. 순서대로 돈다. 실제 출시 순서(스냅샷 → v1 중지 → 이관 → v2 기동)를 랩에서 그대로 재현한다. 1단계는 자체 랩에서 같은 구간을 따로 돈다. */
export const STAGES = [
  {
    id: 'pre',
    name: 'pre (v1)',
    backend: 'v1',
    what: '지금 운영 중인 v1 서버에 앱을 붙여 로그인하고 데이터를 만든다(시간표, 강의, 테마, 친구, 북마크 등).',
    check: '기준 화면, 글자, 스크린샷과 토큰을 저장한다. 여기서 실패하면 서버가 아니라 테스트나 앱 문제다.',
  },
  {
    id: 'down',
    name: 'down (서버 중단)',
    backend: '없음',
    what: 'v1을 내린 이관 시간(약 30분) 동안의 앱을 본다. 503 응답, 연결 거부, 연결 끊김 세 방식으로 내려 본다.',
    check: '앱이 저장된 로그인을 지우지 않는지, 백그라운드에서 돌아왔을 때 살아 있는지.',
  },
  {
    id: 'cutover',
    name: '컷오버 (이관)',
    backend: 'v1 → v2',
    what: '그 순간의 v1 데이터(Mongo, snutt-ev MySQL)를 실제 이관 코드로 v2 MySQL에 옮기고 v2를 띄운다.',
    check: '이관이 실패 없이 끝나는지. 같은 주소에서 백엔드만 v2로 바뀐다.',
  },
  {
    id: 'post',
    name: 'post (v2)',
    backend: 'v2',
    what: '앱을 다시 열어 v1 때 만든 세션과 데이터가 그대로인지 보고, 기능을 한 바퀴 쓰고, 새로 가입과 로그인도 해 본다.',
    check: '다시 로그인하지 않아도 되는지, 화면이 컷오버 전과 같은지, 서버가 5xx, 404/405, 인증 오류를 하나도 내지 않는지.',
  },
];

/**
 * post 구간의 하위 단계. Android·iOS·웹이 같은 이름, 같은 순서로 돈다(각 클라이언트의 run-cutover.sh, web/scripts/stage.mjs post).
 * heads: test case 실행 결과 이름(<head>/<페르소나 또는 환경>/…)의 첫 칸. 단계마다 끝에 트래픽 판정(traffic)을 한다.
 * by: 클라이언트별로 그 단계에서 하는 일. 없으면 그 클라이언트는 그 단계를 건너뛴다.
 */
export const POST_STEPS = [
  {
    id: 'survival',
    name: 'post-survival',
    title: '살아남았나',
    start: 'pre에서 보관한 앱·브라우저 상태를 되돌린다',
    startKind: 'restore',
    check: '다시 로그인하지 않아도 되고, 화면 글자와 스크린샷이 pre와 같고, 저장된 토큰이 그대로다.',
    dump: true,
    heads: ['survival', 'shots'],
    by: {
      android: '페르소나마다 보관본을 되돌려 콜드 스타트. 홈, pre에서 고른 시간표와 강의, 서랍 목록, 닉네임. rich는 컷오버 내내 켜 둔 앱을 다시 여는 것도 본다.',
      ios: '페르소나마다 시뮬레이터를 켜 콜드 스타트. 같은 확인과 스크린샷 비교(알림함만 경고).',
      web: 'PC 웹(로그인 유지, 로그인 유지 없이 연 탭, 소셜 전용 계정), 강의평·테마 마켓 웹뷰의 기존 세션.',
    },
  },
  {
    id: 'features',
    name: 'post-features',
    title: '기능을 쓸 수 있나',
    start: 'survival이 남긴 상태를 이어 쓴다',
    startKind: 'continue',
    check: '흐름에 적힌 화면이 모두 나타나고 바꾼 값이 반영된다.',
    dump: false,
    heads: ['features', 'webviews'],
    by: {
      android: 'v1 데이터(관심강좌, 빈자리 알림, 일기장, 알림) 확인, 직접 만든 강의, 검색 추가·삭제, 서랍 시간표 메뉴(이름, 대표, 복사, 삭제, 만들기), 테마, 설정, 닉네임, 알림함, 웹뷰, 친구 요청 수락과 친구 시간표, SNS 연동 상태.',
      ios: '친구 요청 수락과 친구 시간표, rich 기능 워크(시간표, 검색, 관심강좌, 빈자리, 테마, 설정 등), 이관된 알림 탭, 웹뷰.',
      web: 'PC 웹: pre 데이터 확인·수정·삭제, 기능 한 바퀴, 소셜 계정에 아이디 붙이기. 강의평: 좋아요, 신고, 쓰기·고치기·지우기, 검색. 테마 마켓: 내리기·게시, 담기.',
    },
  },
  {
    id: 'links',
    name: 'post-links',
    title: '링크와 푸시가 맞는 곳으로 가나',
    start: 'survival이 남긴 rich 상태를 이어 쓴다',
    startKind: 'continue',
    check: '도착 화면이 링크가 가리키는 화면이다.',
    dump: false,
    heads: ['links'],
    by: {
      android: '컷오버 전 v1 형식 알림 링크, v2가 새로 만든 푸시, 고정 주소 푸시를 눌러 딥링크 화면으로.',
      ios: '고정 링크, v1 알림 deeplink, v2 모양 링크, v2가 보낸 푸시를 시뮬레이터로 열어 도착 화면 확인.',
    },
  },
  {
    id: 'fresh',
    name: 'post-fresh',
    title: '새로 하는 일이 되나',
    start: '일부는 앱 데이터를 지운 새 휴대폰·새 브라우저',
    startKind: 'fresh',
    check: '메일이 오고 흐름에 적힌 화면이 모두 나타난다. 측정용 프로브는 v1 결과와 같아야 한다.',
    dump: false,
    heads: ['fresh'],
    by: {
      android: '새 계정 가입·이메일 인증·비밀번호 변경·탈퇴, rich 로그아웃·아이디 찾기·비밀번호 재설정, kakao의 v1 친구 초대 링크, 인증하지 않은 이메일로 재설정 요청(프로브).',
      ios: 'rich 재로그인, newbie의 v1 카카오 초대 링크·비밀번호 변경·탈퇴·새 가입, friend의 아이디 찾기·비밀번호 재설정.',
      web: 'PC 웹: 탈퇴, 로그아웃·다시 로그인, 가입, 아이디 찾기, 비밀번호 재설정·변경. 강의평: 인증하지 않은 사용자의 이메일 인증.',
    },
  },
];

export const LAYERS = [
  {
    id: 1,
    name: '1단계 API 응답 비교',
    what: '앱 코드를 돌리지 않고, 앱별 API 목록(각 앱 소스에서 옮겨 적은 호출 목록)을 v1과 v2에 똑같이 보내 응답을 비교한다.',
    judge: '응답이 그 앱의 디코더 규칙(필드, 타입, 필수 여부)을 만족하는지, v1 응답과 같은지. 다른 곳이 하나라도 있으면 FAIL. 찾은 차이는 따로 떼어 재현 테스트로도 둔다.',
    covers: '모든 앱(iOS 포함 9개 클라이언트 버전), 모든 페르소나. 빠르고 넓다.',
    run: './gradlew :parity:cutoverTest :parity:cutoverKnownFailureTest (대시보드 "1단계 실행")',
  },
  {
    id: 2,
    name: '2단계 실제 앱',
    what: '배포된 앱과 웹을 그대로 빌드해 랩에 붙이고 사람이 쓰듯 조작한다.',
    judge: '화면 단언, 컷오버 전후 글자와 스크린샷 비교, 저장된 토큰, 랩 트래픽 로그(5xx, 404/405, 인증 오류 0건).',
    covers: 'Android, PC 웹, 강의평 웹뷰와 테마 마켓 웹뷰. iOS는 스크립트만 있다.',
    run: 'cutover/run-all.sh (대시보드 "2단계 실행". 1단계와 3단계는 돌리지 않는다)',
  },
  {
    id: 3,
    name: '3단계 AI agent 자유 사용 시험',
    what: 'AI 에이전트가 정해진 순서 없이 정해진 시간 동안 앱을 자유롭게 써 본다.',
    judge: 'AI의 판단이 아니라 스크립트가 랩 트래픽 로그와 크래시 로그로만 판정한다.',
    covers: 'Android, 컷오버 뒤 v2.',
    run: 'claude -p "/cutover-explore": explore.sh start → 앱 사용 → explore.sh finish (대시보드 "3단계 실행")',
  },
];

export const PERSONAS = [
  { id: 'rich', who: '데이터가 많은 로컬 사용자: 이메일 인증, 여러 학기 시간표, 직접 만든 강의, 북마크, 테마, 빈자리 알림, 일기장, 리마인더, 딥링크 알림, 강의평', usedBy: 'Android' },
  { id: 'webrich', who: 'rich와 같은 구성. 웹 스위트 전용(같은 사용자를 두 클라이언트가 동시에 바꾸지 않게)', usedBy: '웹' },
  { id: 'friend', who: 'rich와 친구인 로컬 사용자(대표 시간표, 내 테마)', usedBy: 'Android, 웹' },
  { id: 'newbie', who: '방금 가입해 데이터가 없는 사용자. post에서 탈퇴까지 해 본다', usedBy: 'Android, 웹' },
  { id: 'unverified', who: '이메일을 등록했지만 인증하지 않은 사용자', usedBy: 'Android, 웹' },
  { id: 'multi', who: '로컬 + 카카오 + 구글 로그인을 모두 가진 사용자. post에서 비밀번호를 바꾼다', usedBy: 'Android, 웹' },
  { id: 'kakao, google, apple, facebook', who: '그 소셜 로그인으로만 가입한 사용자', usedBy: 'Android, 웹' },
  { id: 'admin', who: '관리자. 랩이 알림과 일기장 푸시를 보낼 때 쓴다', usedBy: '랩' },
  { id: 'dump-*', who: '운영 덤프 lab에서만 있다. 분포 분석으로 고른 실제 사용자(로그인 수단·기기·데이터 양의 전형과 경계). 토큰 주입으로 생존만 본다. dump-guest는 이관 규칙상 v2에서 로그아웃이 기대값이다', usedBy: 'Android(덤프 모드)' },
  { id: 'seed-*', who: '서버 parity 테스트의 시드 사용자. 1단계에서 데이터 모양을 넓게 덮는다', usedBy: '1단계' },
];

export const STATUSES = [
  { id: 'passed', name: 'PASS', meaning: '기대대로 동작했다' },
  { id: 'failed', name: 'FAIL', meaning: '기대결과와 다르게 동작했고, 아직 아무도 상태를 정하지 않았다' },
  { id: 'known', name: 'KNOWN ISSUE', meaning: 'FAIL을 사람이 보고 알고 있는 문제로 정했다(고칠지는 중요도를 보고 따로 정한다)' },
  { id: 'accepted', name: '이슈 아님', meaning: 'FAIL을 사람이 보고 v1과 달라도 괜찮다고 정했다' },
  { id: 'observed', name: '기록용', meaning: '판정하지 않고 기록만 하는 흐름(예: v1에서도 실패하는 동작을 비교용으로 남김)' },
  { id: 'notrun', name: '미실행', meaning: '정의됐지만 돌지 않았다. 2단계는 고른 회차에서(iOS 전부, 일부 클라이언트만 돌린 회차), 1·3단계는 가장 최근 실행에서' },
  { id: 'unselected', name: '고르지 않음', meaning: '선택 실행 회차(run-all.sh ONLY)에서 고르지 않은 2단계 test case. 준비로 같이 돌았어도 집계와 판정에 넣지 않는다' },
];

export const ARCH = {
  front: '랩 고정 주소 :18080',
  control: '랩 조작 API :18081',
  controlWhat: '서버 구간 전환, 메일, 푸시, 피드백 캡처, 트래픽 로그',
  backends: [
    { phase: 'v1', name: 'v1', detail: 'snutt(Kotlin + MongoDB) + snutt-ev(MySQL)' },
    { phase: 'down', name: '중단', detail: '503 응답, 연결 거부, 연결 끊김' },
    { phase: 'v2', name: 'v2', detail: 'snutt-v2(MySQL), v1 호환 경로 /v1/**' },
  ],
};

/** Maestro 흐름 파일 이름 → 사람이 읽는 이름 (Android, iOS 공용) */
export const FLOW_TITLES = {
  pre_login: '새로 설치한 앱에서 로그인하고 볼 시간표 고정',
  pre_state_rich: 'post에서 확인할 데이터를 앱으로 만들기',
  pre_state_primary: 'post에서 확인할 데이터를 앱으로 만들기',
  snapshots: '읽기 전용 화면 스크린샷(pre와 post 픽셀 비교)',
  snapshots_rich: '읽기 전용 화면 스크린샷(rich 전용 화면)',
  down: '서버가 내려간 동안 앱 사용',
  down_navigate: '서버가 내려간 동안 탭을 옮겨 요청 일으키기',
  foreground: '백그라운드에서 앱 다시 열기',
  post_resume: '컷오버 전부터 켜 둔 앱을 다시 열어도 로그인 유지',
  post_survival: '앱을 새로 켜도(콜드 스타트) 로그인과 시간표 유지',
  post_expect_logout: '토큰을 옮기지 않는 사용자는 콜드 스타트하면 로그아웃(운영 덤프의 dump-guest 등)',
  post_relogin: '로그아웃 뒤 다시 로그인',
  post_walk_primary: '컷오버 뒤 주요 화면 한 바퀴',
  post_web: '컷오버 뒤 웹뷰(강의평, 테마 마켓)',
  account_nickname: '닉네임 바꾸기',
  bookmark_add: '검색 결과에서 관심강좌 담기',
  bookmark_remove: '관심강좌 목록에서 빼기',
  bookmark_to_timetable: '관심강좌 목록에서 시간표에 추가하고 다시 빼기',
  diary_detail: 'v1에서 쓴 강의 일기 펼쳐 보기',
  diary_write: '푸시로 연 강의 일기 쓰기',
  diary_delete: '강의 일기 지우기',
  display_mode: '화면 모드 바꾸기',
  feedback_send: '개발자 괴롭히기(피드백 보내기)',
  friends_decline: '받은 친구 요청 거절',
  friends_delete: '친구 목록에서 삭제',
  friends_display_name: '친구 이름 설정',
  lecture_color_edit: '시간표 강의 색 바꾸기',
  lecture_remark_edit: '시간표 강의 비고 고치기',
  lecture_time_conflict: '시간이 겹치는 강의 추가(덮어쓰기 확인)',
  reminder_from_lecture: '강의 상세에서 리마인더 바꾸기',
  reminders_options: '강의 리마인더 선택지(10분 전, 10분 후)',
  review_from_search: '검색 결과에서 강의평 웹뷰 열기',
  reviews_search: '강의평 탭에서 강의 검색 → 강의평',
  search_filter: '검색 필터(학년, 분류)',
  search_lecture_detail: '검색 결과의 강의 상세(자세히)',
  search_no_result: '결과 없는 검색',
  theme_builtin_apply: '제공 테마를 현재 시간표에 적용',
  theme_color_add: 'v1에서 만든 테마에 색 추가',
  theme_downloaded_detail: 'v1에서 담은 테마 상세',
  theme_duplicate: '테마 복제하고 복제본 삭제',
  theme_v1_detail: 'v1에서 만든 테마 상세(이름, 색)',
  timetable_settings: '시간표 설정(강의 정보 표시)',
  timetable_theme_drawer: '서랍에서 시간표 테마 설정',
  vacancy_add: '검색 결과에서 빈자리 알림 신청',
  vacancy_remove: '빈자리 알림 편집으로 해제',
  bookmarks_verify: 'v1에서 담은 관심강좌가 보인다',
  change_password: '비밀번호 바꾸기',
  custom_lecture: '직접 만든 강의 추가, 수정, 삭제',
  custom_lecture_create: '직접 강의 만들기',
  custom_lecture_delete: '직접 만든 강의 고치고 지우기',
  delete_account: '회원 탈퇴',
  diary_list: 'v1에서 쓴 강의 일기가 보인다',
  drawer_row_menu: '서랍에서 시간표 메뉴 열기',
  find_id: '아이디 찾기 메일',
  friend_request: '닉네임으로 친구 요청 보내기',
  friends_request: '닉네임으로 친구 요청 보내기',
  friends_accept: '친구 요청 수락',
  friends_view: '친구 목록과 친구의 대표 시간표 보기',
  lecture_detail: '강의 상세 보기',
  lecture_list_has: '현재 시간표에 강의가 있는지(없는지)',
  my_account: '내 계정 화면',
  notifications: 'v1 시절 알림이 알림함에 보인다',
  notification_tap: '알림을 눌러 딥링크 화면으로 이동',
  push_tap: '푸시를 눌러 딥링크 화면으로 이동',
  push_prefs: '푸시 알림 설정 바꾸기',
  reminders: '강의 리마인더 설정',
  reset_password_request: '비밀번호 재설정 메일 요청',
  reset_password_complete: '메일 코드로 비밀번호 재설정 완료',
  review_from_lecture: '강의 상세에서 강의평 웹뷰 열기',
  reviews_web: '강의평 탭(웹뷰)이 로그인된 상태로 열린다',
  reviews_native: '강의평 네이티브 화면',
  search_add_remove: '검색과 필터 → 강의 추가와 삭제',
  select_timetable: '서랍에서 다른 시간표 고르기',
  settings_pages: '약관, 개인정보, 회원 페이지, 시간표 설정, 화면 모드',
  signup: '회원가입',
  signup_verify_start: '가입 뒤 이메일 인증 시작',
  signup_verify_code: '메일 코드로 이메일 인증',
  social_link_state: 'SNS 계정 연동 상태',
  theme_create: '테마 만들기',
  theme_edit_delete: '테마 고치고 지우기',
  theme_custom: '내 테마 만들고 고치기',
  theme_market: '테마 마켓(웹뷰)이 로그인된 상태로 열린다',
  theme_market_download: '테마 마켓에서 테마 담기',
  theme_verify: '내 테마가 그대로 있다',
  timetable_copy: '시간표 복사',
  timetable_create: '시간표 만들기',
  timetable_delete: '시간표 삭제',
  timetable_menu: '시간표 메뉴(이름 변경, 복사, 대표 지정, 삭제)',
  timetable_primary: '학기 대표 시간표 지정과 해제',
  timetable_rename: '시간표 이름 바꾸기',
  timetable_view: '시간표 보기',
  vacancy_verify: 'v1에서 신청한 빈자리 알림이 보인다',
  expect: '링크나 푸시를 연 뒤 도착 화면 확인',
};

/** 재현 테스트(CutoverKnownFailureTest)가 하는 일. 테스트 이름만으로는 When 이 드러나지 않아 적어 둔다. */
export const REPRO_WHEN = {
  'ios-3.11-unprefixed-paths': ['iOS 3.11.0 헤더와 rich 토큰으로 /course_books, /notification/count, /tags/2026/3 을 /v1 없이 부른다'],
  'ios-3.11-empty-instructor': ['iOS 3.11.0 헤더와 friend 토큰으로 friend 의 대표 시간표(GET /v1/tables/{id})를 읽는다', '강사 미정 강의에 instructor 키가 있는지 본다'],
  'notification-deeplink-v2-ids': ['rich 의 알림 목록(GET /v1/notification)을 읽는다', '알림 deeplink 의 id 들을 컷오버 전 v1 응답과 비교한다'],
  'v1-friend-link': ['컷오버 전에 v1이 rich 에게 발급한 친구 초대 링크 토큰으로, newbie 가 POST /v1/friends/accept-link/{token} 을 부른다'],
  'custom-theme-color-out-of-range': ['색이 적은 사용자 테마를 쓰는 시간표를 컷오버 전후로 읽는다', '각 강의의 색(colorIndex, color)을 v1 응답과 비교한다'],
  'web-pc-undefined-instructor': ['PC 웹이 보내는 강의 검색 요청을 보내고, 강사가 비어 있는 강의의 instructor 필드를 본다'],
  'masked-email-reset-silent': ['PC 웹처럼 아이디로 이메일을 확인한 뒤, 돌려받은 가린 주소(lab*****@snu.ac.kr) 그대로 재설정 메일을 요청한다'],
  'unverified-email-reset-silent': ['이메일을 인증하지 않은 사용자(unverified)의 이메일로 재설정 메일을 요청한다'],
};
