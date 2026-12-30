package com.wafflestudio.snutt.v1compat.snutt

import com.fasterxml.jackson.annotation.JsonProperty
import com.wafflestudio.snutt.core.common.client.ClientInfo
import com.wafflestudio.snutt.core.common.client.CurrentClient
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.client.select
import com.wafflestudio.snutt.core.common.compat.V1Deeplinks
import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.common.enums.LectureCategoryPre2025
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.pagination.MAX_PAGE_SIZE
import com.wafflestudio.snutt.core.common.storage.StorageUriResolver
import com.wafflestudio.snutt.core.domain.bookmark.service.BookmarkService
import com.wafflestudio.snutt.core.domain.clientconfig.service.ClientConfigService
import com.wafflestudio.snutt.core.domain.evaluation.repository.CourseRepository
import com.wafflestudio.snutt.core.domain.feedback.service.FeedbackService
import com.wafflestudio.snutt.core.domain.friend.model.Friend
import com.wafflestudio.snutt.core.domain.friend.service.FriendLinkTokenProvider
import com.wafflestudio.snutt.core.domain.friend.service.FriendService
import com.wafflestudio.snutt.core.domain.friend.service.FriendState
import com.wafflestudio.snutt.core.domain.lecture.service.LectureService
import com.wafflestudio.snutt.core.domain.notification.service.NotificationService
import com.wafflestudio.snutt.core.domain.popup.service.PopupService
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.domain.pushpreference.service.PushPreferenceDto
import com.wafflestudio.snutt.core.domain.pushpreference.service.PushPreferenceItem
import com.wafflestudio.snutt.core.domain.pushpreference.service.PushPreferenceService
import com.wafflestudio.snutt.core.domain.timetable.dto.TimetableDisplay
import com.wafflestudio.snutt.core.domain.timetable.service.TimetableService
import com.wafflestudio.snutt.core.domain.user.model.Nickname
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.vacancy.service.VacancyNotificationService
import com.wafflestudio.snutt.v1compat.auth.V1CurrentUser
import com.wafflestudio.snutt.v1compat.auth.V1Public
import com.wafflestudio.snutt.v1compat.id.V1IdRepository
import com.wafflestudio.snutt.v1compat.id.V1IdTable
import com.wafflestudio.snutt.v1compat.snutt.dto.LegacyBookmarkLectureDto
import com.wafflestudio.snutt.v1compat.snutt.dto.LegacyColorSetDto
import com.wafflestudio.snutt.v1compat.snutt.dto.LegacyLectureDto
import com.wafflestudio.snutt.v1compat.snutt.dto.LegacyOkResponse
import com.wafflestudio.snutt.v1compat.snutt.dto.LegacyPageResponse
import com.wafflestudio.snutt.v1compat.snutt.dto.catalogText
import com.wafflestudio.snutt.v1compat.snutt.dto.legacyColor
import com.wafflestudio.snutt.v1compat.snutt.dto.legacyColorIndex
import com.wafflestudio.snutt.v1compat.snutt.dto.legacyThemeValue
import com.wafflestudio.snutt.v1compat.snutt.dto.toLegacyEvSummary
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Instant

data class LegacyFriendRequest(
    val nickname: String,
)

data class LegacyFriendDisplayNameRequest(
    val displayName: String,
)

data class LegacyBookmarkLectureRequest(
    @param:JsonProperty("lecture_id")
    val lectureId: String,
)

data class LegacyFeedbackRequest(
    val email: String?,
    val message: String,
)

data class LegacyFriendDto(
    val id: String,
    val userId: String,
    val displayName: String?,
    val nickname: LegacyFriendNicknameDto,
    val createdAt: Instant,
)

data class LegacyFriendNicknameDto(
    val nickname: String,
    val tag: String?,
)

data class LegacyFriendLinkResponse(
    val requestToken: String,
)

data class LegacyFriendCoursebookDto(
    val year: Int,
    val semester: Int,
)

