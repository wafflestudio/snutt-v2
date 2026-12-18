package com.wafflestudio.snutt.core.test

import org.junit.jupiter.api.Tag

/**
 * `./gradlew test`에서 제외되고 전용 태스크(`cutoverTest`, `cutoverKnownFailureTest`)로만 도는 JUnit 태그.
 * 루트 build.gradle.kts의 태그 목록과 값이 같아야 한다.
 */
object TestTags {
    /** v1 → down → v2 컷오버를 구 클라이언트 요청으로 재현하는 replay 스위트(docs/cutover-e2e.md). */
    const val CUTOVER = "cutover"

    /** cutover가 찾은 v2 결함 재현. 고칠 때까지 `cutoverTest`에서 빠지고 `cutoverKnownFailureTest`로만 돈다. */
    const val CUTOVER_KNOWN_FAILURE = "cutover-known-failure"
}

/** 구 클라이언트 요청으로 컷오버(v1 → down → v2)를 재현하는 replay 테스트. `./gradlew cutoverTest`로 돈다. */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@Tag(TestTags.CUTOVER)
annotation class CutoverTest

/**
 * cutover가 찾은 v2 결함(구 클라이언트가 컷오버 뒤 깨지는 것)을 재현하는 테스트. 고쳐지기 전까지 실패하므로
 * `./gradlew cutoverKnownFailureTest`로만 돈다. 고치면 이 테스트를 [CutoverTest]로 옮긴다.
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@Tag(TestTags.CUTOVER_KNOWN_FAILURE)
annotation class CutoverKnownFailure
