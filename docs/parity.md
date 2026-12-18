# v1 컨테이너 환경(parity 모듈)

[컷오버 E2E](cutover-e2e.md)의 cutover lab과 replay 스위트는 `parity` 모듈 위에서 돈다. 이 모듈은 v1 서버(snutt, snutt-ev)를 고정 커밋의 jar로 컨테이너에 띄우고, 코드 시드나 외부 덤프를 v1 저장소에 넣은 뒤, 실제 `migration` 단계로 v2 DB에 옮긴다. 이 문서는 그 환경만 다룬다. v1과 v2 응답을 비교하는 parity 시나리오는 이 브랜치에 없다.

- 위치: `parity` 모듈(테스트 소스만 있음). v1 컨테이너와 저장소는 `parity/src/test/kotlin/.../parity/env/`, 시드는 `.../parity/seed/`, v1 shim은 `parity/src/v1shim/`.
- 필요한 것: Docker, JDK 25, GitHub Packages 토큰(아래 "이미지 확보 방법").
- 메모리: v1 컨테이너 둘(각 ~400MB, `-Xmx384m`), Mongo, MySQL, Valkey 둘, 그리고 v2가 같은 JVM에서 뜨는 lab·테스트 JVM.
- v1 컨테이너 로그: `parity/build/reports/parity/<태스크>/v1-snutt.log`, `v1-ev.log`(lab은 `-Dparity.report-dir`, 기본 `build/reports/parity`).

## v1 서버

### 기준 커밋

[`parity/v1/versions.properties`](../parity/v1/versions.properties)에 고정한다. 둘 다 운영에 배포되는 `main` 브랜치의 커밋이다.

| 서버 | 커밋 | 근거 |
|---|---|---|
| snutt | `47bab6e` | 운영 배포는 `main` push(`.github/workflows/deploy-api-prod.yml`). audit 기준 `develop` 6aac982와는 일기장 딥링크 1줄과 CI 러너만 다르다 |
| snutt-ev | `b727a4f` | 운영은 `main`. audit의 **[dev]** 항목(`evaluation_count`, `sort`/`year`/`semester`)은 운영에 없다 |

### 이미지 확보 방법

고정 커밋을 clone해서 `./gradlew :api:bootJar`로 jar를 만들고, `eclipse-temurin:25-jre` 컨테이너에 jar를 복사해 띄운다(`parity/v1/build-v1-jar.sh`, Gradle 태스크 `buildV1SnuttJar`/`buildV1EvJar`). jar는 `~/.gradle/caches/snutt-parity/<서버>-api-<sha>.jar`에 남아 `clean`과 무관하게 재사용된다.

고른 이유:
- OCIR 이미지 pull은 OCI 인증 토큰이 필요하고, 이미지 태그(`github.run_number`)와 커밋을 대응시킬 방법이 레포에 없다. 커밋으로 고정할 수 없다.
- v1 Dockerfile을 그대로 `ImageFromDockerfile`로 빌드하면 BuildKit secret(`--mount=type=secret,id=github_token`)이 필요한데 Testcontainers가 이를 지원하지 않는다. 컨테이너 안 Gradle 빌드라 매번 수 분이 걸리기도 한다.
- 호스트 빌드 + JRE 이미지는 GitHub Actions arm64 러너에서도 그대로 돈다(`eclipse-temurin:25-jre`는 arm64를 제공). 운영 이미지(GraalVM JDK 25, JVM 모드)와 JVM 구현만 다르고 같은 jar다.

필요한 토큰: v1 빌드는 GitHub Packages(`wafflestudio/spring-waffle`)에서 의존성을 받는다. v1 `build.gradle.kts`가 `gpr.key` Gradle 프로퍼티 → `GITHUB_TOKEN` 환경변수 → `gh auth token` 순서로 찾으므로, 로컬에서는 `gh auth login`이 되어 있으면 된다. CI에서는 `GITHUB_TOKEN`(`packages: read`)을 넘기고, org 관리자가 spring-waffle 패키지의 "Manage Actions access"에 이 레포를 추가해야 한다.

`PARITY_SNUTT_REPO`, `PARITY_EV_REPO` 환경변수로 clone할 저장소를 바꿀 수 있다(예: 로컬 사본 `~/IdeaProjects/snutt`). 커밋은 바뀌지 않는다.

### v1 jar 빌드