data class LegacyFriendTimetableDto(
    val id: String?,
    val userId: String,
    val year: Int,
    val semester: Semester,
    val lectures: List<LegacyFriendTimetableLectureDto>,
    val title: String,
    val theme: Int,
    val themeId: String?,
    val isPrimary: Boolean,
    val updatedAt: Instant,
)

data class LegacyFriendTimetableLectureDto(
    val id: String?,
    val academicYear: String?,
    val category: String?,
    val classPlaceAndTimes: List<LegacyFriendClassPlaceAndTimeDto>,
    val classification: String?,
    val credit: Int?,
    val department: String?,
    val instructor: String?,
    val lectureNumber: String?,
    val quota: Int?,
    val freshmanQuota: Int?,
    val remark: String?,
    val courseNumber: String?,
    val courseTitle: String,
    val color: LegacyColorSetDto?,
    val colorIndex: Int,
    val lectureId: String?,
    val categoryPre2025: String?,
)

data class LegacyFriendClassPlaceAndTimeDto(
    val day: DayOfWeek,
    val place: String?,
    val startMinute: Int,
    val endMinute: Int,
)

private fun TimetableDisplay.toLegacyFriendTimetable(
    userId: String,
    language: Language,
): LegacyFriendTimetableDto =
    LegacyFriendTimetableDto(
        id = timetable.idV1,
        userId = userId,
        year = timetable.year,
        semester = timetable.semester,
        lectures =
            lectures.map { lecture ->
                LegacyFriendTimetableLectureDto(
                    id = lecture.idV1,
                    academicYear = language.select(lecture.academicYear, lecture.academicYearEn).catalogText(lecture.lectureId != null),
                    category = language.select(lecture.category, lecture.categoryEn).catalogText(lecture.lectureId != null),
                    classPlaceAndTimes =
                        lecture.classPlaceAndTimes.map {
                            LegacyFriendClassPlaceAndTimeDto(
                                day = it.day,
                                place = it.place,
                                startMinute = it.startMinute,
                                endMinute = it.endMinute,
                            )
                        },
                    classification =
                        language
                            .select(
                                lecture.classification,
                                lecture.classificationEn,
                            ).catalogText(lecture.lectureId != null),
                    credit = lecture.credit,
                    department = language.select(lecture.department, lecture.departmentEn).catalogText(lecture.lectureId != null),
                    instructor = language.select(lecture.instructor, lecture.instructorEn).catalogText(lecture.lectureId != null),
                    lectureNumber = lecture.lectureNumber,
                    quota = lecture.quota,
                    freshmanQuota = lecture.freshmanQuota,
                    remark = language.select(lecture.remark, lecture.remarkEn).catalogText(lecture.lectureId != null),
                    courseNumber = lecture.courseNumber,
                    courseTitle = language.select(lecture.courseTitle, lecture.courseTitleEn),
                    color = lecture.legacyColor(theme.kind),
                    colorIndex = lecture.legacyColorIndex(theme.kind),
                    lectureId = lecture.lectureIdV1,
                    categoryPre2025 = lecture.categoryPre2025?.let { LectureCategoryPre2025.localize(it, language) },
                )
            },
        title = timetable.title,
        theme = legacyThemeValue(theme.builtinCode),
        themeId = theme.idV1.takeIf { theme.builtinCode == null },
        isPrimary = timetable.isPrimary,
        updatedAt = checkNotNull(timetable.updatedAt),
    )

private fun legacyFriend(
    friend: Friend,
    partner: User,
    myUserId: Long,
) = LegacyFriendDto(
    id = friend.idV1,
    userId = partner.idV1,
    displayName = friend.getPartnerDisplayName(myUserId),
    nickname =
        LegacyFriendNicknameDto(
            nickname = partner.nickname,
            tag = partner.nicknameTag,
        ),
    createdAt = checkNotNull(friend.createdAt),
)

