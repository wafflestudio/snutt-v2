# 테스트 컨벤션

새 테스트를 쓰기 전에 이 문서를 읽고 따른다. 공용 도구는 `core/src/testFixtures/kotlin/com/wafflestudio/snutt/core/test/`에 있다.

## 원칙

- 의미 없는 unit test를 늘리지 않는다. 골든패스 통합테스트를 먼저 쓰고, 거기서 사이드케이스를 넓힌다.
- v2가 직접 만든 데이터가 도메인 규칙을 어긴 상황은 테스트하지 않는다. 마이그레이션된 레거시 데이터와 외부 입력(sugang 엑셀, 클라이언트 요청)은 규칙을 어길 수 있으므로 테스트한다.
- MySQL·Redis는 실제 컨테이너(`IntegrationContainers`)를 쓴다. H2나 임베디드 Redis는 쓰지 않는다.
- 결과가 매번 같아야 한다. 시각은 `MutableClock`으로 고정하고, 난수는 seed를 고정한다. `Thread.sleep`은 쓰지 않는다. 기다려야 하면 조건을 polling한다.
- 실행시간은 assert하지 않는다. 쿼리 수처럼 매번 같은 값을 assert한다.
- `@Disabled`, `test.skip`, TODO, 빈 테스트, assert 없는 테스트는 완료로 치지 않는다.

## 실행과 CI

- `./gradlew ktlintCheck test`가 PR CI다. `.github/workflows/ci.yml`이 develop·prod 대상 PR과 develop·prod push에서 `lint`(`./gradlew ktlintCheck`)와 `test`(`./gradlew test`) job을 돌리고, 둘 다 통과해야 배포 job이 돈다(배포 게이트).
- 테스트 JVM 타임존은 운영과 같은 UTC로 고정되어 있다(`user.timezone=UTC`). 로컬 타임존에 기대지 않는다.

## 베이스 클래스 고르기

| 상황 | 베이스 |
|---|---|
| api/v1compat HTTP 또는 서비스 통합테스트 | `AbstractApiIntegrationTest` (api 모듈, RANDOM_PORT, `get`/`post`/`register` 헬퍼) |
| 구앱(v1compat)과 신앱(v2)을 함께 부르는 시나리오 | `AbstractV1CompatTest` (`v1Get`/`v1Post` 등 레거시 apikey·토큰 헤더, 이관 사용자 `migratedUser`, `idV1`/`v2Id`) |
| batch 잡 통합테스트 | `AbstractBatchIntegrationTest` (batch 모듈) |
| Spring 없이 되는 순수 로직(파서, 계산) | 베이스 없음. 외부 입력 파싱처럼 경계가 분명한 것만 쓴다 |
| migration | `MigrationIntegrationTest`처럼 컨테이너를 직접 띄운다. 이미지는 `TestImages` 상수를 쓴다 |

`AbstractIntegrationTest`(공통 루트)가 해 주는 것:
- 매 테스트 전에 모든 테이블을 비우고(빌트인 테마 제외) Redis를 `FLUSHALL`하고 `clock`을 시스템 시각으로 되돌린다.
- `pushClient`, `mailClient` mock (기본 스텁: 발송 성공).
- `wireMock`: 외부 HTTP API mock 서버. 매 테스트 전에 stub과 요청 기록을 지운다(아래 "mock 경계").
- `clock: MutableClock`, `fixtures: ScenarioFixtures` 주입.
- DataSource를 datasource-proxy로 감싼다(쿼리 수 측정용).

### 컨텍스트 캐시 규칙 (중요)

Spring 컨텍스트는 모듈마다 한 번만 떠야 한다. 지금 api 1개, batch 1개다.
- 테스트 클래스에 `@MockitoBean`, `@MockitoSpyBean`, `@Import`, `@TestPropertySource`, `@DirtiesContext`, `@SpringBootTest(properties=...)`를 새로 달지 않는다. 하나라도 다르면 컨텍스트가 하나 더 뜬다(수십 초, 메모리 수백 MB).
- 새 mock이 필요하면 모듈 베이스(`AbstractApiIntegrationTest`, `AbstractBatchIntegrationTest`)에 추가한다. 스텁하지 않은 mock은 기본값(null, 0, 빈 컬렉션)을 돌려주고 매 테스트 뒤 reset되므로 다른 테스트에 영향이 없다.
- 이미 베이스에 있는 빈 mock: 공통 `pushClient`, `mailClient`, api `uploadUriIssuer`. batch 베이스에는 빈 mock이 없다.
- api 테스트 컨텍스트는 `snutt.scheduling.enabled=false`로 `@Scheduled`를 끈다. 스케줄러는 `ReminderScheduler.fireDueReminders()`처럼 직접 호출한다.
- 두 베이스 모두 `spring.http.clients.read-timeout=1s`다(운영 api 5초, batch 30초). batch는 빈자리 잡의 대기(`snutt.vacancy.chunk-delay`, `overload-retry-delay`)도 0에 가깝게 줄인다.

