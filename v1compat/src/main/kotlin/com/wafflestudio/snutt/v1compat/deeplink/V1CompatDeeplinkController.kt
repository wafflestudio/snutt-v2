package com.wafflestudio.snutt.v1compat.deeplink

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.domain.timetable.service.TimetableService
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.v1compat.auth.V1CurrentUser
import com.wafflestudio.snutt.v1compat.id.V1IdRepository
import com.wafflestudio.snutt.v1compat.id.V1IdTable
import io.swagger.v3.oas.annotations.Operation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

data class LegacyDeeplinkResolveRequest(
    val timetableId: Long? = null,
    val lectureId: Long? = null,
)

data class LegacyDeeplinkResolveResponse(
    val timetableId: String?,
    val lectureId: String?,
)

@RestController
@RequestMapping("/v1/deeplinks")
class V1CompatDeeplinkController(
    private val v1Ids: V1IdRepository,
    private val timetableService: TimetableService,
) {
    @Operation(summary = "딥링크의 v2 id를 ObjectId로 변환", description = "timetableId와 lectureId 중 하나 이상을 보낸다. 시간표는 요청한 사용자의 소유여야 한다.")
    @Transactional(readOnly = true)
    @PostMapping("/resolve")
    fun resolve(
        @V1CurrentUser user: User,
        @RequestBody request: LegacyDeeplinkResolveRequest,
    ): LegacyDeeplinkResolveResponse {
        if (request.timetableId == null && request.lectureId == null) throw SnuttException(ErrorType.INVALID_PARAMETER)
        val timetableId = request.timetableId?.let { timetableService.getTimetable(user.id!!, it).idV1 }
        val lectureId = request.lectureId?.let { v1Ids.v1Id(V1IdTable.LECTURE, it) }
        return LegacyDeeplinkResolveResponse(timetableId, lectureId)
    }
}
