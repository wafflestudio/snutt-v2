dependencies {
    implementation(project(":core"))
    testImplementation(testFixtures(project(":core")))
    implementation(project(":v1compat"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")
    implementation("net.logstash.logback:logstash-logback-encoder:9.0")

    testImplementation("io.jsonwebtoken:jjwt-api")
}
