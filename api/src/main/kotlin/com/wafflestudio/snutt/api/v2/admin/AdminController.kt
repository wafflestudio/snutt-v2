package com.wafflestudio.snutt.api.v2.admin

import com.wafflestudio.snutt.api.auth.AdminOnly
import com.wafflestudio.snutt.api.scheduler.DiaryScheduler
import com.wafflestudio.snutt.core.common.client.LocalizedMessage
import com.wafflestudio.snutt.core.common.client.OsType
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.push.LocalizedPushMessage
import com.wafflestudio.snutt.core.common.storage.FileUploadUri
import com.wafflestudio.snutt.core.common.storage.StorageSource
import com.wafflestudio.snutt.core.common.storage.UploadUriIssuer
import com.wafflestudio.snutt.core.domain.auth.AuthProvider
import com.wafflestudio.snutt.core.domain.clientconfig.service.ClientConfigService
import com.wafflestudio.snutt.core.domain.clientconfig.service.ClientConfigWriteRequest
import com.wafflestudio.snutt.core.domain.diary.service.DiaryService
import com.wafflestudio.snutt.core.domain.maillog.service.MailLogService
import com.wafflestudio.snutt.core.domain.notification.model.NotificationType
import com.wafflestudio.snutt.core.domain.notification.model.toNotification
import com.wafflestudio.snutt.core.domain.notification.service.NotificationService
import com.wafflestudio.snutt.core.domain.notification.service.PushService
import com.wafflestudio.snutt.core.domain.popup.service.PopupService
import com.wafflestudio.snutt.core.domain.popup.service.PopupWriteRequest
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.domain.registrationperiod.model.RegistrationDate
import com.wafflestudio.snutt.core.domain.registrationperiod.service.SemesterRegistrationPeriodService
import com.wafflestudio.snutt.core.domain.user.service.UserService
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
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

data class InsertNotificationRequest(
    val userId: Long? = null,
    @field:NotBlank val title: String,
    val titleEn: String? = null,
    @field:NotBlank val message: String,
    val messageEn: String? = null,
    val type: NotificationType = NotificationType.NORMAL,
    val deeplink: String? = null,
    val sendPush: Boolean = false,
    val shouldSendAsDataMessage: Boolean = false,
)

data class AdminConfigWriteRequest(
    val value: JsonNode,
    val osType: OsType,
    val minVersion: String? = null,
    val maxVersion: String? = null,
)

data class AdminPopupWriteRequest(
    @field:NotBlank val popupKey: String,
    @field:NotBlank val imageOriginUri: String,
    val linkUrl: String? = null,
    val hiddenDays: Int? = null,
)

data class AdminUserSearchResponse(
    val id: Long,
    val email: String?,
    val isEmailVerified: Boolean,
    val nickname: String,
    val nicknameTag: String,
    val localId: String?,
    val isAdmin: Boolean,
    val active: Boolean,
    val createdAt: Long,
    val lastLoginAt: Long,
    val authProviders: List<AuthProvider>,
    val socialAccounts: AdminSocialAccountsResponse,
)

data class AdminSocialAccountsResponse(
    val googleEmail: String?,
    val kakaoEmail: String?,
    val appleEmail: String?,
    val facebookName: String?,
)

data class AdminDiaryQuestionWriteRequest(
    @field:NotBlank val question: String,
    @field:NotBlank val shortQuestion: String,
    val answers: List<String>,
    val shortAnswers: List<String>,
    val targetDailyClassTypes: List<String>,
)