## mock 경계

- 외부 HTTP API는 빈이 아니라 네트워크 경계에서 WireMock(`core.test.external.ExternalApiMock`)으로 mock한다. HTTP 호출, 응답 파싱, 오류 처리까지 프로덕션 코드를 그대로 탄다.
- FCM(`PushClient`), 메일(`MailClient`), OCI 업로드(`UploadUriIssuer`)처럼 SDK가 경계인 것은 빈 mock을 그대로 쓴다.
- 우리 코드의 서비스나 리포지토리는 mock하지 않는다. 실제 DB와 Redis를 통과시킨다.

### WireMock 쓰는 법

- 서버는 JVM당 하나다. `ExternalApiMockConfig`가 외부 base URL 설정을 모두 이 서버로 돌린다. 서비스마다 경로 접두사가 다르다(`ExternalService`).
- 매 테스트 전에 `AbstractIntegrationTest`가 stub과 요청 기록을 지운다. 테스트에서는 `wireMock`으로 stub하고 검증한다.
- stub 경로는 `ExternalApiMock.path(ExternalService.X, "/프로덕션이/부르는/경로")`로 만든다. 모듈별 헬퍼가 있다.
  - batch: `SugangSnuStubs`(`sugang`). 수강편람 조건, 엑셀, 강좌 상세, 메인·검색 페이지, SNU 지도.
  - api: `SocialProviderStubs`(Google·Kakao·Facebook·Apple JWKS·GitHub Issues), `OidcTestIssuer`(테스트 RSA 키쌍으로 JWKS와 id_token 생성).
- stub하지 않은 요청은 WireMock이 404를 준다. 호출되면 안 되는 API는 `wireMock.verify(0, ...)`나 요청 수로 확인한다.
- 매 테스트 뒤 `AbstractIntegrationTest`가 stub과 맞지 않은 요청이 없었는지 검사한다(404를 삼키는 클라이언트가 있어서다). 404 응답을 검증하려면 404를 stub한다.
- OIDC JWKS 캐시(`OidcJwtVerifier`)는 api 베이스가 매 테스트 전에 비운다. 비우는 함수는 `internal`이라 core testFixtures의 `OidcTestSupport.clearJwksCache`로 부른다(testFixtures는 core main과 같은 Kotlin 모듈로 묶인다).
- 새 외부 연동을 추가하면: base URL을 yml 설정값으로 빼고(운영 기본값 유지), `ExternalService`와 `ExternalApiMockConfig`에 항목을 추가한다.

### 외부 연동 테스트에서 볼 것

골든패스와 함께 타임아웃, 5xx, 4xx(토큰 만료 등), 응답 형식 이상(필드 누락·빈 엑셀·잘린 바디)을 넣고, 시스템이 어떻게 끝나야 하는지(배치 중단, 부분 반영 없음, 에러 코드)를 assert한다.

- 타임아웃: `withFixedDelay(1_500)`(read-timeout 1초보다 조금 길게). 대기는 WireMock 쪽이라 `Thread.sleep`이 아니다.
- **RestClient는 Apache HttpClient 5 위에서 돈다**(firebase-admin이 끌어와 Spring Boot가 자동 선택). 기본 재시도가 켜져 있어 **429·503은 1초 뒤 한 번 더 보낸다(POST 포함)**. 500·502·타임아웃은 재시도하지 않는다. 그래서:
  - "5xx면 실패" 테스트는 500을 쓴다. 503을 쓰면 1초 늦어지고, 시나리오 stub이면 재시도가 다음 응답을 먹어 의도와 다른 경로를 탄다.
  - 멱등이 아닌 POST(GitHub 이슈 생성, `FeedbackService`)는 재시도를 끈 request factory를 쓴다. 새로 멱등이 아닌 외부 호출을 추가하면 같이 끈다.
  - 재시도 여부는 `FeedbackIntegrationTest`(재시도 안 함), `SugangSnuSyncJobTest`(엑셀 다운로드 POST는 재시도함)의 503 테스트가 고정한다.