snutt-ev `core`는 Hibernate Gradle 플러그인으로 엔티티를 bytecode enhance한다(`enableLazyInitialization`). 플러그인은 컴파일 출력 디렉터리를 `File.listFiles()` 순서(파일시스템의 readdir 순서)로 돌며 클래스를 제자리에서 덮어쓰고, 다음 클래스를 enhance할 때 그 디렉터리를 다시 읽는다. 그래서 결과가 빌드한 파일시스템에 따라 달라진다. `@MappedSuperclass BaseEntity`(필드가 모두 `val`)가 엔티티보다 먼저 enhance되면 엔티티의 `$$_hibernate_read_id`가 BaseEntity에 없는 `$$_hibernate_write_id`를 부르고, v1이 엔티티 id를 읽는 요청마다 `NoSuchMethodError`로 500을 낸다. 로컬 `/tmp`(tmpfs)에서는 `domain/`이 `common/`보다 먼저 나와 정상이었고, CI 러너(ext4)에서는 반대 순서라 깨진 jar가 나왔다. v1 운영 Docker 빌드도 같은 조건이라 순서는 빌드 환경에 달려 있다.

그래서 `build-v1-jar.sh`는 v1 레포를 고치지 않고 두 가지를 더한다.
- [`stable-hibernate-enhancement.init.gradle`](../parity/v1/stable-hibernate-enhancement.init.gradle)을 `--init-script`로 얹는다. 플러그인의 enhancement action을 같은 enhancer(플러그인의 `EnhancementHelper.generateEnhancer`, `Helper.toClassLoader`)를 쓰는 action으로 바꾸되, 다른 클래스는 enhance 전 사본에서 읽고 클래스 파일을 경로 순으로 돈다. ext4와 tmpfs에서 빌드한 jar가 바이트 단위로 같고, `core.jar`는 기존에 정상이던 jar와 같다. hibernate 플러그인이 없는 snutt 빌드에는 영향이 없다.
- [`check-v1-jar.sh`](../parity/v1/check-v1-jar.sh)로 jar를 검사해 통과해야 캐시에 둔다. jar 안 클래스가 부르는 `$$_hibernate_*` 메서드가 대상 클래스에 실제로 선언돼 있는지 `javap`로 본다. 깨진 jar면 빠진 메서드 목록을 출력하고 실패한다.

캐시에 이미 있는 jar도 `cutoverTest`, `cutoverKnownFailureTest`, `cutoverLab` 전에 `checkV1Jars`가 같은 검사를 한다(jar가 바뀌지 않으면 UP-TO-DATE). 실패하면 메시지에 나온 jar를 지우고 다시 돌리면 새로 빌드된다.

### 의존성과 설정

| | 이미지 | 근거 |
|---|---|---|
| Mongo(snutt) | `TestImages.MONGO` (mongo 8.2.7) | 하네스 기반 작업이 정한 값. 운영 버전 근거는 레포에 없다 |
| MySQL(snutt-ev) | `TestImages.MYSQL` 서버의 `snutt_ev` DB | 메모리 때문에 v2와 같은 MySQL 서버를 쓰고 DB만 나눈다 |
| Redis(snutt db 0, snutt-ev db 1) | `TestImages.VALKEY` | v1 운영 Redis 버전 근거 없음. 캐시·인증 코드 용도라 버전 영향이 적다 |

v1 설정은 jar를 고치지 않고 바깥에서 바꾼다. 바꾼 것과 이유는 설정 파일 주석에도 있다.

- snutt: [`snutt-application.yml`](../parity/src/test/resources/parity/v1/snutt-application.yml)을 `spring.config.location`으로 넣어 jar 안 설정을 대신한다. 내용은 v1 기본 설정과 같고 `oci.vault.secret-ids`만 뺐다(있으면 기동 중 OCI Vault를 조회하고, 빈 값도 조회를 시도한다). 활성 프로파일은 `prod`다(v1 `PhaseUtils`가 dev/prod/local/test 외에는 예외를 던진다). 파일에 프로파일별 구역이 없으므로 운영 접속 정보는 들어오지 않는다.
- snutt: `spring.data.mongodb.auto-index-creation: true`. v1 설정의 `spring.mongodb.auto-index-creation`은 Spring Boot 4에 없는 키라 무시된다. 운영 Mongo에는 예전 버전이 만든 인덱스(유일 제약)가 있으므로 빈 Mongo에서도 같게 만든다. 없으면 빈자리 알림 중복 같은 유일 제약 동작이 운영과 달라진다.
- snutt-ev: [`ev-application.yml`](../parity/src/test/resources/parity/v1/ev-application.yml)을 `spring.config.additional-location`으로 얹는다. `spring.flyway.locations`를 `classpath:db`로 고친다. v1 값 `classpath:/db`는 앞의 `/` 때문에 Flyway가 마이그레이션을 찾지 못해 빈 DB에 스키마를 만들지 않는다(운영은 이미 스키마가 있어 드러나지 않음).

### 외부 연동

