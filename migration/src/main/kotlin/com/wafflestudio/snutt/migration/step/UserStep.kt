package com.wafflestudio.snutt.migration.step

import com.wafflestudio.snutt.core.common.util.normalizeEmail
import com.wafflestudio.snutt.core.domain.auth.AuthProvider
import com.wafflestudio.snutt.migration.IdSequence
import com.wafflestudio.snutt.migration.MigrationContext
import com.wafflestudio.snutt.migration.MigrationStep
import com.wafflestudio.snutt.migration.MigrationSupport
import com.wafflestudio.snutt.migration.MongoSource
import com.wafflestudio.snutt.migration.bool
import com.wafflestudio.snutt.migration.doc
import com.wafflestudio.snutt.migration.id
import com.wafflestudio.snutt.migration.instant
import com.wafflestudio.snutt.migration.long
import com.wafflestudio.snutt.migration.orNow
import com.wafflestudio.snutt.migration.requireStr
import com.wafflestudio.snutt.migration.str
import com.wafflestudio.snutt.migration.toSqlTimestamp
import org.bson.Document
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class UserStep(
    jdbc: JdbcTemplate,
    context: MigrationContext,
    private val mongo: MongoSource,
) : MigrationStep(jdbc, context) {
    override val tables = listOf("refresh_token", "user_social_auth", "user")

    private data class SocialCredential(
        val provider: AuthProvider,
        val sub: String,
        val email: String?,
        val displayName: String?,
        val transferSub: String?,
    )

    override fun run() {
        val localIdOwner = HashMap<String, String>()
        val emailOwner = HashMap<String, String>()
        val socialOwner = HashMap<String, String>()
        resolveLoginOwners(localIdOwner, emailOwner, socialOwner)

        val ids = IdSequence()
        val socialIds = IdSequence()
        writer("user", COLUMNS).use { out ->
            writer("user_social_auth", SOCIAL_COLUMNS, parent = out).use { socialOut ->
                mongo.each("users") { doc ->
                    val externalId = doc.id()
                    val credential = doc.doc("credential") ?: Document()
                    val active = doc.bool("active")
                    val id = ids.next()
                    context.userIds[externalId] = id
                    if (!active) context.inactiveUserIds += id
                    legacyTokenHash(doc)?.let { context.legacyTokenOwners.getOrPut(it) { mutableListOf() } += externalId }

                    var localId = credential.str("localId")
                    var localPw = credential.str("localPw")
                    if (active && localId != null && localIdOwner[localId] != externalId) {
                        localId = null
                        localPw = null
                        context.resolved(MigrationSupport.ResolutionReasons.LOCAL_ID_DUPLICATE)
                    }

                    // v2는 이메일을 소문자로 정규화해 저장·조회한다. 대소문자만 다른 인증 이메일은 resolveLoginOwners에서 한 계정만 인증을 남긴다.
                    val email = doc.str("email")?.let(::normalizeEmail)
                    var isEmailVerified = doc.bool("isEmailVerified")
                    if (active && isEmailVerified && email != null && emailOwner[email] != externalId) {
                        isEmailVerified = false
                        context.resolved(MigrationSupport.ResolutionReasons.VERIFIED_EMAIL_DUPLICATE)
                    }

                    val registeredAt = doc.instant("regDate").orNow()
                    val nickname = doc.requireStr("nickname")
                    out.add(
                        id,
                        externalId,
                        email,
                        isEmailVerified,
                        nickname.substringBeforeLast(TAG_DELIMITER),
                        nickname.substringAfterLast(TAG_DELIMITER),
                        localId,
                        localPw,
                        active,
                        doc.bool("isAdmin"),
                        lastLoginAt(doc, registeredAt).toSqlTimestamp(),
                        doc.instant("notificationCheckedAt").orNow().toSqlTimestamp(),
                        registeredAt.toSqlTimestamp(),
                        registeredAt.toSqlTimestamp(),
                    )

                    socialCredentials(credential).forEach { social ->
                        if (active && socialOwner[social.subKey] == externalId) {
                            val now = Instant.now().toSqlTimestamp()
                            socialOut.add(
                                socialIds.next(),
                                id,
                                social.provider.name,
                                social.sub,
                                social.email,
                                social.displayName,
                                social.transferSub,
                                now,
                                now,
                            )
                        } else if (active) {
                            context.resolved(MigrationSupport.ResolutionReasons.SOCIAL_AUTH_DUPLICATE)
                        }
                    }
                }
            }
        }
        log.info("사용자 이관: {}건 (소셜 로그인 {}건)", context.userIds.size, socialIds.peek() - 1)
    }

    private val SocialCredential.subKey: String get() = "$provider|$sub"

    private fun socialCredentials(credential: Document): List<SocialCredential> =
        buildList {
            credential.str("fbId")?.let {
                add(SocialCredential(AuthProvider.FACEBOOK, it, null, credential.str("fbName"), null))
            }
            credential.str("appleSub")?.let {
                add(
                    SocialCredential(
                        AuthProvider.APPLE,
                        it,
                        credential.str("appleEmail")?.let(::normalizeEmail),
                        null,
                        credential.str("appleTransferSub"),
                    ),
                )
            }
            credential.str("googleSub")?.let {
                add(SocialCredential(AuthProvider.GOOGLE, it, credential.str("googleEmail")?.let(::normalizeEmail), null, null))
            }
            credential.str("kakaoSub")?.let {
                add(SocialCredential(AuthProvider.KAKAO, it, credential.str("kakaoEmail")?.let(::normalizeEmail), null, null))
            }
        }

    private fun resolveLoginOwners(
        localIdOwner: HashMap<String, String>,
        emailOwner: HashMap<String, String>,
        socialOwner: HashMap<String, String>,
    ) {
        val localIdLastLogin = HashMap<String, Long>()
        val emailLastLogin = HashMap<String, Long>()
        val socialLastLogin = HashMap<String, Long>()
        mongo.each("users") { doc ->
            if (!doc.bool("active")) return@each
            val externalId = doc.id()
            val lastLogin = doc.long("lastLoginTimestamp") ?: 0L
            doc.doc("credential")?.str("localId")?.let { localId ->
                if (lastLogin >= (localIdLastLogin[localId] ?: -1L)) {
                    localIdLastLogin[localId] = lastLogin
                    localIdOwner[localId] = externalId
                }
            }
            if (doc.bool("isEmailVerified")) {
                doc.str("email")?.let(::normalizeEmail)?.let { email ->
                    if (lastLogin >= (emailLastLogin[email] ?: -1L)) {
                        emailLastLogin[email] = lastLogin
                        emailOwner[email] = externalId
                    }
                }
            }
            doc.doc("credential")?.let { credential ->
                socialCredentials(credential).forEach { social ->
                    if (lastLogin >= (socialLastLogin[social.subKey] ?: -1L)) {
                        socialLastLogin[social.subKey] = lastLogin
                        socialOwner[social.subKey] = externalId
                    }
                }
            }
        }
    }

    private fun lastLoginAt(
        doc: Document,
        fallback: Instant,
    ): Instant = doc.long("lastLoginTimestamp")?.let(Instant::ofEpochMilli) ?: fallback

    companion object {
        private const val TAG_DELIMITER = "#"
        private val SOCIAL_COLUMNS =
            listOf("id", "user_id", "provider", "sub", "email", "display_name", "transfer_sub", "created_at", "updated_at")
        val SOCIAL_KEYS = listOf("fbId", "appleSub", "googleSub", "kakaoSub")
        private val CREDENTIAL_KEYS = listOf("localId") + SOCIAL_KEYS
        private val COLUMNS =
            listOf(
                "id",
                "idv1",
                "email",
                "is_email_verified",
                "nickname",
                "nickname_tag",
                "local_id",
                "local_pw",
                "active",
                "is_admin",
                "last_login_at",
                "notification_checked_at",
                "created_at",
                "updated_at",
            )

        fun legacyTokenHash(doc: Document): String? {
            if (!doc.bool("active")) return null
            val credential = doc.doc("credential") ?: return null
            if (CREDENTIAL_KEYS.none { credential.str(it) != null }) return null
            return doc.str("credentialHash")?.takeIf { it.isNotBlank() }
        }
    }
}
