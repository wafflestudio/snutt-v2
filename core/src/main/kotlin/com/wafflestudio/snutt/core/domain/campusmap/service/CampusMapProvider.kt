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

    fun current(): CampusMap {
        val map = current
        if (map != null && !map.isExpired()) return map
        return refreshIfExpired()
    }

    @Synchronized
    fun refresh(): CampusMap {
        val next = loader.load()
        current = next
        log.info("캠퍼스 지도를 읽었다 (정점 {}, 간선 {})", next.graph.nodeCount, next.graph.edgeCount)
        return next
    }

    @Synchronized
    private fun refreshIfExpired(): CampusMap {
        val map = current
        if (map != null && !map.isExpired()) return map
        return refresh()
    }

    private fun CampusMap.isExpired(): Boolean = Duration.between(loadedAt, Instant.now()) >= RELOAD_INTERVAL

    companion object {
        private val RELOAD_INTERVAL: Duration = Duration.ofDays(1)
    }
}