- 상태가 바뀌는 응답(실패 후 성공)은 WireMock 시나리오로 만든다. 예: `SugangSnuStubs.searchPageSequence`.

### fixture

- 실제 응답 형태를 `src/test/resources/fixtures/<서비스>/`에 둔다. 출처와 손본 내용은 같은 폴더의 `README.md`에 적는다.
- sugang fixture는 실제 사이트에서 받은 것이다(엑셀은 `.xls`). 프로그램으로 엑셀을 만드는 `SugangXlsxFixture`는 행 내용을 마음대로 정해야 할 때 쓴다.
- OAuth·GitHub fixture는 공식 문서 예시 형태로 만든 것이다. 실제 토큰·계정 값은 넣지 않는다.

## 시간: `MutableClock`

프로덕션 코드는 현재 시각을 주입받은 `java.time.Clock` 빈으로만 읽는다(`core/common/time/ClockConfig`). `Instant.now()`, `LocalDateTime.now()`, `System.currentTimeMillis()`를 새로 쓰지 않는다. 학기는 `SemesterCalendar.current(clock)`/`next(clock)`으로 구한다.

테스트에서는 `Clock` 빈이 `MutableClock`(`@Primary`)으로 바뀐다.

```kotlin
clock.setKst(LocalDateTime.of(2026, 9, 15, 9, 50))   // KST 벽시계로 고정 (= 00:50Z)
clock.setInstant(Instant.parse("2026-09-15T00:50:00Z"))
clock.advance(Duration.ofMinutes(10))                 // 고정한 채로 이동
clock.nowKst()                                        // ZonedDateTime(KST)
```

- 기본은 시스템 시각을 따른다. 시간에 따라 결과가 달라지는 테스트는 반드시 고정한다. 매 테스트 전에 자동으로 `reset()`된다.
- KST 자정이나 학기 시작일 같은 경계는 `setKst`로 경계 직전과 직후를 둘 다 잡는다. 예: `LocalDateTime.of(2026, 8, 31, 23, 59)`, `LocalDateTime.of(2026, 9, 1, 0, 0)`.
- Clock을 따르지 않는 시각(실제 시스템 시각을 쓴다):
  - Hibernate `@CreationTimestamp`/`@UpdateTimestamp`(`BaseEntity`의 `created_at`, `updated_at`, `LectureRegistrationStatus`)
  - `User` 생성자 기본값 `lastLoginAt`, `notificationCheckedAt`(`core/domain/user/model/User.kt`, 엔티티라 빈 주입 불가)
  - `OciUploadUriIssuer`의 업로드 URL 만료 시각(dev/prod 프로파일 전용, 테스트에서는 `uploadUriIssuer` mock)
  - OIDC id_token의 `exp`·`iat` 검사(`OidcJwtVerifier`, jjwt가 시스템 시각으로 본다). 테스트 토큰은 `OidcTestIssuer`가 실제 현재 시각 기준으로 만든다.
  - `migration` 모듈의 `Instant.now()` 전부(일회성 이관 도구, Spring 컨텍스트 테스트 아님)
  - DB의 `NOW()`, Redis TTL
- 이 값들과 Clock 시각을 비교하는 로직을 테스트할 때는 해당 컬럼을 JDBC로 직접 세팅한다(예: `MailLogIntegrationTest`). `User`를 만든 뒤 시각이 중요하면 필드를 명시적으로 넣는다.

## 쿼리 수: `assertQueryCount`

```kotlin
import com.wafflestudio.snutt.core.test.query.assertQueryCount

val detail = assertQueryCount(select = 5, insert = 0, update = 0, delete = 0) {
    get("/v2/timetables/$timetableId", token)
}
```

