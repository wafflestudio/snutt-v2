package com.wafflestudio.snutt.api.campusmap

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.core.domain.building.model.Campus
import com.wafflestudio.snutt.core.domain.building.model.GeoCoordinate
import com.wafflestudio.snutt.core.domain.building.model.PlaceInfo
import com.wafflestudio.snutt.core.domain.campusmap.model.ElevationSource
import com.wafflestudio.snutt.core.domain.campusmap.model.MapBuilding
import com.wafflestudio.snutt.core.domain.campusmap.model.MapEntrance
import com.wafflestudio.snutt.core.domain.campusmap.model.MapSource
import com.wafflestudio.snutt.core.domain.campusmap.model.MapStructure
import com.wafflestudio.snutt.core.domain.campusmap.model.MapTransitLine
import com.wafflestudio.snutt.core.domain.campusmap.model.MapTransitLineStop
import com.wafflestudio.snutt.core.domain.campusmap.model.MapTransitStop
import com.wafflestudio.snutt.core.domain.campusmap.model.MapWalkEdge
import com.wafflestudio.snutt.core.domain.campusmap.model.MapWalkNode
import com.wafflestudio.snutt.core.domain.campusmap.model.TransitLineKind
import com.wafflestudio.snutt.core.domain.campusmap.model.WalkEdgeKind
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapBuildingRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapEntranceRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapStructureRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapTransitLineRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapTransitLineStopRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapTransitStopRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapWalkEdgeRepository
import com.wafflestudio.snutt.core.domain.campusmap.repository.MapWalkNodeRepository
import com.wafflestudio.snutt.core.domain.campusmap.routing.TransitLeg
import com.wafflestudio.snutt.core.domain.campusmap.service.CampusMapProvider
import com.wafflestudio.snutt.core.domain.campusmap.service.CampusRouteService
import com.wafflestudio.snutt.core.domain.campusmap.service.RoutePoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import kotlin.math.cos

class CampusMapIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired lateinit var nodeRepository: MapWalkNodeRepository

    @Autowired lateinit var edgeRepository: MapWalkEdgeRepository

    @Autowired lateinit var structureRepository: MapStructureRepository

    @Autowired lateinit var buildingRepository: MapBuildingRepository

    @Autowired lateinit var entranceRepository: MapEntranceRepository

    @Autowired lateinit var stopRepository: MapTransitStopRepository

    @Autowired lateinit var lineRepository: MapTransitLineRepository

    @Autowired lateinit var lineStopRepository: MapTransitLineStopRepository

    @Autowired lateinit var provider: CampusMapProvider

    @Autowired lateinit var routeService: CampusRouteService

    private val first = PlaceInfo(Campus.GWANAK, "1")
    private val second = PlaceInfo(Campus.GWANAK, "2")

    private fun node(
        northM: Double,
        eastM: Double = 0.0,
    ): MapWalkNode =
        nodeRepository.save(
            MapWalkNode(
                latitude = 37.46 + northM / 111194.93,
                longitude = 126.95 + eastM / (111194.93 * cos(Math.toRadians(37.46))),
                elevationM = 100.0,
                elevationSource = ElevationSource.DEM,
                source = MapSource.OSM,
            ),
        )

    private fun edge(
        a: MapWalkNode,
        b: MapWalkNode,
        kind: WalkEdgeKind = WalkEdgeKind.PATH,
    ): MapWalkEdge {
        val (low, high) = listOf(a.id!!, b.id!!).sorted()
        return edgeRepository.save(MapWalkEdge(low, high, kind, source = MapSource.OSM))
    }

    private fun structureWithoutPolygon(name: String): Long = structureRepository.save(MapStructure(name, source = MapSource.SNU_MAP)).id!!

    private fun seedMap(): Map<String, MapWalkNode> {
        val entrance = node(0.0)
        val middle = node(500.0, eastM = 300.0)
        val far = node(1000.0)
        val unconnected = node(-30.0)
        edge(entrance, middle)
        edge(middle, far)

        val structure =
            structureRepository.save(
                MapStructure("인문관", listOf(GeoCoordinate(37.46, 126.95)), source = MapSource.OSM),
            )
        buildingRepository.save(
            MapBuilding("1", Campus.GWANAK, "인문관1", "Humanities 1", 37.46, 126.95, structure.id!!, MapSource.OSM),
        )
        entranceRepository.save(
            MapEntrance(structure.id!!, entrance.id!!, source = MapSource.OSM),
        )
        entranceRepository.save(MapEntrance(structure.id!!, unconnected.id!!, source = MapSource.OSM))
        val secondStructure = structureWithoutPolygon("인문관2")
        buildingRepository.save(MapBuilding("2", Campus.GWANAK, "인문관2", "", 37.47, 126.95, secondStructure, MapSource.SNU_MAP))
        entranceRepository.save(MapEntrance(secondStructure, far.id!!, source = MapSource.ESTIMATED))

        val stopA = stopRepository.save(MapTransitStop("정문", "21299", 37.46, 126.95, entrance.id!!, MapSource.OSM))
        val stopB = stopRepository.save(MapTransitStop("후문", null, 37.47, 126.95, far.id!!, MapSource.OSM))
        val line = lineRepository.save(MapTransitLine("셔틀", 0, TransitLineKind.SHUTTLE, 6, MapSource.SNU_MAP))
        lineStopRepository.save(
            MapTransitLineStop(
                line.id!!,
                0,
                stopA.id!!,
                "정문",
                60,
                roadMToNext = 1000,
                pathToNext = listOf(GeoCoordinate(37.46, 126.95), GeoCoordinate(37.47, 126.95)),
            ),
        )
        lineStopRepository.save(MapTransitLineStop(line.id!!, 1, stopB.id!!))
        return mapOf("entrance" to entrance, "middle" to middle, "far" to far)
    }

    @Test
    fun loadsMapAndRoutesBetweenBuildings() {
        val nodes = seedMap()
        val map = provider.refresh()

        assertEquals(4, map.graph.nodeCount)
        assertEquals(2, map.graph.edgeCount)

        val firstBuilding = map.building(first)!!
        assertFalse(firstBuilding.accessEstimated)
        assertEquals(listOf(nodes.getValue("entrance").id), firstBuilding.accessNodes.map { map.graph.nodeId(it) })
        val secondBuilding = map.building(second)!!
        assertTrue(secondBuilding.accessEstimated)
        assertEquals(listOf(nodes.getValue("far").id), secondBuilding.accessNodes.map { map.graph.nodeId(it) })

        val routes = routeService.routes(first, second)!!
        val walk = routes.walk!!
        assertEquals(1166.2, walk.distanceM, 1.0)
        assertEquals(2, walk.steps.size)

        val transit = routes.fastestTransit!!
        val ride = transit.legs.single() as TransitLeg.Ride
        assertEquals(listOf("셔틀"), ride.lines.map { it.lineName })
        assertEquals("정문", ride.from.displayName)
        assertEquals(180.0 + 60.0, transit.timeSec, 1e-9)

        assertEquals(transit, routes.leastWalkingTransit)
        assertNull(routeService.routes(first, PlaceInfo(Campus.GWANAK, "없는동")))
    }

    @Test
    fun keepsLoadedMapUntilRefreshed() {
        val nodes = seedMap()
        val loaded = provider.refresh()
        assertEquals(2, loaded.graph.edgeCount)

        edge(nodes.getValue("entrance"), nodes.getValue("far"))
        assertSame(loaded, provider.current())

        val map = provider.refresh()
        assertEquals(3, map.graph.edgeCount)
        assertEquals(1000.0, routeService.routes(first, second)!!.walk!!.distanceM, 1.0)
    }

    @Test
    fun routesFromNearestNodeToLocation() {
        val nodes = seedMap()
        val map = provider.refresh()
        val nearEntrance = GeoCoordinate(37.46 + 20 / 111194.93, 126.95)

        val walk = routeService.routes(RoutePoint.Location(nearEntrance), RoutePoint.Building(second))!!.walk!!

        assertEquals(nodes.getValue("entrance").id, map.graph.nodeId(walk.start))
        assertEquals(1166.2, walk.distanceM, 1.0)
        assertNull(routeService.routes(RoutePoint.Location(GeoCoordinate(37.5, 126.95)), RoutePoint.Building(second)))
    }

    @Test
    fun dropsTransitRoutesSlowerThanWalking() {
        seedMap()
        val line = lineRepository.findAll().single()
        line.headwayMin = 60
        lineRepository.save(line)
        provider.refresh()

        val routes = routeService.routes(first, second)!!

        assertTrue(routes.walk!!.timeSec < 1800.0 + 60.0)
        assertNull(routes.fastestTransit)
        assertNull(routes.leastWalkingTransit)
    }

    @Test
    fun sameBuildingNumberOnAnotherCampusIsSeparateBuilding() {
        seedMap()
        val yeongeon =
            buildingRepository.save(
                MapBuilding("1", Campus.YEONGEON, "연건1", "", 37.58, 127.0, structureWithoutPolygon("연건1"), MapSource.OSM),
            )
        val map = provider.refresh()

        assertEquals(yeongeon.id, map.building(PlaceInfo(Campus.YEONGEON, "1"))!!.buildingId)
        assertNotEquals(yeongeon.id, map.building(first)!!.buildingId)
        assertThrows<DataAccessException> {
            buildingRepository.save(
                MapBuilding("1", Campus.YEONGEON, "중복", "", 37.58, 127.0, structureWithoutPolygon("중복"), MapSource.OSM),
            )
        }
    }

    @Test
    fun edgeKeepsNodeOrderAndIsUniquePerKind() {
        val nodes = seedMap()
        val entrance = nodes.getValue("entrance").id!!
        val middle = nodes.getValue("middle").id!!

        assertThrows<DataAccessException> {
            edgeRepository.save(MapWalkEdge(middle, entrance, WalkEdgeKind.STEPS, source = MapSource.OSM))
        }
        assertThrows<DataAccessException> {
            edgeRepository.save(MapWalkEdge(entrance, middle, WalkEdgeKind.PATH, source = MapSource.OSM))
        }
        edgeRepository.save(MapWalkEdge(entrance, middle, WalkEdgeKind.STEPS, source = MapSource.OSM))
    }
}
