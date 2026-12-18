package com.wafflestudio.snutt.parity.env

import com.mongodb.client.MongoClient
import com.mongodb.client.MongoClients
import com.mongodb.client.MongoDatabase
import com.wafflestudio.snutt.migration.EvSource
import com.wafflestudio.snutt.migration.MigrationContext
import com.wafflestudio.snutt.migration.MigrationStep
import com.wafflestudio.snutt.migration.MigrationSupport
import com.wafflestudio.snutt.migration.MongoSource
import com.wafflestudio.snutt.migration.step.AggregateStep
import com.wafflestudio.snutt.migration.step.CatalogStep
import com.wafflestudio.snutt.migration.step.CourseStep
import com.wafflestudio.snutt.migration.step.EvLectureStep
import com.wafflestudio.snutt.migration.step.EvaluationStep
import com.wafflestudio.snutt.migration.step.LectureStep
import com.wafflestudio.snutt.migration.step.LegacySearchTagStep
import com.wafflestudio.snutt.migration.step.LegacyTokenStep
import com.wafflestudio.snutt.migration.step.NotificationStep
import com.wafflestudio.snutt.migration.step.ThemeStep
import com.wafflestudio.snutt.migration.step.TimetableStep
import com.wafflestudio.snutt.migration.step.UserDataStep
import com.wafflestudio.snutt.migration.step.UserStep
import com.wafflestudio.snutt.migration.step.ValidateStep
import com.wafflestudio.snutt.parity.seed.SeedAlias
import com.wafflestudio.snutt.parity.seed.SeedUser
import org.bson.Document
import org.springframework.data.redis.connection.RedisStandaloneConfiguration
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.json.JsonMapper

/** v1 저장소. 데이터 소스는 비어 있는 이 저장소에 v1 데이터를 넣는다. */
class LegacyStores(
    val mongo: MongoDatabase,
    val ev: JdbcTemplate,
)

/** 데이터 소스가 넣은 데이터 중 시나리오가 이름으로 부를 수 있는 것. */
class LoadedLegacyData(
    val aliases: List<SeedAlias>,
    val users: Map<String, SeedUser>,
)

/**
 * v1 저장소에 넣는 입력 데이터. 기본은 [com.wafflestudio.snutt.parity.seed.SeedDataSource](코드로 쓴 시드)이고,
 * 외부 덤프는 [SnapshotDataSource]가 같은 인터페이스로 넣는다. docs/parity.md "외부 데이터 형식".
 */
interface ParityDataSource {
    val name: String

    fun load(stores: LegacyStores): LoadedLegacyData
}

object ParityEnvironment {
    private val jsonMapper: JsonMapper = JsonMapper.builder().findAndAddModules().build()

    val mongoClient: MongoClient by lazy { MongoClients.create(ParityContainers.mongoUri) }

    val evSource: EvSource by lazy {
        EvSource(ParityContainers.evJdbcUrl, ParityContainers.MYSQL_ROOT_USER, ParityContainers.mysqlRootPassword)
    }

    private val v1Redis: LettuceConnectionFactory by lazy {
        LettuceConnectionFactory(
            RedisStandaloneConfiguration(ParityContainers.v1Redis.host, ParityContainers.v1Redis.getMappedPort(6379)),
        ).apply { afterPropertiesSet() }
    }

    /** v1 저장소(Mongo 문서, EV 표, v1 Redis)를 비운다. cutover lab도 처음 시드를 넣기 전에 부른다. */
    fun resetV1() {
        val db = mongoClient.getDatabase(ParityContainers.MONGO_DATABASE)
        // drop하면 v1이 기동할 때 만든 인덱스(유일 제약 포함)가 사라진다. 문서만 지운다.
        db.listCollectionNames().forEach { db.getCollection(it).deleteMany(Document()) }
        val ev = evSource.jdbc
        val tables =
            ev.queryForList(
                "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'",
                String::class.java,
            )
        ev.execute(
            ConnectionCallback { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("SET FOREIGN_KEY_CHECKS = 0")
                    tables.filter { it != "flyway_schema_history" }.forEach { statement.execute("TRUNCATE TABLE `$it`") }
                    statement.execute("SET FOREIGN_KEY_CHECKS = 1")
                }
            },
        )
        v1Redis.connection.use { it.serverCommands().flushAll() }
    }

    /** 지금 v1 저장소. 데이터 소스가 데이터를 넣을 때 쓴다. */
    fun legacyStores(): LegacyStores = LegacyStores(mongoClient.getDatabase(ParityContainers.MONGO_DATABASE), evSource.jdbc)

    /** migration 모듈의 MigrationRunner와 같은 순서로 같은 단계를 돈다(Spring 없이 직접 조립). cutover lab도 이 함수로 이관한다. */
    fun migrate(target: JdbcTemplate): MigrationContext {
        val context = MigrationContext()
        val mongo = MongoSource(mongoClient, ParityContainers.MONGO_DATABASE)
        val ev = evSource
        val steps =
            listOf<MigrationStep>(
                CatalogStep(target, context, mongo, jsonMapper),
                UserStep(target, context, mongo),
                CourseStep(target, context, mongo, ev),
                LectureStep(target, context, mongo),
                EvLectureStep(target, context, ev),
                ThemeStep(target, context, mongo, jsonMapper),
                TimetableStep(target, context, mongo, jsonMapper),
                UserDataStep(target, context, mongo),
                NotificationStep(target, context, mongo),
                EvaluationStep(target, context, ev),
                AggregateStep(target, context),
                LegacyTokenStep(target, context),
                LegacySearchTagStep(target, context, ev),
                ValidateStep(target, context, mongo, ev),
            )
        MigrationSupport.requireEmpty(target, steps.flatMap { it.tables }.distinct())
        steps.forEach { it.run() }
        return context
    }
}