- null인 종류는 검증하지 않는다. `total`로 전체를 볼 수도 있다. 개수만 필요하면 `recordQueries { }`가 `(결과, RecordedQueries)`를 돌려준다.
- JDBC 실행 단위로 센다. JDBC batch 한 번은 1개다.
- 스레드와 관계없이 모으므로 RANDOM_PORT 서버 스레드의 쿼리도 센다. 블록 안에서는 비동기 작업이 DB를 건드리지 않게 한다.
- 실패 메시지에 실행된 SQL 전체가 찍힌다. 기대값은 그 목록을 보고 N+1이 아닌지 확인한 뒤 정한다.
- 예시: `TimetableIntegrationTest`의 `custom 강의와 customization override`.

### N+1 고정: `assertQueryCountStable`

조회 엔드포인트는 "데이터가 늘어도 쿼리 수가 같다"를 고정한다. 요청을 한 번 보내고, `grow`로 응답에 들어갈 데이터를 늘린 뒤 다시 보내 두 번 모두 기대값과 같은지 본다. 쓰기 쿼리는 기본 0이다.

```kotlin
val (before, after) =
    assertQueryCountStable(select = 3, grow = { repeat(4) { befriend(fixtures.user()) } }) {
        body(get("/v2/friends?state=ACTIVE", token))
    }
assertEquals(1, before.size())
assertEquals(5, after.size())   // grow가 응답에 실제로 반영됐는지 꼭 확인한다. 안 하면 검증이 빈다.
```

- 주요 엔드포인트(v2와 v1compat)는 `api/.../querycount/QueryCountIntegrationTest`에 모여 있다. PR CI에서 돈다.
- 실패 메시지에 늘리기 전후 SQL 목록이 둘 다 찍힌다. 늘린 뒤에만 반복되는 쿼리가 있으면 N+1이다.

### 새 쿼리를 추가하거나 바꾸면

