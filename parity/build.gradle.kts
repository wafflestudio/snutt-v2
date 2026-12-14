import org.springframework.boot.gradle.plugin.SpringBootPlugin
import java.util.Properties

// v1 서버(snutt, snutt-ev)와 v2 v1compat 엔드포인트의 응답을 비교하는 parity 하네스. 구조와 실행법은 docs/parity.md.
// 테스트 소스만 있는 모듈이다. 비교 시나리오는 `./gradlew parityTest`, 알려진 버그 재현은 `./gradlew parityKnownFailureTest`로 돈다.

val v1shim: SourceSet by sourceSets.creating

// migration 모듈은 클래스만 쓴다. jar째로 넣으면 migration의 application.yml(web-application-type: none)과
// SnuttMigrationApplication이 v2 api 테스트 컨텍스트에 섞인다.
evaluationDependsOn(":migration")
val migrationMain = project(":migration").the<SourceSetContainer>()["main"]

dependencies {
    testImplementation(project(":api"))
    testImplementation(project(":v1compat"))
    testImplementation(files(migrationMain.output.classesDirs).builtBy(":migration:classes"))
    testImplementation(project(":core"))
    testImplementation(testFixtures(project(":core")))

    testImplementation("org.springframework.boot:spring-boot-starter-web")
    testImplementation("org.springframework.boot:spring-boot-starter-jdbc")
    testImplementation("org.mongodb:mongodb-driver-sync")
    testImplementation("org.springframework.security:spring-security-crypto")
    testImplementation("org.testcontainers:testcontainers-mysql")
    testImplementation("com.mysql:mysql-connector-j")
    // cutover lab은 v2를 띄우기 전에 이관 대상 스키마를 v2와 같은 Flyway 스크립트로 만든다.
    testImplementation("org.flywaydb:flyway-core")
    testImplementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    testImplementation("io.jsonwebtoken:jjwt-api:0.13.0")
    testRuntimeOnly("io.jsonwebtoken:jjwt-impl:0.13.0")
    testRuntimeOnly("io.jsonwebtoken:jjwt-jackson:0.13.0")

    // v1 컨테이너 classpath에 얹는 shim. v1과 같은 Spring Framework 7 API만 쓴다. 버전은 Boot BOM을 따른다
    // (루트의 BOM은 implementation에만 걸려 이 소스셋에는 닿지 않는다).
    "v1shimCompileOnly"(enforcedPlatform(SpringBootPlugin.BOM_COORDINATES))
    "v1shimCompileOnly"("org.springframework:spring-context")
}

val v1ShimJar =
    tasks.register<Jar>("v1ShimJar") {
        description = "v1 서버 컨테이너에 얹는 SDK 경계 stub(V1ShimInitializer) jar를 만든다."
        from(v1shim.output)
        archiveFileName.set("parity-v1-shim.jar")
        destinationDirectory.set(layout.buildDirectory.dir("v1"))
    }

val v1Versions = Properties().apply { file("v1/versions.properties").inputStream().use(::load) }

// v1 jar는 `clean`과 무관하게 SHA별로 Gradle 사용자 캐시에 둔다. 빌드에 수 분이 걸리고 SHA가 같으면 결과가 같다.
val v1CacheDir = gradle.gradleUserHomeDir.resolve("caches/snutt-parity")

fun registerV1Jar(
    key: String,
    repoEnv: String,
): Pair<TaskProvider<Exec>, File> {
    val sha = v1Versions.getProperty("$key.sha")
    val out = v1CacheDir.resolve("$key-api-$sha.jar")
    val task =
        tasks.register<Exec>("buildV1${key.replaceFirstChar(Char::uppercase)}Jar") {
            description = "v1 $key 서버 bootJar를 ${sha.take(7)}에서 빌드한다(캐시에 있으면 건너뜀)."
            val repo = providers.environmentVariable(repoEnv).orElse(v1Versions.getProperty("$key.repo")).get()
            onlyIf { !out.exists() }
            outputs.file(out)
            commandLine(
                "bash",
                file("v1/build-v1-jar.sh").absolutePath,
                repo,
                sha,
                v1Versions.getProperty("$key.task"),
                v1Versions.getProperty("$key.jar"),
                out.absolutePath,
            )
        }
    return task to out
}

val (buildSnuttJar, snuttJar) = registerV1Jar("snutt", "PARITY_SNUTT_REPO")
val (buildEvJar, evJar) = registerV1Jar("ev", "PARITY_EV_REPO")

// 캐시에 남은 jar도 parity 전에 검사한다. 이 검사가 생기기 전에 빌드된 jar나 손으로 넣은 jar가 깨져 있으면
// v1이 기동 후 요청마다 NoSuchMethodError를 내므로, 시나리오 실패 대신 여기서 이유를 밝히고 멈춘다.
val checkV1Jars =
    tasks.register("checkV1Jars") {
        description = "v1 jar의 Hibernate enhancement가 일관된지 검사한다(parity/v1/check-v1-jar.sh)."
        dependsOn(buildSnuttJar, buildEvJar)
        val script = file("v1/check-v1-jar.sh")
        val jars = listOf(snuttJar, evJar)
        val marker = layout.buildDirectory.file("v1/check-v1-jars.ok")
        inputs.file(script)
        inputs.files(jars)
        outputs.file(marker)
        doLast {
            jars.forEach { jar ->
                val result =
                    ProcessBuilder("bash", script.absolutePath, jar.absolutePath)
                        .redirectErrorStream(true)
                        .start()
                val output = result.inputStream.bufferedReader().readText()
                if (result.waitFor() != 0) {
                    throw GradleException("$output\n깨진 jar를 지우고 다시 빌드한다: rm ${jar.absolutePath}")
                }
                logger.lifecycle(output.trim())
            }
            marker.get().asFile.writeText("ok\n")
        }
    }

