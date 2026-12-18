package com.wafflestudio.snutt.core.domain.auth

import com.wafflestudio.snutt.core.common.client.LocalizedMessage
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.domain.user.model.User

enum class AuthProvider(
    val value: String,
    val korName: String,
    val engName: String,
) {
    LOCAL("local", "아이디/비밀번호", "ID/password"),
    FACEBOOK("facebook", "페이스북", "Facebook"),
    APPLE("apple", "애플", "Apple"),
    GOOGLE("google", "구글", "Google"),
    KAKAO("kakao", "카카오", "Kakao"),
    ;

    companion object {
        private val mapping = entries.associateBy { e -> e.value }

        fun from(value: String): AuthProvider? = mapping[value]
    }
}

fun authProvidersOf(
    user: User,
    socialProviders: Collection<AuthProvider>,
): List<AuthProvider> =
    buildList {
        if (user.localId != null) add(AuthProvider.LOCAL)
        addAll(socialProviders.distinct().sortedBy { it.ordinal })
    }

private val DUPLICATE_EMAIL_PROVIDER_ORDER =
    listOf(AuthProvider.FACEBOOK, AuthProvider.GOOGLE, AuthProvider.KAKAO, AuthProvider.APPLE)

/** 이메일을 이미 쓰는 계정의 로그인 수단을 안내하는 DUPLICATE_EMAIL 예외. */
fun duplicateEmailException(existingProviders: List<AuthProvider>): SnuttException {
    // 구 서버(getAttachedAuthProviders)와 같은 나열 순서로 안내한다.
    val social = DUPLICATE_EMAIL_PROVIDER_ORDER.filter { it in existingProviders }
    val message =
        if (social.isNotEmpty()) {
            LocalizedMessage(
                ko = "이미 ${social.joinToString(", ") { it.korName }}과(와) 연동된 계정이 있습니다.",
                en = "This email is already used by an account linked with ${social.joinToString(", ") { it.engName }}.",
            )
        } else {
            LocalizedMessage(
                ko = "이미 가입된 이메일입니다. 아이디 찾기를 이용해주세요.",
                en = "This email is already registered. Please use Find ID.",
            )
        }
    return SnuttException(ErrorType.DUPLICATE_EMAIL, message)
}
