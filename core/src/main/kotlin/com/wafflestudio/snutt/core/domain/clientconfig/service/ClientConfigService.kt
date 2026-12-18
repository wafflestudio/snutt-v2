package com.wafflestudio.snutt.core.domain.clientconfig.service

import com.wafflestudio.snutt.core.common.cache.RedisCache
import com.wafflestudio.snutt.core.common.client.OsType
import com.wafflestudio.snutt.core.common.client.compareAppVersions
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.transaction.afterCommit
import com.wafflestudio.snutt.core.domain.clientconfig.model.ClientConfig
import com.wafflestudio.snutt.core.domain.clientconfig.repository.ClientConfigRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Duration

data class ClientConfigWriteRequest(
    val value: JsonNode,
    val osType: OsType,
    val minVersion: String? = null,
    val maxVersion: String? = null,
)

private data class CachedClientConfig(
    val name: String,
    val osType: OsType,
    val minVersion: String?,
    val maxVersion: String?,
    val value: JsonNode,
) {
    fun isAdaptable(
        osType: OsType,
        appVersion: String,
    ): Boolean =
        this.osType == osType &&
            (minVersion == null || compareAppVersions(appVersion, minVersion) >= 0) &&
            (maxVersion == null || compareAppVersions(appVersion, maxVersion) <= 0)
}

@Service
class ClientConfigService(
    private val clientConfigRepository: ClientConfigRepository,
    private val redisCache: RedisCache,
) {
    fun getConfigs(
        osType: OsType,
        appVersion: String,
    ): Map<String, JsonNode> = adaptableConfigs(osType, appVersion).associate { it.name to it.value }

    /** v1 처럼 같은 이름이 여럿이면 먼저 만든 설정을 쓴다. */
    fun getV1Configs(
        osType: OsType,
        appVersion: String,
    ): Map<String, JsonNode> = adaptableConfigs(osType, appVersion).distinctBy { it.name }.associate { it.name to it.value }

    private fun adaptableConfigs(
        osType: OsType,
        appVersion: String,
    ): List<CachedClientConfig> =
        redisCache
            .getOrPut(CACHE_KEY, CACHE_TTL, Array<CachedClientConfig>::class.java) {
                clientConfigRepository
                    .findAllByOrderByCreatedAtAscIdAsc()
                    .map { CachedClientConfig(it.name, it.osType, it.minVersion, it.maxVersion, it.value) }
                    .toTypedArray()
            }.filter { it.isAdaptable(osType, appVersion) }

    fun getConfigsByName(name: String): List<ClientConfig> = clientConfigRepository.findByNameOrderByCreatedAtDesc(name)

    /**
     * v1 설정 하나는 iOS·Android 두 행으로 옮겨졌다(값·생성 시각이 같다). 그런 두 행을 다시 한 묶음으로 짝짓는다.
     * 짝이 없는 행(v2에서 OS 하나로 만든 설정 등)은 혼자 한 묶음이다. 최근에 만든 것부터 돌려준다.
     */
    fun getV1ConfigGroups(name: String): List<List<ClientConfig>> =
        getConfigsByName(name)
            .groupBy { it.createdAt to it.value }
            .values
            .flatMap { sameOrigin ->
                val ios = sameOrigin.filter { it.osType == OsType.IOS }.sortedBy { it.id }
                val android = sameOrigin.filter { it.osType == OsType.ANDROID }.sortedBy { it.id }
                val pairs = ios.zip(android) { i, a -> listOf(i, a) }
                pairs + (ios.drop(pairs.size) + android.drop(pairs.size)).map { listOf(it) }
            }

    /** [getV1ConfigGroups]에서 [configId]가 속한 묶음을 지운다. */
    @Transactional
    fun deleteV1ConfigGroup(
        name: String,
        configId: Long,
    ) {
        val group =
            getV1ConfigGroups(name).firstOrNull { group -> group.any { it.id == configId } }
                ?: throw SnuttException(ErrorType.CONFIG_NOT_FOUND)
        clientConfigRepository.deleteAll(group)
        evictAfterCommit()
    }

    @Transactional
    fun postConfig(
        name: String,
        request: ClientConfigWriteRequest,
    ): ClientConfig =
        clientConfigRepository
            .save(
                ClientConfig(
                    name = name,
                    osType = request.osType,
                    value = request.value,
                    minVersion = request.minVersion,
                    maxVersion = request.maxVersion,
                ),
            ).also { evictAfterCommit() }

    @Transactional
    fun patchConfig(
        name: String,
        configId: Long,
        request: ClientConfigWriteRequest,
    ): ClientConfig {
        val config =
            clientConfigRepository.findByIdOrNull(configId)
                ?: throw SnuttException(ErrorType.CONFIG_NOT_FOUND)
        if (config.name != name) throw SnuttException(ErrorType.CONFIG_NOT_FOUND)
        config.value = request.value
        config.osType = request.osType
        config.minVersion = request.minVersion
        config.maxVersion = request.maxVersion
        evictAfterCommit()
        return config
    }

    @Transactional
    fun deleteConfig(
        name: String,
        configId: Long,
    ) {
        val config =
            clientConfigRepository.findByIdOrNull(configId)
                ?: throw SnuttException(ErrorType.CONFIG_NOT_FOUND)
        if (config.name != name) throw SnuttException(ErrorType.CONFIG_NOT_FOUND)
        clientConfigRepository.delete(config)
        evictAfterCommit()
    }

    private fun evictAfterCommit() {
        afterCommit { redisCache.evict(CACHE_KEY) }
    }

    companion object {
        private const val CACHE_KEY = "client-configs"
        private val CACHE_TTL: Duration = Duration.ofMinutes(5)
    }
}
