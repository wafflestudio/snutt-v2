import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    `java-library`
    `java-test-fixtures`
    kotlin("plugin.allopen")
    kotlin("plugin.noarg")
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
}

noArg {
    annotation("jakarta.persistence.Entity")
}

dependencies {
    api(enforcedPlatform(SpringBootPlugin.BOM_COORDINATES))
    api(platform("io.jsonwebtoken:jjwt-bom:0.13.0"))
    implementation(enforcedPlatform("com.oracle.oci.sdk:oci-java-sdk-bom:3.105.1"))

    api("org.springframework:spring-web")
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.mongodb:bson")
    implementation("org.springframework.security:spring-security-crypto")
    implementation("io.jsonwebtoken:jjwt-api")
    runtimeOnly("io.jsonwebtoken:jjwt-impl")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-mysql")
    api("com.linecorp.kotlin-jdsl:jpql-dsl:3.10.0")
    api("com.linecorp.kotlin-jdsl:jpql-render:3.10.0")
    api("com.linecorp.kotlin-jdsl:spring-data-jpa-boot4-support:3.10.0")
    implementation("com.google.firebase:firebase-admin:9.12.0")
    // firebase-admin과 google-cloud-bigquery의 google-cloud 의존성 버전을 libraries-bom으로 맞춘다
    implementation(platform("com.google.cloud:libraries-bom:26.97.0"))
    implementation("com.google.cloud:google-cloud-bigquery")
    implementation("com.oracle.oci.sdk:oci-java-sdk-objectstorage")
    implementation("com.oracle.oci.sdk:oci-java-sdk-emaildataplane")
    implementation("com.oracle.oci.sdk:oci-java-sdk-common-httpclient-jersey3")
    implementation("tools.jackson.core:jackson-databind")

    runtimeOnly("com.mysql:mysql-connector-j")

    testFixturesApi("org.springframework.boot:spring-boot-starter-test")
    testFixturesApi("org.springframework.boot:spring-boot-starter-data-redis")
    testFixturesApi("org.springframework.boot:spring-boot-testcontainers")
    testFixturesApi("org.testcontainers:testcontainers-mysql")
    testFixturesApi("org.mockito.kotlin:mockito-kotlin:6.4.0")
}
