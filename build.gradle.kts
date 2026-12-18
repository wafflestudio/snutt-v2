import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.springframework.boot.gradle.plugin.SpringBootPlugin
import org.springframework.boot.gradle.tasks.bundling.BootJar

plugins {
    id("org.springframework.boot") version "4.2.0" apply false
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.spring") version "2.4.21"
    kotlin("plugin.allopen") version "2.4.21"
    kotlin("plugin.noarg") version "2.4.21"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
}

group = "com.wafflestudio"
version = "2.0.0"

allprojects {
    repositories {
        mavenCentral()
    }
}

subprojects {
    apply {
        plugin("kotlin")
        plugin("org.jetbrains.kotlin.plugin.spring")
        plugin("org.jlleitschuh.gradle.ktlint")
    }

    dependencies {
        implementation(enforcedPlatform(SpringBootPlugin.BOM_COORDINATES))

        implementation("org.jetbrains.kotlin:kotlin-reflect")
        implementation("tools.jackson.module:jackson-module-kotlin")

        testImplementation("org.springframework.boot:spring-boot-starter-test")
        testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<KotlinCompile> {
        compilerOptions {
            freeCompilerArgs.add("-Xjsr305=strict")
            jvmTarget.set(JvmTarget.JVM_25)
        }
    }

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
        }
    }

    tasks.withType<Test> {
        systemProperty("spring.profiles.active", "test")
        // 운영 main()이 TimeZone.setDefault(UTC)를 하므로 테스트 JVM도 로컬 타임존과 무관하게 UTC로 맞춘다.
        systemProperty("user.timezone", "UTC")
        useJUnitPlatform()
    }

    // 태그가 붙은 테스트는 PR CI(`test`)에서 빠지고 태그별 전용 태스크로만 돈다. 값은 testFixtures의 TestTags와 같다.
    // cutover는 v1 → down → v2 컷오버를 구 클라이언트 요청으로 재현하는 replay 스위트다(docs/cutover-e2e.md). v1 컨테이너가 필요하다.
    // cutover-known-failure는 cutover가 찾은 v2 결함 재현이다. 고칠 때까지 cutoverTest에서 빠진다.
    val separatedTags =
        mapOf(
            "cutover" to "cutoverTest",
            "cutover-known-failure" to "cutoverKnownFailureTest",
        )
    // 다른 태그와 함께 붙을 수 있는 보조 태그. 자기 전용 태스크가 아니면 항상 뺀다.
    val auxiliaryTags = setOf("cutover-known-failure")

    tasks.named<Test>("test") {
        useJUnitPlatform { excludeTags(*separatedTags.keys.toTypedArray()) }
    }

    val testSourceSet = the<SourceSetContainer>()["test"]
    separatedTags.forEach { (tag, taskName) ->
        tasks.register<Test>(taskName) {
            description = "JUnit 태그 '$tag'가 붙은 테스트만 실행한다."
            group = LifecycleBasePlugin.VERIFICATION_GROUP
            testClassesDirs = testSourceSet.output.classesDirs
            classpath = testSourceSet.runtimeClasspath
            useJUnitPlatform {
                includeTags(tag)
                excludeTags(*(auxiliaryTags - tag).toTypedArray())
            }
            // 아직 해당 태그 테스트가 없는 모듈에서도 태스크가 성공해야 한다.
            failOnNoDiscoveredTests = false
            shouldRunAfter(tasks.named("test"))
        }
    }
}

project(":api") {
    apply(plugin = "org.springframework.boot")

    val bootJar = tasks.getByName<BootJar>("bootJar")
    bootJar.archiveFileName.set("snutt-api.jar")
}

project(":batch") {
    apply(plugin = "org.springframework.boot")

    val bootJar = tasks.getByName<BootJar>("bootJar")
    bootJar.archiveFileName.set("snutt-batch.jar")
}

project(":migration") {
    apply(plugin = "org.springframework.boot")

    val bootJar = tasks.getByName<BootJar>("bootJar")
    bootJar.archiveFileName.set("snutt-migration.jar")
}
