package com.wafflestudio.snutt.core.domain.campusmap.routing

import com.wafflestudio.snutt.core.domain.building.model.GeoCoordinate
import com.wafflestudio.snutt.core.domain.campusmap.model.WalkEdgeKind
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test

class TransitRouterTest {
    private val graph =
        TestGraph()
            .apply {
                node(1, -50.0)
                node(10, 0.0)
                node(11, 1000.0)
                node(12, 2000.0)
                node(13, 3000.0)
                node(2, 3050.0)
                edge(1, 10)
                edge(10, 11, WalkEdgeKind.ROAD)
                edge(11, 12, WalkEdgeKind.ROAD)
                edge(12, 13, WalkEdgeKind.ROAD)
                edge(13, 2)
            }.build()

    private fun stop(
        id: Long,
        node: Long,
        ride: Int?,
    ) = TransitPatternStop(
        stopId = id,
        stopName = "정류장$id",
        displayName = "정류장$id",
        node = graph.at(node),
        rideSecToNext = ride,
        roadMToNext = ride?.let { 1000 },
        pathToNext = if (ride == null) emptyList() else listOf(graph.coordinate(graph.at(node)), GeoCoordinate(0.0, 0.0)),
    )

    private fun pattern(
        id: Long,
        name: String,
        headwayMin: Int,
        stops: List<TransitPatternStop>,
    ) = TransitPattern(id, name, headwayMin, stops)

    private fun route(
        network: TransitNetwork,
        from: Long,
        to: Long,
    ) = TransitRouter.route(graph, network, listOf(graph.at(from)), listOf(graph.at(to)))

    private val line = pattern(7, "5511", 10, listOf(stop(100, 10, 120), stop(101, 11, 150), stop(103, 13, null)))

    @Test
    fun ridesWhenFasterAndSplitsLegs() {
        val result = route(TransitNetwork(listOf(line)), 1, 2)!!

        assertThat(result.legs.map { it::class.simpleName }).containsExactly("Walk", "Ride", "Walk")
        val ride = result.legs[1] as TransitLeg.Ride
        assertThat(ride.from.stopId).isEqualTo(100L)
        assertThat(ride.to.stopId).isEqualTo(103L)
        assertThat(ride.stopCount).isEqualTo(2)
        assertThat(result.waitSec).isEqualTo(300.0)
        assertThat(result.rideSec).isEqualTo(270.0)
        assertThat(ride.distanceM).isEqualTo(2000.0)
        assertThat(result.timeSec).isCloseTo(result.walkSec + result.waitSec + result.rideSec, within(1e-6))
        assertThat(result.transferCount).isZero()
    }

    @Test
    fun alwaysRidesAtLeastOnceEvenIfWalkingIsFaster() {
        val result = route(TransitNetwork(listOf(line)), 10, 11)!!

        val rides = result.legs.filterIsInstance<TransitLeg.Ride>()
        assertThat(rides).hasSize(1)
        assertThat(result.timeSec).isEqualTo(300.0 + 120.0)
        assertThat(result.legs.filterIsInstance<TransitLeg.Walk>()).isEmpty()
    }

    @Test
    fun transfersWhenTwoLinesTogetherAreFaster() {
        val first = pattern(20, "A", 4, listOf(stop(500, 10, 100), stop(501, 11, null)))
        val second = pattern(21, "B", 4, listOf(stop(502, 11, 100), stop(503, 13, null)))

        val result = route(TransitNetwork(listOf(first, second)), 1, 2)!!

        val rides = result.legs.filterIsInstance<TransitLeg.Ride>()
        assertThat(rides.map { it.lines.single().lineName }).containsExactly("A", "B")
        assertThat(result.transferCount).isEqualTo(1)
        assertThat(result.waitSec).isEqualTo(120.0 + 120.0)
    }

    @Test
    fun combinesLinesServingSameStopsButLeavesOutSlowerOnes() {
        val other = pattern(8, "셔틀", 10, listOf(stop(200, 10, 250), stop(201, 13, null)))
        val detour = pattern(9, "우회", 10, listOf(stop(300, 10, 2000), stop(301, 13, null)))

        val result = route(TransitNetwork(listOf(line, other, detour)), 1, 2)!!

        val ride = result.legs.filterIsInstance<TransitLeg.Ride>().single()
        assertThat(ride.lines.map { it.lineName }).containsExactly("셔틀", "5511")
        assertThat(ride.waitSec).isCloseTo(200.0, within(1e-6))
        assertThat(ride.rideSec).isEqualTo(270.0)
        assertThat(ride.from.stopId).isEqualTo(200L)
    }

    @Test
    fun loopLineRidesThroughItsEndWithoutWaitingAgain() {
        val loop =
            pattern(
                10,
                "순환",
                5,
                listOf(stop(400, 10, 60), stop(401, 11, 60), stop(402, 12, 60), stop(403, 10, null)),
            )

        val result = route(TransitNetwork(listOf(loop)), 12, 11)!!

        val ride = result.legs.filterIsInstance<TransitLeg.Ride>().single()
        assertThat(ride.stopCount).isEqualTo(2)
        assertThat(ride.rideSec).isEqualTo(120.0)
        assertThat(result.waitSec).isEqualTo(150.0)
    }
}
