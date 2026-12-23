package com.wafflestudio.snutt.core.domain.campusmap.routing

import com.wafflestudio.snutt.core.domain.building.model.GeoCoordinate
import kotlin.math.pow

data class TransitPatternStop(
    val stopId: Long,
    val stopName: String,
    val displayName: String,
    val node: Int,
    val rideSecToNext: Int?,
    val roadMToNext: Int?,
    val pathToNext: List<GeoCoordinate>,
)

data class TransitPattern(
    val lineId: Long,
    val lineName: String,
    val headwayMin: Int,
    val stops: List<TransitPatternStop>,
) {
    val isLoop: Boolean = stops.size >= 3 && stops.first().node == stops.last().node

    val rideStops: List<TransitPatternStop> = if (isLoop) stops.dropLast(1) + stops else stops

    init {
        require(stops.size >= 2) { "$lineName: 정류장이 2개 이상이어야 한다" }
        require(stops.dropLast(1).all { it.rideSecToNext != null }) { "$lineName: 마지막이 아닌 정류장에 탑승 시간이 없다" }
        require(headwayMin > 0) { "$lineName: 배차간격은 0보다 커야 한다" }
    }

    val expectedWaitSec: Double = headwayMin * 30.0

    fun rideSec(
        from: Int,
        to: Int,
    ): Double = (from until to).sumOf { rideStops[it].rideSecToNext!!.toDouble() }
}

data class RideOption(
    val pattern: TransitPattern,
    val fromIndex: Int,
    val toIndex: Int,
) {
    val rideSec: Double = pattern.rideSec(fromIndex, toIndex)
    val stopCount: Int get() = toIndex - fromIndex
    val stops: List<TransitPatternStop> get() = pattern.rideStops.subList(fromIndex, toIndex + 1)
}

data class HopChoice(
    val options: List<RideOption>,
    val waitSec: Double,
    val rideSec: Double,
) {
    val timeSec: Double get() = waitSec + rideSec
}

class TransitHop(
    val fromNode: Int,
    val toNode: Int,
    options: List<RideOption>,
) {
    val choice: HopChoice

    init {
        val byRide = options.sortedBy { it.rideSec }
        val singles = byRide.map { HopChoice(listOf(it), it.pattern.expectedWaitSec, it.rideSec) }
        val groups =
            (2..byRide.size).map { size ->
                val group = byRide.take(size)
                HopChoice(group, expectedFirstWaitSec(group.map { it.pattern.headwayMin * 60.0 }), group.last().rideSec)
            }
        choice = (singles + groups).minWith(compareBy<HopChoice> { it.timeSec }.thenByDescending { it.options.size })
    }

    private fun expectedFirstWaitSec(headwaysSec: List<Double>): Double {
        var poly = doubleArrayOf(1.0)
        for (headway in headwaysSec) {
            val next = DoubleArray(poly.size + 1)
            for (i in poly.indices) {
                next[i] += poly[i]
                next[i + 1] -= poly[i] / headway
            }
            poly = next
        }
        val end = headwaysSec.min()
        return poly.indices.sumOf { poly[it] * end.pow(it + 1) / (it + 1) }
    }
}

class TransitNetwork(
    val patterns: List<TransitPattern>,
) {
    val hops: List<TransitHop>
    private val hopsByNode: Map<Int, List<Int>>

    init {
        val best = LinkedHashMap<Pair<Int, Int>, LinkedHashMap<Long, RideOption>>()
        for (pattern in patterns) {
            val stops = pattern.rideStops
            val boardable = if (pattern.isLoop) pattern.stops.size - 1 else stops.size - 1
            for (i in 0 until boardable) {
                val last = if (pattern.isLoop) i + pattern.stops.size - 1 else stops.size - 1
                for (j in i + 1..last) {
                    val from = stops[i].node
                    val to = stops[j].node
                    if (from == to) continue
                    val option = RideOption(pattern, i, j)
                    val byLine = best.getOrPut(from to to) { LinkedHashMap() }
                    val current = byLine[pattern.lineId]
                    if (current == null || option.rideSec < current.rideSec) byLine[pattern.lineId] = option
                }
            }
        }
        hops = best.map { (key, byLine) -> TransitHop(key.first, key.second, byLine.values.toList()) }
        hopsByNode = hops.indices.groupBy { hops[it].fromNode }
    }

    fun hopsFrom(node: Int): List<Int> = hopsByNode[node].orEmpty()
}
