package com.wafflestudio.snutt.core.domain.campusmap.service

import com.wafflestudio.snutt.core.domain.campusmap.routing.CampusMap
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant

@Component
class CampusMapProvider(
    private val loader: CampusMapLoader,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var current: CampusMap? = null

    @Volatile
    private var nextRefreshAt: Instant = Instant.MIN

    fun current(): CampusMap {
        val map = current
        if (map != null && Instant.now() < nextRefreshAt) return map
        return refreshIfDue()
    }

    @Synchronized
    fun refresh(): CampusMap {
        val next = loader.load()
        current = next
        nextRefreshAt = next.loadedAt.plus(RELOAD_INTERVAL)
        log.info("캠퍼스 지도를 읽었다 (정점 {}, 간선 {})", next.graph.nodeCount, next.graph.edgeCount)
        return next
    }

    @Synchronized
    private fun refreshIfDue(): CampusMap {
        val map = current
        if (map != null && Instant.now() < nextRefreshAt) return map
        if (map == null) return refresh()
        return try {
            refresh()
        } catch (e: Exception) {
            nextRefreshAt = Instant.now().plus(RETRY_INTERVAL)
            log.warn("캠퍼스 지도를 다시 읽지 못해 읽어 둔 지도를 계속 쓴다", e)
            map
        }
    }

    companion object {
        private val RELOAD_INTERVAL: Duration = Duration.ofDays(1)
        private val RETRY_INTERVAL: Duration = Duration.ofMinutes(10)
    }
}
