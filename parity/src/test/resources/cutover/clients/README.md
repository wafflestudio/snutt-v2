# 클라이언트 매니페스트

배포된 클라이언트 버전이 실제로 부르는 엔드포인트와 보내는 헤더, 응답 디코더가 요구하는 필드를 클라이언트 소스에서 뽑아 적은 데이터다.
cutover replay 테스트(`docs/cutover-e2e.md`)가 이 파일대로 요청을 만들고 응답을 검사한다. 파일 하나가 클라이언트 버전 하나다.

손으로 고칠 때는 클라이언트 소스의 해당 ref를 다시 확인하고 `source.ref`와 엔드포인트의 `source`를 함께 고친다.

## 형식

```yaml
client: android-3.13.2            # 파일 이름과 같은 고유 id
platform: android                 # android | ios | web
label: Android 3.13.2
source:
  repo: wafflestudio/snutt-android
  ref: d81abb79                   # 커밋 또는 태그
  files:                          # 근거로 읽은 파일(레포 루트 기준)
    - app/src/main/java/com/wafflestudio/snutt2/network/api/SNUTTRestApi.kt
apiKeyPlatform: android           # 레거시 apikey JWT의 string 클레임: ios | android | web
headers:                          # 모든 요청에 붙는 헤더. 값은 그대로 보낸다. 자리표시자: @{apikey} @{token}
  x-access-apikey: "@{apikey}"
  x-access-token: "@{token}"
  x-os-type: android
tokenWhenLoggedOut: empty         # 로그인 전 요청의 토큰 헤더: empty(빈 문자열로 보냄) | omit(헤더 없음)
spec: openapi/ios-4.3.3.json      # (선택) 응답을 이 OpenAPI 문서의 스키마로 검증하는 클라이언트. 같은 폴더 기준 경로
notes: |                          # (선택) 인증 방식, 토큰 보관 위치, 에러 처리 등 이 클라이언트만의 사정
endpoints:
  - name: getTableRecent          # 클라이언트 코드의 함수 이름이나 operationId
    method: GET
    path: /v1/tables/recent       # 호스트 뒤에 붙는 경로 전체. 클라이언트가 만드는 그대로(접두사 포함), 변수는 {이름}
    auth: true                    # 로그인한 토큰을 실어 보내는 호출이면 true
    startup: true                 # (선택) 앱을 켜서 첫 화면이 뜰 때까지 사용자 조작 없이 나가는 호출
    query: {year: 2026, semester: 3}        # (선택) 클라이언트가 붙이는 쿼리 이름과 예시 값
    body: {title: "예시"}                    # (선택) 클라이언트가 직렬화하는 필드 이름 그대로의 예시 바디
    success: [200]                # (선택) 클라이언트가 성공으로 받는 상태 코드. 생략하면 2xx
    response:                     # (선택) 디코더가 요구하는 것. 바디를 읽지 않으면 생략
      fields:
        - {path: "$._id", type: string, required: true}
        - {path: "$.lecture_list[*].class_time_json[*].day", type: int, required: true}
        - {path: "$.lecture_list[*].color.bg", type: string, required: false}
        - {path: "$[*].created_at", type: string, required: true, format: instant}
        - {path: "$.campus", type: string, required: false, enum: [GWANAK, YEONGEON]}
    source: SNUTTRestApi.kt:120   # 근거 위치
    notes: 실패하면 로그아웃된다   # (선택)
```

`response.fields` 규칙:

- `path`: `$`에서 시작한다. `.키`, `[*]`(배열의 모든 원소)만 쓴다. 중간 경로가 없거나 null이면 그 아래 필드는 검사하지 않는다(중간 경로가 필수면 그것도 따로 적는다).
- `type`: `string` | `int`(정수) | `number` | `boolean` | `object` | `array`.
- `required: true`: 키가 있고 null이 아니어야 한다(없거나 null이면 디코더가 예외를 던지는 필드). `false`: 있고 null이 아니면 타입·enum·format이 맞아야 한다.
- `enum`: 이 밖의 값이면 디코더가 예외를 던지는 경우에만 적는다. 모르는 값을 기본값으로 받는 enum은 적지 않는다.
- `format`: 문자열을 파싱하는 방식. `instant`(java.time.Instant.parse, `Z`나 오프셋 필수) | `offset-date-time` | `local-date-time`(오프셋 없음) | `local-date` | `iso8601`(Swift ISO8601, 소수 초 없음) | `iso8601-fractional`(소수 초 허용).
- 타입 선언만 있고 런타임에 검사되지 않는 것(TypeScript 타입)은 적지 않는다. 웹 클라이언트는 코드가 값에 기대는 것(예: `Number(id)`, `a.id === b.id` 비교)만 `notes`에 적는다.