- **조회 엔드포인트면** `QueryCountIntegrationTest`에 `assertQueryCountStable` 테스트를 추가한다. 목록이면 `grow`로 행을 늘려 쿼리 수가 그대로인지 본다.
- 기대값이 바뀌면 커밋 메시지에 이유를 적는다. 예: v2 인증은 access token만 보고 사용자 행을 읽지 않는다(#93). v1compat은 ObjectId↔PK 변환(`V1IdRepository`)을 요청당 한 번 더 한다(#83).

## 시나리오 fixture: `ScenarioFixtures`

학기 개설부터 시간표에 강의를 넣는 데까지를 몇 줄로 쓴다. api와 batch 테스트 모두 `fixtures`로 바로 쓸 수 있다.

```kotlin
val autumn = fixtures.coursebook(2026, Semester.AUTUMN)
val lecture = fixtures.lecture(autumn, courseTitle = "운영체제", times = listOf(ClassPlaceAndTime(DayOfWeek.MONDAY, "301-101", 600, 675))) {
    instructor = "김교수"; quota = 40
}
val user = fixtures.user("alice")                   // email = alice@snu.ac.kr, 인증됨
val timetable = fixtures.timetable(user, autumn)    // 대표 시간표
fixtures.addLecture(timetable, lecture)
```

- 리포지토리로 바로 저장하므로 서비스 규칙(시간 겹침, 리마인더 재계산)을 거치지 않는다. 그 규칙을 검증하려면 API나 서비스를 호출한다.
- 액세스 토큰이 필요한 HTTP 테스트는 `register(localId)`(api 베이스)로 가입한다.
- 강의와 수업시간만 저장하려면 `saveLectureWithTimes(...)`(`core.test.fixture`)를 쓴다.
- 필요한 엔티티가 없을 때만 메서드를 추가한다. 쓰는 곳이 하나뿐이면 그 테스트 안에 둔다.

## 동시성: `runConcurrently`, `LockContention`

"이 락이 이 race를 막는다"를 좁게 증명한다. 도구는 `core.test.concurrency`에 있고, 시나리오와 테스트는 `api/src/test/.../api/concurrency/`에 있다.

```kotlin
import com.wafflestudio.snutt.core.test.concurrency.runConcurrently

// 스레드 5개를 latch 하나로 동시에 출발시킨다. 결과와 예외를 인덱스 순서로 모은다.
val outcome = runConcurrently(5) { index -> service.addLecture(userId, timetableId, TimetableLectureAddRequest(lectureIds[index])) }
outcome.assertOutcome(successes = 1, ErrorType.LECTURE_TIME_OVERLAP)
```

- `assertOutcome(successes, errorType)`는 성공 수를 확인하고, 나머지가 모두 그 `ErrorType`의 `SnuttException`인지 확인한다. 데드락, lock wait timeout, unique 위반(`DataIntegrityViolationException`, 즉 500)이 섞이면 원인을 붙여 실패한다.
- 30초 안에 끝나지 않으면 데드락이나 락 대기로 보고 실패한다.
- 결과는 불변식으로 검증한다. 성공 수와 최종 DB 상태(행 수, 집계값)를 본다.

DB 락은 `LockContention.holdThenContend`로 검증한다. latch만 쓰면 요청이 실제로 겹칠지 스케줄러 운에 달린다.

```kotlin
val contention = LockContention(transactionManager, entityManagerFactory)
contention.holdThenContend(contenders = 4, holder = { request(0) }, contender = { request(it) })
```

1. holder가 트랜잭션 안에서 서비스를 호출하고 flush한 뒤 커밋하지 않고 멈춘다. 서비스가 잡은 락(FOR UPDATE, insert·update한 행)은 holder가 계속 쥐고 있다.
2. contender 4개를 동시에 출발시킨다.
3. contender 각각이 InnoDB 락을 기다리거나(root 연결로 `performance_schema.data_lock_waits`를 본다) 이미 끝났으면 holder를 커밋한다.

이렇게 하면 contender는 매번 holder가 커밋하기 전에 출발한다. 락이 없거나 락을 잡기 전에 읽은 스냅숏으로 판단하면 매번 불변식이 깨진다. 결과의 0번은 holder, 1..N은 contender다.

- 서비스가 `@Transactional(isolation = READ_COMMITTED)`이면 `isolation`을 같게 넘긴다. 바깥 트랜잭션에 참여한 메서드의 isolation은 무시되기 때문이다.
- 커넥션을 N+1개 쓰므로 contender는 Hikari 풀(기본 10)보다 충분히 적게 둔다. PR CI는 4개를 쓴다.
- Redis 락(`SchedulerLock`, 인증코드 발송 제한)은 DB 대기가 없으므로 `runConcurrently`와 `pollUntil`로 검증한다. 락 안에서 다른 스레드가 모두 시도할 때까지 `pollUntil`로 기다리면 겹침을 보장할 수 있다.
- 기다릴 때는 `pollUntil { 조건 }`을 쓴다. `Thread.sleep`으로 타이밍을 맞추지 않는다.

`whileContended`를 주면 contender가 락을 기다리는 동안(holder 커밋 직전) 다른 스레드에서 요청 하나를 커밋한다. "잡이 대상을 고른 뒤 락을 기다리는 사이 다른 요청이 끼어든다"를 재현할 때 쓴다(예: `SugangSyncRecoveryTest`의 복사).

### 장애 주입: `DbFaults`

단계 중간에 트랜잭션이 죽는 상황은 프로덕션 코드에 훅을 두지 않고 DB 트리거로 만든다.

```kotlin
DbFaults.failing("timetable", "UPDATE", "NEW.id = ${timetable.id}").use { assertThrows<IllegalStateException> { sync(rows) } }
DbFaults.failing("timetable", "UPDATE", fault = DbFault.DEADLOCK)     // 1213이라 락 충돌 재시도 경로를 탄다
```

- root 연결로 `BEFORE` 트리거를 만들고 닫으면 지운다. 테이블 초기화(TRUNCATE)는 트리거를 지우지 않으므로 반드시 `use`로 닫는다.
- 그 쓰기를 하는 트랜잭션이 커밋 전에 끝나므로, 프로세스 종료·연결 끊김과 남는 DB 상태가 같다.
- 조건(`condition`)은 트리거 안의 SQL 식이다(`NEW.`/`OLD.` 컬럼). 다른 요청의 쓰기까지 막지 않게 좁힌다. 잡만 쓰는 테이블에 걸면 사용자 요청과 섞이지 않는다.
- `DbFault.DEADLOCK`은 InnoDB 데드락 지표(`INNODB_METRICS`)를 올리지 않는다.

시나리오는 `ConcurrencyScenarios`에 모아 둔다. 메서드 하나가 DB 상태를 준비하고 `ConcurrencyScenario`(`request(index)`, `verify(outcome)`)를 돌려준다. 테스트는 `scenario.runContended(contention)`로 돌린다. 시나리오의 요청은 `ScenarioActions`(서비스 호출 = `ServiceScenarioActions`)로만 보낸다.

락 순서는 user 행 → timetable 행(여러 개면 id 순) → timetable_lecture → 리마인더 → 리마인더 발송 시각이고, 강의(lecture) 행은 시간표 다음에 잠근다(시간표에 담을 때 공유 락). 강의를 여러 개 한꺼번에 담을 때(시간표 복사)는 행을 넣기 전에 강의를 id 순으로 `FOR SHARE`한다. 행을 넣을 때마다 외래 키 검사가 담긴 순서대로 강의 락을 잡으면 강의를 id 순으로 X락하는 동기화와 사이클이 생긴다. 수강편람 동기화처럼 강의 행을 먼저 쓰는 작업은 그 트랜잭션에서 시간표를 잠그지 않고 커밋한 뒤 시간표를 따로 잠근다. 강의나 시간표를 쥔 채 남기는 기록(동기화의 남은 일, 알림 outbox)은 외래 키 없는 테이블에 넣는다(부모 행 공유 락을 잡지 않는다). 범위 DELETE 뒤 INSERT는 gap 락으로 이웃 행의 INSERT와 데드락이 나므로, 읽은 뒤 바뀐 행만 id로 지우고 넣는다.

새 락을 추가하거나 고치면 다음을 확인한다. 동시성 테스트를 쓰고, 락을 잠시 지운 채 돌려서 그 테스트가 실패하는지 본다. `@RepeatedTest(20)`으로 한 번 돌려 flaky하지 않은지도 본다. 반복 설정은 커밋하지 않는다.

### 수강편람 동기화 시나리오 (batch)

- `batch/.../sugang/SugangSyncScenarioTest`를 상속한다. `sync(rows, englishRows)`가 수강편람 사이트를 stub하고 잡을 학기 지정 없이 돌린다. 시간표 담기·리마인더·관심강좌는 실제 서비스(`addLecture`, `setReminder`, `bookmarkService`)로 한다.
- 어디에 쓸지: 한 학기를 따라가는 골든패스는 `SugangSemesterLifecycleTest`, 동기화 diff 분기(추가·폐강·필드별 변경·겹침·멱등·영어 엑셀 공백·학기 경계·트랜잭션)는 `SugangSyncDiffTest`, 사이트 HTTP 오류·응답 형식 이상은 `SugangSnuSyncJobTest`, 빈자리 판정은 `VacancyNotificationJobTest`.
- 단계 사이 장애: 동기화는 강의 반영(1단계)을 커밋한 뒤 시간표 반영·폐강·알림 배출을 따로 커밋하고, 남은 일은 `sugang_sync_pending_*`, 알림 `sugang_sync_outbox`, 푸시 `sugang_sync_push_outbox`(V3)에 남겨 다음 실행이 정확히 한 번 마친다. 이 계약은 `SugangSyncRecoveryTest`가 고정한다.
- `SugangXlsxFixture.RowData`의 영어 값 기본값은 생성할 때 한국어 값에서 정해진다. `copy()`로 한국어만 바꾸면 영어 값은 그대로다.

## 새 테스트 체크리스트

1. 골든패스 시나리오인가? 쓰려는 사이드케이스가 외부 입력이나 레거시 데이터에서 생기는가?
2. 맞는 베이스를 상속했고, 클래스에 `@MockitoBean`/`@Import`/프로퍼티를 새로 달지 않았는가?
3. 외부 API mock이 네트워크 경계(WireMock)에 있는가? 5xx는 500으로 stub했는가(503은 HTTP 클라이언트가 재시도한다)? 빈 mock이 꼭 필요하면(SDK 경계) 모듈 베이스에 추가했는가?
4. 시간 의존 로직이면 `clock`을 고정했는가? KST 경계를 다루는가?
5. 난수 seed를 고정했는가? `Thread.sleep` 없이 polling으로 기다리는가?
6. 성능을 assert한다면 시간이 아니라 쿼리 수를 봤는가? 새 쿼리면 "새 쿼리를 추가하거나 바꾸면"을 따랐는가?
7. `./gradlew ktlintCheck test`를 돌려 통과했는가?
