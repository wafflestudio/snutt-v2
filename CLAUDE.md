# snutt-v2

## 테스트

테스트를 쓰거나 고치기 전에 [docs/testing.md](docs/testing.md)를 읽고 따른다. 핵심만 추리면 다음과 같다.

- `./gradlew ktlintCheck test`가 PR CI다. `parity`·`perf`·`stress` 태그 테스트는 `./gradlew parityTest`/`perfTest`/`stressTest`로 따로 돈다. `live`(`./gradlew liveTest`)는 실제 수강편람 사이트를 부르므로 필요할 때만 사람이 돌린다.
- 외부 HTTP API는 빈 mock이 아니라 WireMock(`wireMock`, `ExternalApiMock`)으로 stub한다.
- 통합테스트는 모듈 베이스(`AbstractApiIntegrationTest`, `AbstractBatchIntegrationTest`)를 상속한다. 테스트 클래스에 `@MockitoBean`·`@Import`·프로퍼티를 새로 달지 않는다(컨텍스트 캐시가 깨진다).
- v1compat 요청·응답의 SNUTT id는 ObjectId(`idv1`)이고 v2 API는 숫자 PK다. 구앱 시나리오는 `AbstractV1CompatTest`의 `idV1`/`v2Id`로 둘을 오간다.
- 현재 시각은 `Clock` 빈으로만 읽고, 테스트에서는 `MutableClock`으로 고정한다. 쿼리 수는 `assertQueryCount`, 데이터는 `fixtures`(`ScenarioFixtures`)로 만든다.
- 조회 쿼리나 인덱스를 추가·변경하면 docs/testing.md의 "새 쿼리를 추가하거나 바꾸면"을 따른다(쿼리 수는 `assertQueryCountStable`, 실행계획은 `@PerfTest`의 `explain`).