@RestController
@AdminOnly
@RequestMapping("/v2/admin")
class AdminController(
    private val notificationService: NotificationService,
    private val pushService: PushService,
    private val configService: ClientConfigService,
    private val popupService: PopupService,
    private val semesterRegistrationPeriodService: SemesterRegistrationPeriodService,
    private val userService: UserService,
    private val diaryService: DiaryService,
    private val diaryScheduler: DiaryScheduler,
    private val uploadUriIssuer: UploadUriIssuer,
    private val mailLogService: MailLogService,
) {
    @PostMapping("/images/{source}/upload-uris")
    fun getUploadUris(
        @PathVariable source: StorageSource,
        @RequestParam(defaultValue = "1") count: Int,
    ): List<FileUploadUri> {
        if (count !in 1..MAX_UPLOAD_FILE_COUNT) throw SnuttException(ErrorType.TOO_MANY_FILES)
        return uploadUriIssuer.issue(source, count)
    }

    private companion object {
        const val MAX_UPLOAD_FILE_COUNT = 10
    }

    @PostMapping("/diary/notifier/trigger")
    fun triggerDiaryNotifier() {
        diaryScheduler.sendDiaryNotificationsNow()
    }

    @PostMapping("/notifications")
    fun insertNotification(
        @Valid @RequestBody body: InsertNotificationRequest,
    ) {
        val userId = body.userId
        val message =
            LocalizedPushMessage(
                title = LocalizedMessage(ko = body.title, en = body.titleEn?.takeIf { it.isNotBlank() } ?: body.title),
                body = LocalizedMessage(ko = body.message, en = body.messageEn?.takeIf { it.isNotBlank() } ?: body.message),
                urlScheme = body.deeplink,
                shouldSendAsDataMessage = body.shouldSendAsDataMessage,
            )
        when {
            !body.sendPush -> notificationService.sendNotification(message.toNotification(userId, body.type))
            userId != null -> pushService.sendPushAndNotification(listOf(userId), message, body.type, PushPreferenceType.NORMAL)
            else -> pushService.sendGlobalPushAndNotification(message, body.type)
        }
    }

    @PostMapping("/configs/{name}")
    fun postConfig(
        @PathVariable name: String,
        @Valid @RequestBody body: AdminConfigWriteRequest,
    ): AdminConfigResponse = configService.postConfig(name, body.toWriteRequest()).toResponse()

    @GetMapping("/configs/{name}")
    fun getConfigs(
        @PathVariable name: String,
    ): List<AdminConfigResponse> = configService.getConfigsByName(name).map { it.toResponse() }

    @PatchMapping("/configs/{name}/{configId}")
    fun patchConfig(
        @PathVariable name: String,
        @PathVariable configId: Long,
        @Valid @RequestBody body: AdminConfigWriteRequest,
    ): AdminConfigResponse = configService.patchConfig(name, configId, body.toWriteRequest()).toResponse()

    @DeleteMapping("/configs/{name}/{configId}")
    fun deleteConfig(
        @PathVariable name: String,
        @PathVariable configId: Long,
    ) {
        configService.deleteConfig(name, configId)
    }

    @PostMapping("/popups")
    fun postPopup(
        @Valid @RequestBody body: AdminPopupWriteRequest,
    ): AdminPopupResponse =
        popupService
            .postPopup(
                PopupWriteRequest(
                    popupKey = body.popupKey,
                    imageOriginUri = body.imageOriginUri,
                    linkUrl = body.linkUrl,
                    hiddenDays = body.hiddenDays,
                ),
            ).toResponse()

    @DeleteMapping("/popups/{popupId}")
    fun deletePopup(
        @PathVariable popupId: Long,
    ) {
        popupService.deletePopup(popupId)
    }

    @GetMapping("/registration-periods")
    fun getSemesterRegistrationPeriods(): List<AdminRegistrationPeriodResponse> =
        semesterRegistrationPeriodService.getAll().map { it.toResponse() }

    @GetMapping("/registration-periods/{year}/{semester}")
    fun getSemesterRegistrationPeriod(
        @PathVariable year: Int,
        @PathVariable semester: Semester,
    ): AdminRegistrationPeriodResponse? = semesterRegistrationPeriodService.getByYearAndSemester(year, semester)?.toResponse()

    @PatchMapping("/registration-periods/{year}/{semester}")
    fun patchSemesterRegistrationPeriod(
        @PathVariable year: Int,
        @PathVariable semester: Semester,
        @RequestBody registrationPeriods: List<RegistrationDate>,
    ) {
        semesterRegistrationPeriodService.upsert(year, semester, registrationPeriods)
    }

    @DeleteMapping("/registration-periods/{year}/{semester}")
    fun deleteSemesterRegistrationPeriod(
        @PathVariable year: Int,
        @PathVariable semester: Semester,
    ) {
        semesterRegistrationPeriodService.delete(year, semester)
    }

    @GetMapping("/users/search")
    fun searchUsersByEmail(
        @RequestParam email: String,
    ): List<AdminUserSearchResponse> =
        userService.searchByEmailWithAuthInfo(email).map { info ->
            val user = info.user
            AdminUserSearchResponse(
                id = user.id!!,
                email = user.email,
                nickname = user.nickname,
                nicknameTag = user.nicknameTag,
                localId = user.localId,
                isAdmin = user.isAdmin,
                isEmailVerified = user.isEmailVerified,
                active = user.active,
                createdAt = checkNotNull(user.createdAt).toEpochMilli(),
                lastLoginAt = user.lastLoginAt.toEpochMilli(),
                authProviders = info.authProviders,
                socialAccounts =
                    AdminSocialAccountsResponse(
                        googleEmail = info.socialAuths.firstOrNull { it.provider == AuthProvider.GOOGLE }?.email,
                        kakaoEmail = info.socialAuths.firstOrNull { it.provider == AuthProvider.KAKAO }?.email,
                        appleEmail = info.socialAuths.firstOrNull { it.provider == AuthProvider.APPLE }?.email,
                        facebookName = info.socialAuths.firstOrNull { it.provider == AuthProvider.FACEBOOK }?.displayName,
                    ),
            )
        }

    @GetMapping("/mail-logs")
    fun getMailLogs(
        @RequestParam email: String?,
        @RequestParam localId: String?,
    ): List<AdminMailLogResponse> = mailLogService.find(email, localId).map { it.toResponse() }

    @GetMapping("/diary/daily-class-types")
    fun getAllDiaryDailyClassTypes(): List<AdminDiaryDailyClassTypeResponse> = diaryService.getAllDailyClassTypes().map { it.toResponse() }

    @GetMapping("/diary/questions")
    fun getDiaryQuestions(): List<AdminDiaryQuestionResponse> = diaryService.getActiveQuestions().map { it.toResponse() }

    @PostMapping("/diary/daily-class-types")
    fun insertDiaryDailyClassType(
        @RequestParam name: String,
    ) {
        diaryService.addOrEnableDailyClassType(name)
    }

    @DeleteMapping("/diary/daily-class-types")
    fun removeDiaryDailyClassType(
        @RequestParam name: String,
    ) {
        diaryService.disableDailyClassType(name)
    }

    @PostMapping("/diary/questions")
    fun insertDiaryQuestion(
        @Valid @RequestBody body: AdminDiaryQuestionWriteRequest,
    ) {
        diaryService.addQuestion(
            question = body.question,
            shortQuestion = body.shortQuestion,
            answers = body.answers,
            shortAnswers = body.shortAnswers,
            targetDailyClassTypes = body.targetDailyClassTypes,
        )
    }

    // 수업 날짜 도입 전 강의일기 기록의 classDate 를 작성 시각 기준으로 채운다. 여러 번 호출해도 안전하다.
    @PostMapping("/diary/submissions/backfill-class-date")
    fun backfillDiarySubmissionClassDates(): AdminDiaryClassDateBackfillResponse =
        AdminDiaryClassDateBackfillResponse(count = diaryService.backfillSubmissionClassDates())

    @DeleteMapping("/diary/questions/{questionId}")
    fun removeDiaryQuestion(
        @PathVariable questionId: Long,
    ) {
        diaryService.removeQuestion(questionId)
    }

    private fun AdminConfigWriteRequest.toWriteRequest() =
        ClientConfigWriteRequest(
            value = value,
            osType = osType,
            minVersion = minVersion,
            maxVersion = maxVersion,
        )
}
