package com.wafflestudio.snutt.core.domain.campusmap.service

import com.wafflestudio.snutt.core.domain.building.model.Campus
import com.wafflestudio.snutt.core.domain.building.model.GeoCoordinate
import com.wafflestudio.snutt.core.domain.building.model.PlaceInfo
import com.wafflestudio.snutt.core.domain.campusmap.model.MapSource
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapBuildingRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapEntranceRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapTransitLineRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapTransitLineStopRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapTransitStopRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapWalkEdgeRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapWalkNodeRepository
import com.wafflestudio.snutt.core.domain.campusmap.routing.CampusMap
import com.wafflestudio.snutt.core.domain.campusmap.routing.CampusMapBuilding
import com.wafflestudio.snutt.core.domain.campusmap.routing.TransitNetwork
import com.wafflestudio.snutt.core.domain.campusmap.routing.TransitPattern
import com.wafflestudio.snutt.core.domain.campusmap.routing.TransitPatternStop
import com.wafflestudio.snutt.core.domain.campusmap.routing.WalkGraph
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Component
class CampusMapLoader(
    private val nodeRepository: MapWalkNodeRepository,
    private val edgeRepository: MapWalkEdgeRepository,
    private val buildingRepository: MapBuildingRepository,
    private val entranceRepository: MapEntranceRepository,
    private val stopRepository: MapTransitStopRepository,
    private val lineRepository: MapTransitLineRepository,
    private val lineStopRepository: MapTransitLineStopRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    fun load(): CampusMap {
        val graph =
            WalkGraph.of(
                nodes =
                    nodeRepository.findAll().sortedBy { it.id }.map {
                        WalkGraph.Node(
                            it.id!!,
                            it.latitude,
                            it.longitude,
                            it.elevationM,
                        )
                    },
                edges =
                    edgeRepository
                        .findAll()
                        .sortedBy { it.id }
                        .map { WalkGraph.Edge(it.id!!, it.nodeAId, it.nodeBId, it.kind, it.source == MapSource.ESTIMATED) },
            )
        return CampusMap(
            loadedAt = Instant.now(),
            graph = graph,
            buildings = loadBuildings(graph),
            transit = loadTransit(graph),
        )
    }

    private fun loadBuildings(graph: WalkGraph): Map<PlaceInfo, CampusMapBuilding> {
        val (estimatedEntrances, entrances) = entranceRepository.findAll().partition { it.source == MapSource.ESTIMATED }
        val confirmedByStructure = entrances.groupBy({ it.structureId }, { it.nodeId })
        val estimatedByStructure = estimatedEntrances.groupBy({ it.structureId }, { it.nodeId })
        return buildingRepository.findAll().filter { it.campus == Campus.GWANAK }.associate { building ->
            val connected =
                confirmedByStructure[building.structureId]
                    .orEmpty()
                    .mapNotNull { graph.indexOf(it) }
                    .filter { graph.hasEdges(it) }
                    .distinct()
            val estimated =
                estimatedByStructure[building.structureId]
                    .orEmpty()
                    .mapNotNull { graph.indexOf(it) }
                    .filter { graph.hasEdges(it) }
                    .distinct()
            PlaceInfo(building.campus, building.buildingNumber) to
                CampusMapBuilding(
                    buildingId = building.id!!,
                    campus = building.campus,
                    buildingNumber = building.buildingNumber,
                    nameKor = building.nameKor,
                    nameEng = building.nameEng,
                    location = GeoCoordinate(building.latitude, building.longitude),
                    accessNodes = connected.ifEmpty { estimated },
                    accessEstimated = connected.isEmpty(),
                )
        }
    }

    private fun loadTransit(graph: WalkGraph): TransitNetwork {
        val stops = stopRepository.findAll().associateBy { it.id!! }
        val lineStops = lineStopRepository.findAll().groupBy { it.lineId }
        val patterns =
            lineRepository.findAll().sortedBy { it.id }.mapNotNull { line ->
                val patternStops =
                    lineStops[line.id].orEmpty().sortedBy { it.seq }.map { row ->
                        val stop = stops.getValue(row.stopId)
                        val node = graph.indexOf(stop.nodeId)
                        if (node == null || !graph.hasEdges(node)) {
                            log.warn("노선 {} 방향 {}: 정류장 {}의 정점이 길과 연결되지 않아 노선을 뺀다", line.name, line.direction, stop.name)
                            return@mapNotNull null
                        }
                        TransitPatternStop(
                            stopId = stop.id!!,
                            stopName = stop.name,
                            displayName = row.displayName ?: stop.name,
                            node = node,
                            rideSecToNext = row.rideSecToNext,
                            roadMToNext = row.roadMToNext,
                            pathToNext = row.pathToNext.orEmpty(),
                        )
                    }
                try {
                    TransitPattern(line.id!!, line.name, line.headwayMin, patternStops)
                } catch (e: IllegalArgumentException) {
                    log.warn("노선 {} 방향 {}을 뺀다: {}", line.name, line.direction, e.message)
                    null
                }
            }
        return TransitNetwork(patterns)
    }
}
