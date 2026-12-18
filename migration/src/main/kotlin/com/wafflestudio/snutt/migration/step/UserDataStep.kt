package com.wafflestudio.snutt.migration.step

import com.wafflestudio.snutt.migration.IdSequence
import com.wafflestudio.snutt.migration.MigrationContext
import com.wafflestudio.snutt.migration.MigrationStep
import com.wafflestudio.snutt.migration.MigrationSupport
import com.wafflestudio.snutt.migration.MongoSource
import com.wafflestudio.snutt.migration.bool
import com.wafflestudio.snutt.migration.docs
import com.wafflestudio.snutt.migration.id
import com.wafflestudio.snutt.migration.instant
import com.wafflestudio.snutt.migration.oid
import com.wafflestudio.snutt.migration.oids
import com.wafflestudio.snutt.migration.orNow
import com.wafflestudio.snutt.migration.requireInt
import com.wafflestudio.snutt.migration.requireStr
import com.wafflestudio.snutt.migration.str
import com.wafflestudio.snutt.migration.toSqlTimestamp
import org.bson.Document
import org.bson.types.ObjectId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.ZoneId

@Component
class UserDataStep(
    jdbc: JdbcTemplate,
    context: MigrationContext,
    private val mongo: MongoSource,
) : MigrationStep(jdbc, context) {
    override val tables =
        listOf(
            "bookmark_lecture",
            "vacancy_notification",
            "user_device",
            "push_preference",
            "friend",
            "diary_submission",
            "diary_submission_daily_class_type",
            "diary_submission_answer",
        )

    override fun run() {
        migrateBookmarks()
        migrateVacancyNotifications()
        migrateUserDevices()
        migratePushPreferences()
        migrateFriends()
        migrateDiarySubmissions()
    }

    private fun migrateBookmarks() {
        val ids = IdSequence()
        val bookmarked = HashSet<Pair<Long, Long>>()
        writer(
            "bookmark_lecture",
            listOf("id", "user_id", "lecture_id", "created_at", "updated_at"),
        ).use { out ->
            mongo.each("bookmarks") { doc ->
                val lectureRefs = doc.docs("lectures").map { it.id() }.distinct()
                val userId = context.userIds[doc.oid("user_id")]
                if (userId == null) {
                    context.resolved(MigrationSupport.ResolutionReasons.BOOKMARK_USER_MISSING, lectureRefs.size)
                    return@each
                }
                val lectureIds = lectureRefs.mapNotNull(context.lectureIds::get)
                context.resolved(MigrationSupport.ResolutionReasons.BOOKMARK_LECTURE_MISSING, lectureRefs.size - lectureIds.size)
                val newLectureIds = lectureIds.filter { bookmarked.add(userId to it) }
                context.resolved(MigrationSupport.ResolutionReasons.BOOKMARK_LECTURE_MERGED, lectureIds.size - newLectureIds.size)
                val now = Instant.now().toSqlTimestamp()
                newLectureIds.forEach { lectureId ->
                    out.add(ids.next(), userId, lectureId, now, now)
                }
            }
        }
        log.info("북마크 이관: 담긴 강의 {}건", ids.peek() - 1)
    }

    private fun migrateVacancyNotifications() {
        val ids = IdSequence()
        val seen = HashSet<String>()
        writer(
            "vacancy_notification",
            listOf("id", "user_id", "lecture_id", "created_at", "updated_at"),
        ).use { out ->
            mongo.each("vacancy_notifications") { doc ->
                val userId = context.userIds[doc.oid("userId")]
                if (userId == null) {
                    context.resolved(MigrationSupport.ResolutionReasons.VACANCY_USER_MISSING)
                    return@each
                }
                val lectureId = context.lectureIds[doc.oid("lectureId")]
                if (lectureId == null) {
                    context.resolved(MigrationSupport.ResolutionReasons.VACANCY_LECTURE_MISSING)
                    return@each
                }
                if (!seen.add("$userId\u0000$lectureId")) {
                    context.resolved(MigrationSupport.ResolutionReasons.VACANCY_DUPLICATE)
                    return@each
                }
                val now = Instant.now().toSqlTimestamp()
                out.add(ids.next(), userId, lectureId, now, now)
            }
        }
        log.info("빈자리 알림 이관: {}건", ids.peek() - 1)
    }

    private fun migrateUserDevices() {
        val activeOwner = HashMap<String, Pair<Instant, String>>()
        mongo.each("userDevice") { doc ->
            val userId = context.userIds[doc.oid("userId")]
            if (userId == null || userId in context.inactiveUserIds || doc.bool("isDeleted")) return@each
            val registrationId = doc.requireStr("fcmRegistrationId")
            val updatedAt = doc.instant("updatedAt") ?: Instant.EPOCH
            val owner = activeOwner[registrationId]
            if (owner == null || updatedAt >= owner.first) activeOwner[registrationId] = updatedAt to doc.id()
        }

        val ids = IdSequence()
        writer(
            "user_device",
            listOf(
                "id",
                "user_id",
                "os_type",
                "os_version",
                "device_id",
                "device_model",
                "app_type",
                "app_version",
                "fcm_registration_id",
                "is_deleted",
                "created_at",
                "updated_at",
            ),
        ).use { out ->
            mongo.each("userDevice") { doc ->
                val userId = context.userIds[doc.oid("userId")]
                if (userId == null) {
                    context.resolved(MigrationSupport.ResolutionReasons.DEVICE_USER_MISSING)
                    return@each
                }
                val registrationId = doc.requireStr("fcmRegistrationId")
                val inactiveUser = !doc.bool("isDeleted") && userId in context.inactiveUserIds
                val duplicateActiveRegistrationId =
                    !doc.bool("isDeleted") && !inactiveUser && activeOwner.getValue(registrationId).second != doc.id()
                val missingRegistrationId = !doc.bool("isDeleted") && registrationId.isBlank()
                if (inactiveUser) context.resolved(MigrationSupport.ResolutionReasons.DEVICE_USER_INACTIVE)
                if (duplicateActiveRegistrationId) context.resolved(MigrationSupport.ResolutionReasons.DEVICE_REGISTRATION_DUPLICATE)
                if (missingRegistrationId) context.resolved(MigrationSupport.ResolutionReasons.DEVICE_REGISTRATION_MISSING)
                out.add(
                    ids.next(),
                    userId,
                    doc.str("osType"),
                    doc.str("osVersion"),
                    doc.str("deviceId"),
                    doc.str("deviceModel"),
                    doc.str("appType"),
                    doc.str("appVersion"),
                    registrationId,
                    doc.bool("isDeleted") || inactiveUser || duplicateActiveRegistrationId || missingRegistrationId,
                    doc.instant("createdAt").orNow().toSqlTimestamp(),
                    doc.instant("updatedAt").orNow().toSqlTimestamp(),
                )
            }
        }
        log.info("기기 이관: {}건", ids.peek() - 1)
    }

    private fun migratePushPreferences() {
        val ids = IdSequence()
        writer("push_preference", listOf("id", "user_id", "type", "is_enabled", "created_at", "updated_at")).use { out ->
            mongo.each("pushPreference") { doc ->
                val userId = context.userIds[doc.oid("userId")]
                val preferences = doc.docs("pushPreferences")
                if (userId == null) {
                    context.resolved(MigrationSupport.ResolutionReasons.PUSH_PREFERENCE_USER_MISSING, preferences.size)
                    return@each
                }
                val now = Instant.now().toSqlTimestamp()
                preferences.forEach { preference ->
                    out.add(ids.next(), userId, preference.requireStr("type"), preference.bool("isEnabled"), now, now)
                }
            }
        }
        log.info("푸시 설정 이관: {}건", ids.peek() - 1)
    }

    private fun migrateFriends() {
        val friends = LinkedHashMap<String, Document>()
        mongo.each("friend") { doc ->
            val fromUserId = context.userIds[doc.oid("fromUserId")]
            val toUserId = context.userIds[doc.oid("toUserId")]
            if (fromUserId == null || toUserId == null) {
                context.resolved(MigrationSupport.ResolutionReasons.FRIEND_USER_MISSING)
                return@each
            }
            if (fromUserId in context.inactiveUserIds || toUserId in context.inactiveUserIds) {
                context.resolved(MigrationSupport.ResolutionReasons.FRIEND_USER_INACTIVE)
                return@each
            }
            val key = "${minOf(fromUserId, toUserId)}\u0000${maxOf(fromUserId, toUserId)}"
            // v1은 친구 요청·링크 수락 때 중복 확인과 저장 사이에 경합이 있어 같은 두 사용자의 친구 문서가 여럿인 경우가 있다.
            // v1 친구 목록에 보이던 수락된 관계를 우선하고, 그중 가장 최근에 수정한 것을 남긴다.
            val previous = friends[key]
            if (previous != null) {
                context.resolved(MigrationSupport.ResolutionReasons.FRIEND_DUPLICATE)
                if (FRIEND_PRIORITY.compare(doc, previous) <= 0) return@each
            }
            friends[key] = doc
        }

        val ids = IdSequence()
        writer(
            "friend",
            listOf(
                "id",
                "idv1",
                "from_user_id",
                "to_user_id",
                "from_display_name",
                "to_display_name",
                "is_accepted",
                "created_at",
                "updated_at",
            ),
        ).use { out ->
            friends.values.forEach { doc ->
                val id = ids.next()
                out.add(
                    id,
                    doc.id(),
                    context.userIds.getValue(doc.oid("fromUserId")!!),
                    context.userIds.getValue(doc.oid("toUserId")!!),
                    doc.str("fromUserDisplayName"),
                    doc.str("toUserDisplayName"),
                    doc.bool("isAccepted"),
                    doc.instant("createdAt").orNow().toSqlTimestamp(),
                    doc.instant("updatedAt").orNow().toSqlTimestamp(),
                )
            }
        }
        log.info("친구 이관: {}건", friends.size)
    }

    private fun migrateDiarySubmissions() {
        val ids = IdSequence()
        val dctIds = IdSequence()
        val answerIds = IdSequence()
        writer(
            "diary_submission",
            listOf(
                "id",
                "idv1",
                "user_id",
                "year",
                "semester",
                "lecture_id",
                "course_title",
                "comment",
                "class_date",
                "created_at",
                "updated_at",
            ),
        ).use { out ->
            writer(
                "diary_submission_daily_class_type",
                listOf("id", "submission_id", "daily_class_type_id", "created_at", "updated_at"),
                parent = out,
            ).use { dctOut ->
                writer(
                    "diary_submission_answer",
                    listOf("id", "submission_id", "question_id", "answer_index", "created_at", "updated_at"),
                    parent = out,
                ).use { answerOut ->
                    mongo.each("diarySubmission") { doc ->
                        val userId = context.userIds[doc.oid("userId")]
                        if (userId == null) {
                            context.resolved(MigrationSupport.ResolutionReasons.DIARY_USER_MISSING)
                            return@each
                        }
                        val createdAt = doc.instant("createdAt").orNow().toSqlTimestamp()
                        val submissionId = ids.next()
                        out.add(
                            submissionId,
                            doc.id(),
                            userId,
                            doc.requireInt("year"),
                            doc.requireInt("semester"),
                            doc.oid("lectureId")?.let(context.lectureIds::get),
                            doc.requireStr("courseTitle"),
                            doc.str("comment"),
                            // 구 서버는 LocalDate 를 서버 시간대 자정의 Date 로 저장한다. UTC~KST 어느 쪽 자정이든 KST 로 보면 같은 날이다.
                            doc.instant("classDate")?.atZone(KST)?.toLocalDate(),
                            createdAt,
                            createdAt,
                        )
                        doc.oids("dailyClassTypeIds").forEach { typeId ->
                            dctOut.add(dctIds.next(), submissionId, context.diaryClassTypeIds.getValue(typeId), createdAt, createdAt)
                        }
                        doc.docs("questionAnswers").forEach { answer ->
                            val questionId = context.diaryQuestionIds.getValue(answer.requireStr("questionId"))
                            answerOut.add(
                                answerIds.next(),
                                submissionId,
                                questionId,
                                answer.requireInt("answerIndex"),
                                createdAt,
                                createdAt,
                            )
                        }
                    }
                }
            }
        }
        log.info("강의 일기장 기록 이관: {}건", ids.peek() - 1)
    }

    companion object {
        private val KST: ZoneId = ZoneId.of("Asia/Seoul")
        private val FRIEND_PRIORITY =
            compareBy<Document> { it.bool("isAccepted") }
                .thenBy(nullsFirst()) { it.instant("updatedAt") }
                .thenBy(nullsFirst()) { it.instant("createdAt") }
                .thenBy { ObjectId(it.id()) }
    }
}
