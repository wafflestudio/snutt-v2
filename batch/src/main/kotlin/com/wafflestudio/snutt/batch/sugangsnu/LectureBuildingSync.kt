package com.wafflestudio.snutt.batch.sugangsnu

import com.wafflestudio.snutt.batch.sugangsnu.data.SnuMapSearchItem
import com.wafflestudio.snutt.batch.sugangsnu.data.SnuMapSearchResult
import com.wafflestudio.snutt.core.domain.building.model.Campus
import com.wafflestudio.snutt.core.domain.building.model.GeoCoordinate
import com.wafflestudio.snutt.core.domain.building.model.LectureBuilding
import com.wafflestudio.snutt.core.domain.building.model.PlaceInfo
import com.wafflestudio.snutt.core.domain.building.repository.LectureBuildingRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class LectureBuildingSync(
    private val snuMapApi: SnuMapApi,
    private val lectureBuildingRepository: LectureBuildingRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun sync(places: List<String>) {
        val buildingNumbers =
            places
                .flatMap { PlaceInfo.getValuesOf(it) }
                .filter { it.campus == Campus.GWANAK }
                .map { it.buildingNumber }
                .distinct()
        if (buildingNumbers.isEmpty()) return
        val existing = lectureBuildingRepository.findByBuildingNumberIn(buildingNumbers).associateBy { it.buildingNumber }
        val failed = mutableListOf<String>()
        buildingNumbers.forEach { buildingNumber ->
            runCatching { update(buildingNumber, existing[buildingNumber]) }
                .onFailure { failed += buildingNumber }
        }
        if (failed.isNotEmpty()) log.warn("건물 정보를 갱신하지 못했다: {}", failed)
    }

    private fun update(
        buildingNumber: String,
        current: LectureBuilding?,
    ) {
        val item = snuMapApi.search(buildingNumber).mostProbableItem(buildingNumber) ?: return
        val fetched =
            LectureBuilding(
                buildingNumber = buildingNumber,
                buildingNameKor = item.name,
                buildingNameEng = item.ename.orEmpty(),
                campus = Campus.GWANAK,
                locationInDecimal = coordinate(item.latVal, item.lonVal) ?: current?.locationInDecimal,
            )
        when {
            current == null -> lectureBuildingRepository.save(fetched)
            !current.sameAs(fetched) -> lectureBuildingRepository.save(current.apply { copyFrom(fetched) })
        }
    }

    private fun LectureBuilding.sameAs(other: LectureBuilding): Boolean =
        buildingNameKor == other.buildingNameKor &&
            buildingNameEng == other.buildingNameEng &&
            locationInDecimal == other.locationInDecimal

    private fun LectureBuilding.copyFrom(other: LectureBuilding) {
        buildingNameKor = other.buildingNameKor
        buildingNameEng = other.buildingNameEng
        locationInDecimal = other.locationInDecimal
    }

    private fun coordinate(
        latitude: Double?,
        longitude: Double?,
    ): GeoCoordinate? = if (latitude != null && longitude != null) GeoCoordinate(latitude, longitude) else null

    private fun SnuMapSearchResult.mostProbableItem(buildingNumber: String): SnuMapSearchItem? =
        searchList
            .filter { it.conType == "F" && it.facType == "OTHER" && it.vilDongNm == buildingNumber }
            .minByOrNull { it.name.length }
}
