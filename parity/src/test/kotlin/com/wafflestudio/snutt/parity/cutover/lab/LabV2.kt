package com.wafflestudio.snutt.parity.cutover.lab

import com.wafflestudio.snutt.core.common.mail.MailClient
import com.wafflestudio.snutt.core.common.push.PushClient
import com.wafflestudio.snutt.core.common.storage.UploadUriIssuer
import com.wafflestudio.snutt.core.test.IntegrationContainers
import com.wafflestudio.snutt.core.test.external.ExternalApiMock
import com.wafflestudio.snutt.core.test.external.ExternalApiMockConfig
import com.wafflestudio.snutt.core.test.external.ExternalService
import com.wafflestudio.snutt.migration.MigrationDataSourceConfig
import com.wafflestudio.snutt.parity.env.ParityContainers
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.context.TypeExcludeFilter
import org.springframework.boot.web.server.context.WebServerApplicationContext
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.FilterType
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.DriverManager

/**
 * lab이 띄우는 v2 api. [com.wafflestudio.snutt.parity.ParityV2Application]과 같은 스캔에 운영 외부 연동 빈(FCM, OCI 메일·스토리지·인증)만 뺐다.
 * 프로파일은 `test,prod`다. `prod`가 있어야 딥링크 scheme이 운영과 같은 `snutt://`가 되고(DeeplinkResolver), `test`가 JWT·apikey
 * 테스트 키를 준다. 운영 전용 외부 빈은 위 제외 목록으로 빠지고, 메일·푸시는 [Captures]로 잡는다.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@AutoConfigurationPackage(basePackages = ["com.wafflestudio.snutt"])
@ComponentScan(
    basePackages = ["com.wafflestudio.snutt"],
    excludeFilters = [
        ComponentScan.Filter(type = FilterType.CUSTOM, classes = [TypeExcludeFilter::class]),
        ComponentScan.Filter(
            type = FilterType.REGEX,
            pattern = [
                """com\.wafflestudio\.snutt\.(Snutt\w*Application|migration\..*|parity\..*)""",
                """com\.wafflestudio\.snutt\.core\.common\.(push\.FcmPushClient|mail\.OciMailClient|storage\.OciUploadUriIssuer|oci\..*)""",
            ],
        ),
    ],
)
class CutoverV2Application {
    @Bean
    fun pushClient(): PushClient = CapturingPushClient()

    @Bean
    fun mailClient(): MailClient = CapturingMailClient()

    @Bean
    fun uploadUriIssuer(): UploadUriIssuer = LabUploadUriIssuer()
}

/**
 * v2 DB(공용 MySQL의 기본 DB)와 v2 api 프로세스 안 기동.
 * Redis는 운영(OCI Vault의 snutt-timetable-*·snutt-v2-*: `snutt-valkey` db 0)처럼 v1 snutt와 같은 Valkey의 같은 db를 쓴다.
 */
object LabV2 {
    private val mysql get() = IntegrationContainers.mysql

    var context: ConfigurableApplicationContext? = null
        private set

    val running: Boolean get() = context?.isActive == true

    val port: Int get() = (context as WebServerApplicationContext).webServer!!.port

    val url: String get() = "http://127.0.0.1:$port"

    /** v2 DB를 지우고 다시 만든다. Redis는 v1과 같이 쓰므로 v1 서버가 내려가 있을 때만 부른다. */
    fun recreateDatabase() {
        val root = "jdbc:mysql://${mysql.host}:${mysql.getMappedPort(3306)}/"
        DriverManager.getConnection(root, "root", mysql.password).use { connection ->
            connection.createStatement().use {
                it.execute("DROP DATABASE IF EXISTS `${mysql.databaseName}`")
                it.execute("CREATE DATABASE `${mysql.databaseName}` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci")
                it.execute("GRANT ALL ON `${mysql.databaseName}`.* TO '${mysql.username}'@'%'")
            }
        }
        ParityContainers.v1Redis.execInContainer("valkey-cli", "FLUSHALL")
    }

    /** 이관 대상 DB. v2와 같은 Flyway 스크립트로 스키마를 먼저 만든다(이관은 빈 표를 채운다). */
    fun migrationTarget(): Pair<JdbcTemplate, HikariDataSource> {
        val source =
            HikariDataSource().apply {
                jdbcUrl = MigrationDataSourceConfig.jdbcUrl(mysql.jdbcUrl)
                username = mysql.username
                password = mysql.password
                maximumPoolSize = 4
            }
        Flyway
            .configure()
            .dataSource(source)
            .locations("classpath:db/migration")
            .load()
            .migrate()
        return JdbcTemplate(source) to source
    }

    fun start(): ConfigurableApplicationContext {
        check(!running) { "v2가 이미 떠 있다" }
        val properties =
            mapOf(
                "server.port" to "0",
                "server.address" to "127.0.0.1",
                "snutt.scheduling.enabled" to "false",
                "spring.datasource.url" to mysql.jdbcUrl,
                "spring.datasource.username" to mysql.username,
                "spring.datasource.password" to mysql.password,
                "spring.datasource.hikari.maximum-pool-size" to "10",
                "spring.data.redis.host" to ParityContainers.v1Redis.host,
                "spring.data.redis.port" to
                    ParityContainers.v1Redis
                        .getMappedPort(6379)
                        .toString(),
                "spring.data.redis.database" to ParityContainers.V1_SNUTT_REDIS_DATABASE.toString(),
                "snutt.sugang.base-url" to ExternalApiMock.baseUrl(ExternalService.SUGANG_SNU),
                "snutt.snumap.base-url" to ExternalApiMock.baseUrl(ExternalService.SNU_MAP),
                "snutt.github.base-url" to ExternalApiMock.baseUrl(ExternalService.GITHUB),
                "snutt.auth.social.google-base-url" to ExternalApiMock.baseUrl(ExternalService.GOOGLE),
                "snutt.auth.social.kakao-base-url" to ExternalApiMock.baseUrl(ExternalService.KAKAO),
                "snutt.auth.social.facebook-graph-base-url" to ExternalApiMock.baseUrl(ExternalService.FACEBOOK_GRAPH),
                "snutt.auth.social.facebook-jwks-uri" to
                    ExternalApiMock.baseUrl(ExternalService.FACEBOOK) + ExternalApiMockConfig.FACEBOOK_JWKS_PATH,
                "snutt.auth.social.apple-jwks-uri" to
                    ExternalApiMock.baseUrl(ExternalService.APPLE) + ExternalApiMockConfig.APPLE_JWKS_PATH,
                "springdoc.api-docs.enabled" to "false",
            )
        val started =
            SpringApplicationBuilder(CutoverV2Application::class.java)
                .profiles("test", "prod")
                .registerShutdownHook(false)
                // 기본 프로퍼티(properties())는 application.yml보다 약하다(server.port 등). 명령행 인자로 넘겨 가장 앞에 둔다.
                .run(*properties.map { (key, value) -> "--$key=$value" }.toTypedArray())
        context = started
        return started
    }

    fun stop() {
        context?.close()
        context = null
    }

    fun <T : Any> bean(type: Class<T>): T = checkNotNull(context) { "v2가 떠 있지 않다" }.getBean(type)
}
