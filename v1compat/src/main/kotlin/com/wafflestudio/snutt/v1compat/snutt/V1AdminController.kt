package com.wafflestudio.snutt.v1compat.snutt

import com.wafflestudio.snutt.core.common.client.LocalizedMessage
import com.wafflestudio.snutt.core.common.client.OsType
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.mail.UserMailType
import com.wafflestudio.snutt.core.common.push.LocalizedPushMessage
import com.wafflestudio.snutt.core.common.storage.FileUploadUri
import com.wafflestudio.snutt.core.common.storage.StorageSource
import com.wafflestudio.snutt.core.common.storage.StorageUriResolver
import com.wafflestudio.snutt.core.common.storage.UploadUriIssuer
import com.wafflestudio.snutt.core.domain.auth.AuthProvider
import com.wafflestudio.snutt.core.domain.clientconfig.model.ClientConfig
import com.wafflestudio.snutt.core.domain.clientconfig.service.ClientConfigService
import com.wafflestudio.snutt.core.domain.diary.service.DiaryNotificationTrigger
import com.wafflestudio.snutt.core.domain.diary.service.DiaryService
import com.wafflestudio.snutt.core.domain.maillog.model.MailLogStatus
import com.wafflestudio.snutt.core.domain.maillog.service.MailLogService
import com.wafflestudio.snutt.core.domain.notification.model.NotificationType
import com.wafflestudio.snutt.core.domain.notification.model.toNotification
import com.wafflestudio.snutt.core.domain.notification.service.NotificationService
import com.wafflestudio.snutt.core.domain.notification.service.PushService
import com.wafflestudio.snutt.core.domain.popup.service.PopupService
import com.wafflestudio.snutt.core.domain.popup.service.PopupWriteRequest
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.domain.registrationperiod.model.RegistrationDate
import com.wafflestudio.snutt.core.domain.registrationperiod.model.SemesterRegistrationPeriod
import com.wafflestudio.snutt.core.domain.registrationperiod.service.SemesterRegistrationPeriodService
import com.wafflestudio.snutt.core.domain.user.service.UserService
import com.wafflestudio.snutt.v1compat.auth.V1AdminOnly
import com.wafflestudio.snutt.v1compat.id.V1IdRepository
import com.wafflestudio.snutt.v1compat.id.V1IdTable
import com.wafflestudio.snutt.v1compat.snutt.dto.LegacyOkResponse
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Instant

data class LegacyAdminUserSearchResponse(
    val id: String,
    val email: String?,
    val isEmailVerified: Boolean,
    val nickname: String,
    val localId: String?,
    val isAdmin: Boolean,
    val active: Boolean,
    val regDate: Instant,
    val lastLoginTimestamp: Long,
    val authProviders: List<AuthProvider>,
    val socialAccounts: LegacySocialAccounts,
)

data class LegacySocialAccounts(
    val googleEmail: String?,
    val kakaoEmail: String?,
    val appleEmail: String?,
    val facebookName: String?,
)