@RestController
@RequestMapping("/v1/friends", "/friends")
class V1CompatFriendController(
    private val v1Ids: V1IdRepository,
    private val friendService: FriendService,
    private val friendLinkTokenProvider: FriendLinkTokenProvider,
    private val legacyFriendLinks: LegacyFriendLinkResolver,
    private val timetableService: TimetableService,
) {
    @GetMapping("")
    fun getFriends(
        @V1CurrentUser user: User,
        @RequestParam state: String,
    ): LegacyPageResponse<LegacyFriendDto> {
        val friendState =
            FriendState.entries.firstOrNull { it.name == state.uppercase() }
                ?: throw SnuttException(ErrorType.INVALID_PARAMETER)
        val content =
            friendService.getMyFriends(user.id!!, friendState).map { (friend, partner) ->
                legacyFriend(friend, partner, user.id!!)
            }
        return LegacyPageResponse(content = content, totalCount = content.size)
    }

    @PostMapping("")
    fun requestFriend(
        @V1CurrentUser user: User,
        @RequestBody body: LegacyFriendRequest,
    ) {
        val separator = body.nickname.lastIndexOf('#')
        val tag = body.nickname.substring(separator + 1)
        if (separator <= 0 || !tag.matches(Regex("[0-9]{4}"))) throw SnuttException(ErrorType.USER_NOT_FOUND_BY_NICKNAME)
        friendService.requestFriend(user.id!!, Nickname(body.nickname.substring(0, separator), tag))
    }

    @PostMapping("/{friendId}/accept")
    fun acceptFriend(
        @V1CurrentUser user: User,
        @PathVariable friendId: String,
    ) {
        friendService.acceptFriend(v1Ids.id(V1IdTable.FRIEND, friendId), user.id!!)
    }

    @PostMapping("/{friendId}/decline")
    fun declineFriend(
        @V1CurrentUser user: User,
        @PathVariable friendId: String,
    ) {
        friendService.declineFriend(v1Ids.id(V1IdTable.FRIEND, friendId), user.id!!)
    }

    @PatchMapping("/{friendId}/display-name")
    fun updateFriendDisplayName(
        @V1CurrentUser user: User,
        @PathVariable friendId: String,
        @RequestBody body: LegacyFriendDisplayNameRequest,
    ) {
        friendService.updateFriendDisplayName(user.id!!, v1Ids.id(V1IdTable.FRIEND, friendId), body.displayName)
    }

    @DeleteMapping("/{friendId}")
    fun breakFriend(
        @V1CurrentUser user: User,
        @PathVariable friendId: String,
    ) {
        friendService.breakFriend(v1Ids.id(V1IdTable.FRIEND, friendId), user.id!!)
    }

    @GetMapping("/generate-link")
    fun generateFriendLink(
        @V1CurrentUser user: User,
    ): LegacyFriendLinkResponse = LegacyFriendLinkResponse(requestToken = friendService.generateFriendRequestLink(user.id!!))

    @PostMapping("/accept-link/{requestToken}")
    fun acceptFriendByLink(
        @V1CurrentUser user: User,
        @PathVariable requestToken: String,
    ): LegacyFriendDto {
        val fromUserId = friendLinkTokenProvider.parse(requestToken) ?: legacyFriendLinks.senderId(requestToken)
        val (friend, partner) = friendService.acceptFriendLinkFrom(user.id!!, fromUserId)
        return legacyFriend(friend, partner, user.id!!)
    }

    @GetMapping("/{friendId}/primary-table")
    fun getPrimaryTable(
        @V1CurrentUser user: User,
        @PathVariable friendId: String,
        @RequestParam year: Int,
        @RequestParam semester: Semester,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyFriendTimetableDto {
        val partnerId = friendService.getAccepted(user.id!!, v1Ids.id(V1IdTable.FRIEND, friendId)).getPartnerUserId(user.id!!)
        val timetable = timetableService.getUserPrimaryTable(partnerId, year, semester)
        val display = timetableService.getTimetableDisplay(partnerId, timetable.id!!)
        return display.toLegacyFriendTimetable(v1Ids.v1Id(V1IdTable.USER, partnerId), clientInfo.language)
    }

    @GetMapping("/{friendId}/coursebooks", "/{friendId}/registered-course-books")
    fun getFriendCoursebooks(
        @V1CurrentUser user: User,
        @PathVariable friendId: String,
    ): List<LegacyFriendCoursebookDto> {
        val partnerId = friendService.getAccepted(user.id!!, v1Ids.id(V1IdTable.FRIEND, friendId)).getPartnerUserId(user.id!!)
        return timetableService
            .getCoursebooksWithPrimaryTable(partnerId)
            .map { LegacyFriendCoursebookDto(year = it.year, semester = it.semester.value) }
    }
}

data class LegacyNotificationDto(
    @param:JsonProperty("_id")
    val id: String,
    @param:JsonProperty("user_id")
    val userId: String?,
    val title: String,
    val message: String,
    val type: Int,
    val deeplink: String?,
    @param:JsonProperty("created_at")
    val createdAt: Instant,
)

data class LegacyNotificationCountResponse(
    val count: Long,
)

@RestController
@RequestMapping("/v1/notification", "/notification")
class V1CompatNotificationController(
    private val v1Ids: V1IdRepository,
    private val notificationService: NotificationService,
    private val legacyNotificationRepository: LegacyNotificationRepository,
) {
    @Transactional
    @GetMapping("")
    fun getNotifications(
        @V1CurrentUser user: User,
        @RequestParam(defaultValue = "0") offset: Long,
        @RequestParam(defaultValue = "20") limit: Int,
        @RequestParam(defaultValue = "0") explicit: Int,
        @CurrentClient clientInfo: ClientInfo,
    ): List<LegacyNotificationDto> {
        if (offset < 0 || limit !in 1..MAX_PAGE_SIZE || offset > Int.MAX_VALUE - limit) {
            throw SnuttException(ErrorType.INVALID_PARAMETER)
        }
        val notifications =
            legacyNotificationRepository.findNotificationsWithOffset(
                userId = user.id!!,
                registeredAt = checkNotNull(user.createdAt),
                fetchLimit = (offset + limit).toInt(),
                limit = limit,
                offset = offset.toInt(),
            )
        if (explicit > 0) legacyNotificationRepository.markChecked(user.id!!, Instant.now())
        val externalIdByUserId = v1Ids.v1Ids(V1IdTable.USER, notifications.mapNotNull { it.userId })
        val deeplinkIds = V1Deeplinks.idsOf(notifications.map { it.deeplink })
        val timetableIdV1s = v1Ids.v1Ids(V1IdTable.TIMETABLE, deeplinkIds.timetableIds)
        val lectureIdV1s = v1Ids.v1Ids(V1IdTable.LECTURE, deeplinkIds.lectureIds)
        return notifications.map {
            LegacyNotificationDto(
                id = it.idV1,
                userId = externalIdByUserId[it.userId],
                title = clientInfo.language.select(it.title, it.titleEn),
                message = clientInfo.language.select(it.message, it.messageEn),
                type = it.type.value,
                deeplink = V1Deeplinks.toV1(it.deeplink, timetableIdV1s, lectureIdV1s),
                createdAt = checkNotNull(it.createdAt),
            )
        }
    }

    @GetMapping("/count")
    fun getUnreadCount(
        @V1CurrentUser user: User,
    ): LegacyNotificationCountResponse = LegacyNotificationCountResponse(count = notificationService.getUnreadCount(user.id!!))
}

data class LegacyBookmarksResponse(
    val year: Int,
    val semester: Int,
    val lectures: List<LegacyBookmarkLectureDto>,
)

data class LegacyExistsResponse(
    val exists: Boolean,
)

@RestController
@RequestMapping("/v1/bookmarks", "/bookmarks")
class V1CompatBookmarkController(
    private val v1Ids: V1IdRepository,
    private val bookmarkService: BookmarkService,
    private val courseRepository: CourseRepository,
    private val lectureService: LectureService,
) {
    @GetMapping("")
    fun getBookmarks(
        @V1CurrentUser user: User,
        @RequestParam year: Int,
        @RequestParam semester: Semester,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyBookmarksResponse {
        val display = bookmarkService.getBookmark(user.id!!, year, semester)
        val courses = courseRepository.findAllById(display.lectures.mapNotNull { it.courseId }).associateBy { it.id!! }
        val classTimesMap = lectureService.classTimesByLectureId(display.lectures.mapNotNull { it.id })
        return LegacyBookmarksResponse(
            year = year,
            semester = semester.value,
            lectures =
                display.lectures.map { lecture ->
                    LegacyBookmarkLectureDto(
                        lecture,
                        classTimesMap[lecture.id].orEmpty(),
                        clientInfo.language,
                        courses[lecture.courseId]?.toLegacyEvSummary(),
                    )
                },
        )
    }

    @GetMapping("/lectures/{lectureId}/state")
    fun existsBookmarkLecture(
        @V1CurrentUser user: User,
        @PathVariable lectureId: String,
    ): LegacyExistsResponse =
        LegacyExistsResponse(exists = bookmarkService.existsBookmarkLecture(user.id!!, v1Ids.id(V1IdTable.LECTURE, lectureId)))

    @PostMapping("/lecture")
    fun addBookmarkLecture(
        @V1CurrentUser user: User,
        @RequestBody body: LegacyBookmarkLectureRequest,
    ) {
        bookmarkService.addLecture(user.id!!, v1Ids.id(V1IdTable.LECTURE, body.lectureId))
    }

    @DeleteMapping("/lecture")
    fun deleteBookmarkLecture(
        @V1CurrentUser user: User,
        @RequestBody body: LegacyBookmarkLectureRequest,
    ) {
        bookmarkService.deleteLecture(user.id!!, v1Ids.id(V1IdTable.LECTURE, body.lectureId))
    }
}

data class LegacyVacancyLecturesResponse(
    val lectures: List<LegacyLectureDto>,
)

@RestController
@RequestMapping("/v1/vacancy-notifications", "/vacancy-notifications")
class V1CompatVacancyNotificationController(
    private val v1Ids: V1IdRepository,
    private val vacancyNotificationService: VacancyNotificationService,
    private val courseRepository: CourseRepository,
    private val lectureService: LectureService,
) {
    @GetMapping("/lectures")
    fun getLectures(
        @V1CurrentUser user: User,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyVacancyLecturesResponse {
        val displays = vacancyNotificationService.getVacancyNotificationLectures(user.id!!)
        val lectureIds = displays.mapNotNull { it.lecture.id }
        val courses = courseRepository.findAllById(displays.mapNotNull { it.lecture.courseId }).associateBy { it.id!! }
        val classTimesMap = lectureService.classTimesByLectureId(lectureIds)
        return LegacyVacancyLecturesResponse(
            lectures =
                displays.map { (lecture, status) ->
                    LegacyLectureDto(
                        lecture,
                        classTimesMap[lecture.id].orEmpty(),
                        clientInfo.language,
                        courses[lecture.courseId]?.toLegacyEvSummary(),
                        status,
                    )
                },
        )
    }

    @GetMapping("/lectures/{lectureId}/state")
    fun exists(
        @V1CurrentUser user: User,
        @PathVariable lectureId: String,
    ): LegacyExistsResponse =
        LegacyExistsResponse(
            exists = vacancyNotificationService.existsVacancyNotification(user.id!!, v1Ids.id(V1IdTable.LECTURE, lectureId)),
        )

    @PostMapping("/lectures/{lectureId}")
    fun add(
        @V1CurrentUser user: User,
        @PathVariable lectureId: String,
    ) {
        vacancyNotificationService.addVacancyNotification(user.id!!, v1Ids.id(V1IdTable.LECTURE, lectureId))
    }

    @DeleteMapping("/lectures/{lectureId}")
    fun delete(
        @V1CurrentUser user: User,
        @PathVariable lectureId: String,
    ) {
        vacancyNotificationService.deleteVacancyNotification(user.id!!, v1Ids.id(V1IdTable.LECTURE, lectureId))
    }
}

data class LegacyPopupDto(
    val id: String,
    val key: String,
    val imageUri: String,
    @param:JsonProperty("image_url")
    val imageUrl: String,
    val linkUrl: String?,
    val hiddenDays: Int?,
    @param:JsonProperty("hidden_days")
    @get:Schema(hidden = true)
    val hiddenDaysSnake: Int?,
)

@V1Public
@RestController
@RequestMapping("/v1/popups", "/popups")
class V1CompatPopupController(
    private val popupService: PopupService,
    private val storageUriResolver: StorageUriResolver,
) {
    @GetMapping("")
    fun getPopups(): LegacyPageResponse<LegacyPopupDto> {
        val popups =
            popupService.getPopups().map {
                val imageUri = storageUriResolver.resolve(it.imageOriginUri)
                LegacyPopupDto(
                    id = it.idV1,
                    key = it.popupKey,
                    imageUri = imageUri,
                    imageUrl = imageUri,
                    linkUrl = it.linkUrl,
                    hiddenDays = it.hiddenDays,
                    hiddenDaysSnake = it.hiddenDays,
                )
            }
        return LegacyPageResponse(content = popups, totalCount = popups.size)
    }
}

@V1Public
@RestController
@RequestMapping("/v1/configs", "/configs")
class V1CompatConfigController(
    private val configService: ClientConfigService,
) {
    @GetMapping("")
    fun getConfigs(
        @CurrentClient clientInfo: ClientInfo,
    ): Map<String, JsonNode> {
        val appVersion = clientInfo.appVersion ?: return emptyMap()
        return configService.getV1Configs(clientInfo.osType, appVersion)
    }
}

@RestController
@RequestMapping("/v1/push/preferences", "/push/preferences")
class V1CompatPushPreferenceController(
    private val pushPreferenceService: PushPreferenceService,
) {
    @GetMapping("")
    fun getPushPreferences(
        @V1CurrentUser user: User,
    ): PushPreferenceDto = pushPreferenceService.getPushPreferences(user.id!!).withDefaults()

    @PostMapping("")
    fun savePushPreferences(
        @V1CurrentUser user: User,
        @RequestBody dto: PushPreferenceDto,
    ) {
        pushPreferenceService.savePushPreferences(user.id!!, dto.withDefaults(includeNormal = true))
    }

    private fun PushPreferenceDto.withDefaults(includeNormal: Boolean = false): PushPreferenceDto {
        val saved = pushPreferences.associateBy { it.type }
        val types = PushPreferenceType.entries.filter { it != PushPreferenceType.NORMAL || includeNormal || it in saved }
        return PushPreferenceDto(types.map { saved[it] ?: PushPreferenceItem(it, isEnabled = true) })
    }
}

@V1Public
@RestController
@RequestMapping("/v1/feedback", "/feedback")
class V1CompatFeedbackController(
    private val feedbackService: FeedbackService,
) {
    @PostMapping("")
    fun postFeedback(
        @RequestBody body: LegacyFeedbackRequest,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyOkResponse {
        feedbackService.postFeedback(
            email = body.email.orEmpty(),
            message = body.message,
            osType = clientInfo.osType,
            osVersion = clientInfo.osVersion,
            appVersion = clientInfo.appVersion ?: "Unknown",
            deviceModel = clientInfo.deviceModel ?: "Unknown",
        )
        return LegacyOkResponse()
    }
}
