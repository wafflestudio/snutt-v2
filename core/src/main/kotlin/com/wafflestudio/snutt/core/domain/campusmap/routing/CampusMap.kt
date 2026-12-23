package com.wafflestudio.snutt.core.domain.campusmap.routing

import com.wafflestudio.snutt.core.domain.building.model.Campus
import com.wafflestudio.snutt.core.domain.building.model.GeoCoordinate
import com.wafflestudio.snutt.core.domain.building.model.PlaceInfo
import java.time.Instant

data class CampusMapBuilding(
    val buildingId: Long,
    val campus: Campus,
    val buildingNumber: String,
    val nameKor: String,
    val nameEng: String,
    val location: GeoCoordinate,
    val accessNodes: List<Int>,
    val accessEstimated: Boolean,
)

class CampusMap(
    val loadedAt: Instant,
    val graph: WalkGraph,
    val buildings: Map<PlaceInfo, CampusMapBuilding>,
    val transit: TransitNetwork,
) {
    fun building(place: PlaceInfo): CampusMapBuilding? = buildings[place]

    fun nearestNode(location: GeoCoordinate): Int? {
        var nearest: Int? = null
        var nearestM = MAX_SNAP_M
        for (node in 0 until graph.nodeCount) {
            if (!graph.hasEdges(node)) continue
            val coordinate = graph.coordinate(node)
            val distance = WalkGraph.distanceM(location.latitude, location.longitude, coordinate.latitude, coordinate.longitude)
            if (distance <= nearestM) {
                nearest = node
                nearestM = distance
            }
        }
        return nearest
    }

    companion object {
        const val MAX_SNAP_M = 200.0
    }
}