| 연동 | v1 | v2(cutover lab) |
|---|---|---|
| FCM, OCI 메일, OCI Object Storage | shim(`parity/src/v1shim`)이 빈을 생성자 없는 무동작 객체로 바꾼다. loader.path로 얹은 jar의 `spring.factories`로 등록되는 `ApplicationContextInitializer`다. `ociAuthProvider`는 lazy로 바뀌어 만들어지지 않는다 | lab이 `pushClient`, `mailClient`, `uploadUriIssuer`를 기록하는 stub으로 바꾼다 |
| OAuth(Google·Apple·Kakao·Facebook), GitHub 피드백 | 호출하지 않는다 | base URL 설정(`snutt.auth.social.*`, `snutt.github.base-url`)을 WireMock(`ExternalApiMock`)으로 돌린다 |
| sugang, 서울대 지도 | 호출하지 않는다 | 같은 방식으로 WireMock을 가리킨다(lab은 동기화를 돌리지 않는다) |

## 시드

[`ParitySeed`](../parity/src/test/kotlin/com/wafflestudio/snutt/parity/seed/ParitySeed.kt) 하나가 v1 Mongo 문서와 EV MySQL 행을 만든다. 문서 모양은 v1 데이터 클래스(필드 이름, enum은 Int)를, EV 행은 snutt-ev Flyway 스키마(V1~V5)를 따른다. EV 태그는 snutt-ev의 seed CSV(`parity/src/test/resources/parity/ev-seed/`)를 그대로 넣는다. v2 행은 손으로 만들지 않는다. cutover lab은 처음 뜰 때 v1 저장소를 비우고 이 시드와 lab 페르소나를 넣는다. 컷오버 때는 `migration` 단계(MigrationRunner와 같은 순서)로 옮긴다.

담은 것: 학기 4개, 사용자 9명(로컬, Facebook 연동, Kakao+Google, Apple, 탈퇴), 시간표 여러 개(대표·비대표, 학기 여러 개, 사용자 테마, 직접 만든 강의, 리마인더), 테마(개인·게시·다운로드), 친구(수락·요청·탈퇴 상대), 북마크, 빈자리 알림, 푸시 설정, 기기, 알림(전체·개인, deeplink), 설정, 건물, EV 과목·학기 강의·강의평·공감과 `lectures.evInfo`.

레거시의 이상한 모양 데이터(시드 코드에 ★로 표시, migration의 `ResolutionReasons`와 audit에서 고름): `isEmailVerified` 없는 계정, 이메일 없는 Apple 계정, 같은 아이디의 활성 계정 둘, 같은 `credentialHash`의 계정 둘, 빈 문자열 강사, 범위 밖 팔레트 번호, 배경색만 있는 직접 만든 강의, 같은 학기 같은 제목의 대표 시간표 둘, 주인 없는 시간표, `is_primary` 없는 시간표, 수강편람에서 사라진 강의를 담은 북마크, 사용자가 없는 강의평과 공감, ObjectId가 든 deeplink, 같은 이름의 설정 둘, 영문 학년이 숫자인 강의, 오래된 문서의 남는 필드. 이관이 중단하는 중복 원본(같은 개설 강의 문서 둘, 같은 시간표 안의 같은 강의 ObjectId, 같은 사용자 쌍의 친구 관계 둘)은 넣지 않는다.

시각: 두 서버 모두 실제 시각으로 돈다(v1 컨테이너의 시계를 고정할 수 없다).

## 외부 데이터 형식

cutover lab은 시드 대신 운영 스냅샷을 넣을 수 있다(`-Dcutover.source.mongo-archive`, `-Dcutover.source.ev-dump`, [cutover-e2e.md](cutover-e2e.md) "외부 덤프"). 덤프 형식은 다음과 같다.

- Mongo: `mongodump --archive --gzip --db <db>`. DB 이름은 `-Dcutover.source.mongo-database`(기본 `snutt`). `mongorestore --drop`으로 넣으므로 덤프의 인덱스가 그대로 들어간다.
- EV: `mysqldump --no-tablespaces <db>`(`.sql` 또는 `.sql.gz`, `--databases` 없이).
- 확장 지점은 `ParityDataSource` 인터페이스다. 시드는 `SeedDataSource`, 덤프는 [`SnapshotDataSource`](../parity/src/test/kotlin/com/wafflestudio/snutt/parity/env/SnapshotDataSource.kt)가 구현한다.
- 운영 덤프에는 실제 토큰과 개인정보가 있다. `cutover-state/`(응답 바디 `responses/`, 요청 기록 `*.jsonl`, 덤프 회차)와 `parity/build/reports`에 응답이 그대로 남으므로 공유하지 않는다. `cutover-state/.gitignore`가 이것들을 git 에서 뺀다.