val v1JarProperties =
    mapOf(
        "parity.v1.snutt-jar" to snuttJar.absolutePath,
        "parity.v1.ev-jar" to evJar.absolutePath,
        "parity.v1.shim-jar" to
            v1ShimJar
                .get()
                .archiveFile
                .get()
                .asFile.absolutePath,
    )

// cutover lab과 replay 스위트가 넘겨받는 설정(docs/cutover-e2e.md).
val cutoverPropertyKeys =
    listOf(
        "cutover.front-host",
        "cutover.front-port",
        "cutover.control-host",
        "cutover.control-port",
        "cutover.cors-origins",
        "cutover.down-mode",
        "cutover.public-base-urls",
        "cutover.out",
        "cutover.source.mongo-archive",
        "cutover.source.ev-dump",
        "cutover.source.mongo-database",
        "cutover.source.personas",
        "cutover.source.persona-pins",
        "cutover.mysql-buffer-pool",
        "cutover.snapshot.max-users",
    )

// 외부 덤프(운영 크기)를 이관하는 lab JVM은 힙이 더 든다(migration 리허설과 같은 6g). docs/cutover-e2e.md "외부 덤프".
val cutoverHeap =
    providers
        .systemProperty("cutover.heap")
        .orElse(providers.systemProperty("cutover.source.mongo-archive").map { "6g" })
        .orElse("1536m")

listOf("parityTest", "parityKnownFailureTest", "paritySnapshotTest", "cutoverTest", "cutoverKnownFailureTest").forEach { name ->
    tasks.named<Test>(name) {
        dependsOn(buildSnuttJar, buildEvJar, checkV1Jars, v1ShimJar)
        systemProperty("parity.v1.snutt-jar", snuttJar.absolutePath)
        systemProperty("parity.v1.ev-jar", evJar.absolutePath)
        systemProperty(
            "parity.v1.shim-jar",
            v1ShimJar
                .get()
                .archiveFile
                .get()
                .asFile.absolutePath,
        )
        systemProperty(
            "parity.report-dir",
            layout.buildDirectory
                .dir("reports/parity/$name")
                .get()
                .asFile.absolutePath,
        )
        // 운영 스냅샷으로 돌릴 때(작업 M) 넘기는 값과 시드 덤프 출력 위치. docs/parity.md "외부 데이터로 돌리기".
        listOf(
            "parity.source.mongo-archive",
            "parity.source.mongo-database",
            "parity.source.ev-dump",
            "parity.source.roles",
            "parity.source.sample-users",
            "parity.source.sample-seed",
            "parity.dump-seed-to",
        ).forEach { key ->
            providers.systemProperty(key).orNull?.let { systemProperty(key, it) }
        }
        maxHeapSize = providers.systemProperty("parity.heap").orElse("1g").get()
    }
}

listOf("cutoverTest", "cutoverKnownFailureTest").forEach { name ->
    tasks.named<Test>(name) {
        systemProperty("cutover.out", rootProject.file("cutover/out").absolutePath)
        // replay 스위트는 lab을 JVM 안에서 띄운다. 따로 띄운 lab과 포트가 겹치지 않게 기본 포트를 바꾼다.
        systemProperty("cutover.front-port", "18180")
        systemProperty("cutover.control-port", "18181")
        cutoverPropertyKeys.forEach { key -> providers.systemProperty(key).orNull?.let { systemProperty(key, it) } }
        outputs.upToDateWhen { false }
        maxHeapSize = cutoverHeap.get()
    }
}

// 오래 떠 있는 cutover lab. 앱(에뮬레이터, 브라우저)이 고정 포트 하나로 붙고, 제어 API로 v1 → down → v2를 바꾼다. docs/cutover-e2e.md.
tasks.register<JavaExec>("cutoverLab") {
    description = "cutover lab을 띄운다(앞단 :18080, 제어 API 127.0.0.1:18081). Ctrl+C로 끈다."
    group = "application"
    dependsOn(buildSnuttJar, buildEvJar, checkV1Jars, v1ShimJar, tasks.named("testClasses"))
    val testSourceSet = sourceSets["test"]
    classpath = testSourceSet.runtimeClasspath
    mainClass.set("com.wafflestudio.snutt.parity.cutover.lab.CutoverLabMain")
    workingDir = rootProject.projectDir
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    v1JarProperties.forEach { (key, value) -> systemProperty(key, value) }
    systemProperty("user.timezone", "UTC")
    systemProperty("cutover.out", rootProject.file("cutover/out").absolutePath)
    cutoverPropertyKeys.forEach { key -> providers.systemProperty(key).orNull?.let { systemProperty(key, it) } }
    // iOS E2E 전용 페르소나(iosrich 등). 끄려면 -Dcutover.ios-personas=false
    systemProperty("cutover.ios-personas", providers.systemProperty("cutover.ios-personas").orElse("true").get())
    maxHeapSize = cutoverHeap.get()
}
