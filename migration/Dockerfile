FROM eclipse-temurin:25-jdk AS builder
WORKDIR /workspace
COPY . .
RUN ./gradlew :migration:bootJar

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=builder /workspace/migration/build/libs/snutt-migration.jar app.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
