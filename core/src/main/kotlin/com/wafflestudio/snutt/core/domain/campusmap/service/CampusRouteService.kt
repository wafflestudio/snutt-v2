package com.wafflestudio.snutt.core.domain.campusmap.service

import com.wafflestudio.snutt.core.domain.building.model.GeoCoordinate
import com.wafflestudio.snutt.core.domain.building.model.PlaceInfo
import com.wafflestudio.snutt.core.domain.campusmap.routing.CampusMap
import com.wafflestudio.snutt.core.domain.campusmap.routing.TransitRoute
import com.wafflestudio.snutt.core.domain.campusmap.routing.TransitRouter
import com.wafflestudio.snutt.core.domain.campusmap.routing.WalkRoute
import com.wafflestudio.snutt.core.domain.campusmap.routing.WalkRouter
import org.springframework.stereotype.Service

sealed interface RoutePoint {
    data class Building(
        val place: PlaceInfo,
    ) : RoutePoint

    data class Location(
        val coordinate: GeoCoordinate,
    ) : RoutePoint
}

data class CampusRoutes(
    val walk: WalkRoute?,
    val fastestTransit: TransitRoute?,
    val leastWalkingTransit: TransitRoute?,
)

@Service
class CampusRouteService(
    private val provider: CampusMapProvider,
) {
    fun routes(
        from: PlaceInfo,
        to: PlaceInfo,
        allowIndoor: Boolean = true,
    ): CampusRoutes? = routes(RoutePoint.Building(from), RoutePoint.Building(to), allowIndoor)

    fun routes(
        from: RoutePoint,
        to: RoutePoint,
        allowIndoor: Boolean = true,
    ): CampusRoutes? {
        val map = provider.current()
        val origin = map.nodesOf(from) ?: return null
        val destination = map.nodesOf(to) ?: return null
        val walk = WalkRouter.route(map.graph, origin, destination, allowIndoor)

        val candidates =
            WALK_WEIGHTS.mapNotNull { weight ->
                TransitRouter
                    .route(map.graph, map.transit, origin, destination, weight, allowIndoor)
                    ?.takeIf { walk == null || it.timeSec < walk.timeSec }
            }
        return CampusRoutes(
            walk = walk,
            fastestTransit = candidates.minByOrNull { it.timeSec },
            leastWalkingTransit = candidates.minWithOrNull(compareBy({ it.walkSec }, { it.timeSec })),
        )
    }

    private fun CampusMap.nodesOf(point: RoutePoint): List<Int>? =
        when (point) {
            is RoutePoint.Building -> building(point.place)?.accessNodes
            is RoutePoint.Location -> nearestNode(point.coordinate)?.let { listOf(it) }
        }

    companion object {
        private val WALK_WEIGHTS = listOf(1.0, 1.5, 2.0, 3.0, 5.0, 10.0, 1e6)
    }
}