data class LegacyAdminMailLogResponse(
    val id: String,
    val type: UserMailType,
    val status: MailLogStatus,
    val email: String?,
    val requestedLocalId: String?,
    val subject: String?,
    val body: String?,
    val errorMessage: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

data class LegacyRegistrationPeriodDto(
    val id: String,
    val year: Int,
    val semester: Semester,
    val registrationPeriodList: List<RegistrationDate>,
    val createdAt: Instant?,
    val updatedAt: Instant?,
)

data class LegacyAdminDiaryClassTypeDto(
    val id: String,
    val name: String,
    val active: Boolean,
    val createdAt: Instant?,
    val updatedAt: Instant?,
)

data class LegacyAdminDiaryQuestionDto(
    val id: String,
    val question: String,
    val shortQuestion: String,
    val answers: List<String>,
    val shortAnswers: List<String>,
    val targetDailyClassTypeIds: List<String>,
    val active: Boolean,
    val createdAt: Instant?,
    val updatedAt: Instant?,
)

data class LegacyInsertNotificationRequest(
    // null이면 모든 사용자에게 보낸다.
    val userId: String? = null,
    val title: String,
    val body: String,
    val insertFcm: Boolean,
    val shouldSendAsDataMessage: Boolean = false,
    val type: NotificationType = NotificationType.NORMAL,
    val dataPayload: Map<String, String> = emptyMap(),
)

data class LegacyAdminConfigDto(
    val id: String,
    val data: JsonNode,
    val minVersion: LegacyConfigVersionDto?,
    val maxVersion: LegacyConfigVersionDto?,
)

// v1은 iOS·Android 버전이 늘 함께 있었다. v2에서 OS 하나로만 만든 설정이면 다른 쪽은 null이다.
data class LegacyConfigVersionDto(
    val ios: String?,
    val android: String?,
)

data class LegacyPostPopupRequest(
    val key: String,
    val imageOriginUri: String,
    val linkUrl: String? = null,
    val hiddenDays: Int? = null,
)

data class LegacyDiaryAddQuestionRequest(
    val question: String,
    val shortQuestion: String,
    val answers: List<String>,
    val shortAnswers: List<String>,
    val targetDailyClassTypes: List<String>,
)

private fun SemesterRegistrationPeriod.toLegacy() =
    LegacyRegistrationPeriodDto(idV1, year, semester, registrationPeriodList, createdAt, updatedAt)

// v1처럼 알림 유형에 맞는 푸시 설정을 따른다.
private fun NotificationType.pushPreference() =
    when (this) {
        NotificationType.LECTURE_UPDATE -> PushPreferenceType.LECTURE_UPDATE
        NotificationType.LECTURE_VACANCY -> PushPreferenceType.VACANCY_NOTIFICATION
        NotificationType.DIARY -> PushPreferenceType.DIARY
        else -> PushPreferenceType.NORMAL
    }

/** v1 설정 하나로 묶인 iOS·Android 행. id는 묶음에서 가장 작은 v2 id다. */
private fun List<ClientConfig>.toLegacyConfig(): LegacyAdminConfigDto {
    val ios = firstOrNull { it.osType == OsType.IOS }
    val android = firstOrNull { it.osType == OsType.ANDROID }

    fun version(of: (ClientConfig) -> String?): LegacyConfigVersionDto? {
        val iosVersion = ios?.let(of)
        val androidVersion = android?.let(of)
        return if (iosVersion == null && androidVersion == null) null else LegacyConfigVersionDto(iosVersion, androidVersion)
    }
    return LegacyAdminConfigDto(
        id = minOf { it.id!! }.toString(),
        data = first().value,
        minVersion = version { it.minVersion },
        maxVersion = version { it.maxVersion },
    )
}

@RestController
@V1AdminOnly
@RequestMapping("/v1/admin", "/admin")
class V1AdminController(
    private val semesterRegistrationPeriodService: SemesterRegistrationPeriodService,
    private val userService: UserService,
    private val diaryService: DiaryService,
    private val mailLogService: MailLogService,
    private val notificationService: NotificationService,
    private val pushService: PushService,
    private val configService: ClientConfigService,
    private val popupService: PopupService,
    private val uploadUriIssuer: UploadUriIssuer,
    private val storageUriResolver: StorageUriResolver,
    private val v1Ids: V1IdRepository,
    private val diaryNotificationTrigger: DiaryNotificationTrigger,
) {
    @PostMapping("/insert_noti")
    fun insertNotification(
        @RequestBody body: LegacyInsertNotificationRequest,
    ): LegacyOkResponse {
        val userId = body.userId?.let { userService.get(v1Ids.id(V1IdTable.USER, it)).id!! }
        val message =
            LocalizedPushMessage(
                title = LocalizedMessage(ko = body.title, en = body.title),
                body = LocalizedMessage(ko = body.body, en = body.body),
                urlScheme = body.dataPayload[URL_SCHEME_KEY],
                shouldSendAsDataMessage = body.shouldSendAsDataMessage,
                data = body.dataPayload - URL_SCHEME_KEY,
            )
        when {
            !body.insertFcm -> notificationService.sendNotification(message.toNotification(userId, body.type))
            userId != null -> pushService.sendPushAndNotification(listOf(userId), message, body.type, body.type.pushPreference())
            else -> pushService.sendGlobalPushAndNotification(message, body.type)
        }
        return LegacyOkResponse()
    }

    @GetMapping("/configs/{name}")
    fun getConfigs(
        @PathVariable name: String,
    ): List<LegacyAdminConfigDto> = configService.getV1ConfigGroups(name).map { it.toLegacyConfig() }

    @DeleteMapping("/configs/{name}/{id}")
    fun deleteConfig(
        @PathVariable name: String,
        @PathVariable id: String,
    ): LegacyOkResponse {
        configService.deleteV1ConfigGroup(name, id.toLongOrNull() ?: throw SnuttException(ErrorType.CONFIG_NOT_FOUND))
        return LegacyOkResponse()
    }

    @PostMapping("/images/{source}/upload-uris")
    fun getUploadUris(
        @PathVariable source: String,
        @RequestParam(defaultValue = "1") count: Int,
    ): List<FileUploadUri> {
        val storageSource =
            StorageSource.entries.firstOrNull { it.name.equals(source, ignoreCase = true) }
                ?: throw SnuttException(ErrorType.INVALID_PARAMETER)
        if (count !in 1..MAX_UPLOAD_FILE_COUNT) throw SnuttException(ErrorType.TOO_MANY_FILES)
        return uploadUriIssuer.issue(storageSource, count)
    }

    @PostMapping("/popups")
    fun postPopup(
        @RequestBody body: LegacyPostPopupRequest,
    ): LegacyPopupDto {
        val popup = popupService.postPopup(PopupWriteRequest(body.key, body.imageOriginUri, body.linkUrl, body.hiddenDays))
        val imageUri = storageUriResolver.resolve(popup.imageOriginUri)
        return LegacyPopupDto(
            id = popup.idV1,
            key = popup.popupKey,
            imageUri = imageUri,
            imageUrl = imageUri,
            linkUrl = popup.linkUrl,
            hiddenDays = popup.hiddenDays,
            hiddenDaysSnake = popup.hiddenDays,
        )
    }

    // v1처럼 없는 팝업을 지워도 성공으로 응답한다.
    @DeleteMapping("/popups/{id}")
    fun deletePopup(
        @PathVariable id: String,
    ): LegacyOkResponse {
        v1Ids.idOrNull(V1IdTable.POPUP, id)?.let { popupService.deletePopup(it) }
        return LegacyOkResponse()
    }

    @PostMapping("/diary/dailyClassTypes")
    fun insertDiaryDailyClassType(
        @RequestParam name: String,
    ): LegacyOkResponse {
        diaryService.addOrEnableDailyClassType(name)
        return LegacyOkResponse()
    }

    @DeleteMapping("/diary/dailyClassTypes")
    fun removeDiaryDailyClassType(
        @RequestParam name: String,
    ): LegacyOkResponse {
        diaryService.disableDailyClassType(name)
        return LegacyOkResponse()
    }

    @PostMapping("/diary/questions")
    fun insertDiaryQuestion(
        @RequestBody body: LegacyDiaryAddQuestionRequest,
    ): LegacyOkResponse {
        val knownTypes = diaryService.getAllDailyClassTypes().map { it.name }.toSet()
        if (!knownTypes.containsAll(body.targetDailyClassTypes)) throw SnuttException(ErrorType.DIARY_DAILY_CLASS_TYPE_NOT_FOUND)
        if (body.answers.size != body.shortAnswers.size) throw SnuttException(ErrorType.INVALID_DIARY_QUESTION)
        diaryService.addQuestion(
            question = body.question,
            shortQuestion = body.shortQuestion,
            answers = body.answers,
            shortAnswers = body.shortAnswers,
            targetDailyClassTypes = body.targetDailyClassTypes,
        )
        return LegacyOkResponse()
    }

    // v1처럼 없는 질문을 지워도 성공으로 응답한다.
    @DeleteMapping("/diary/questions/{id}")
    fun removeDiaryQuestion(
        @PathVariable id: String,
    ): LegacyOkResponse {
        v1Ids.idOrNull(V1IdTable.DIARY_QUESTION, id)?.let { diaryService.removeQuestion(it) }
        return LegacyOkResponse()
    }

    @GetMapping("/registrationPeriods")
    fun getSemesterRegistrationPeriods(): List<LegacyRegistrationPeriodDto> =
        semesterRegistrationPeriodService.getAll().map { it.toLegacy() }

    @GetMapping("/registrationPeriods/{year}/{semester}")
    fun getSemesterRegistrationPeriod(
        @PathVariable year: Int,
        @PathVariable semester: Semester,
    ): LegacyRegistrationPeriodDto? = semesterRegistrationPeriodService.getByYearAndSemester(year, semester)?.toLegacy()

    @GetMapping("/users/search")
    fun searchUsersByEmail(
        @RequestParam email: String,
    ): List<LegacyAdminUserSearchResponse> =
        userService.searchByEmailWithAuthInfo(email).map { info ->
            val user = info.user
            LegacyAdminUserSearchResponse(
                id = user.idV1,
                email = user.email,
                nickname = "${user.nickname}#${user.nicknameTag}",
                localId = user.localId,
                isAdmin = user.isAdmin,
                isEmailVerified = user.isEmailVerified,
                active = user.active,
                regDate = checkNotNull(user.createdAt),
                lastLoginTimestamp = user.lastLoginAt.toEpochMilli(),
                authProviders = info.authProviders,
                socialAccounts =
                    LegacySocialAccounts(
                        googleEmail = info.socialAuths.firstOrNull { it.provider == AuthProvider.GOOGLE }?.email,
                        kakaoEmail = info.socialAuths.firstOrNull { it.provider == AuthProvider.KAKAO }?.email,
                        appleEmail = info.socialAuths.firstOrNull { it.provider == AuthProvider.APPLE }?.email,
                        facebookName = info.socialAuths.firstOrNull { it.provider == AuthProvider.FACEBOOK }?.displayName,
                    ),
            )
        }

    @GetMapping("/mailLogs")
    fun getMailLogs(
        @RequestParam email: String?,
        @RequestParam localId: String?,
    ): List<LegacyAdminMailLogResponse> =
        mailLogService.find(email, localId).map { log ->
            LegacyAdminMailLogResponse(
                id = log.idV1,
                type = log.type,
                status = log.status,
                email = log.email,
                requestedLocalId = log.requestedLocalId,
                subject = log.subject,
                body = log.body,
                errorMessage = log.errorMessage,
                createdAt = checkNotNull(log.createdAt).toEpochMilli(),
                updatedAt = checkNotNull(log.updatedAt).toEpochMilli(),
            )
        }

    @PostMapping("/diary/notifier/trigger")
    fun triggerDiaryNotifier(): LegacyOkResponse {
        diaryNotificationTrigger.sendDiaryNotificationsNow()
        return LegacyOkResponse()
    }

    @GetMapping("/diary/dailyClassTypes")
    fun getAllDiaryDailyClassTypes(): List<LegacyAdminDiaryClassTypeDto> =
        diaryService.getAllDailyClassTypes().map { LegacyAdminDiaryClassTypeDto(it.idV1, it.name, it.active, it.createdAt, it.updatedAt) }

    // 수업 날짜 도입 전 강의일기 기록의 classDate 를 작성 시각 기준으로 채운다. 여러 번 호출해도 안전하다.
    @PostMapping("/diary/submissions/backfill-class-date")
    fun backfillDiarySubmissionClassDates(): Map<String, Int> = mapOf("count" to diaryService.backfillSubmissionClassDates())

    @GetMapping("/diary/questions")
    fun getDiaryQuestions(): List<LegacyAdminDiaryQuestionDto> {
        val questions = diaryService.getActiveQuestions()
        val targets = diaryService.getQuestionTargetDailyClassTypeIds(questions.map { it.id!! })
        val typeIdV1s = diaryService.getAllDailyClassTypes().associate { it.id!! to it.idV1 }
        return questions.map {
            LegacyAdminDiaryQuestionDto(
                id = it.idV1,
                question = it.question,
                shortQuestion = it.shortQuestion,
                answers = it.answerList,
                shortAnswers = it.shortAnswerList,
                targetDailyClassTypeIds = targets[it.id].orEmpty().mapNotNull { typeId -> typeIdV1s[typeId] },
                active = it.active,
                createdAt = it.createdAt,
                updatedAt = it.updatedAt,
            )
        }
    }

    private companion object {
        const val URL_SCHEME_KEY = "url_scheme"
        const val MAX_UPLOAD_FILE_COUNT = 10
    }
}
