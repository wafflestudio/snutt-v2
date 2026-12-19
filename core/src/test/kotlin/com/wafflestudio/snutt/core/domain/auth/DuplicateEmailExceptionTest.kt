package com.wafflestudio.snutt.core.domain.auth

import com.wafflestudio.snutt.core.common.client.Language
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DuplicateEmailExceptionTest {
    @Test
    fun socialProvidersAreListedInLegacyServerOrder() {
        val e =
            duplicateEmailException(
                listOf(AuthProvider.LOCAL, AuthProvider.APPLE, AuthProvider.KAKAO, AuthProvider.GOOGLE, AuthProvider.FACEBOOK),
            )

        val names = listOf(AuthProvider.FACEBOOK, AuthProvider.GOOGLE, AuthProvider.KAKAO, AuthProvider.APPLE)
        assertThat(e.displayMessage(Language.KO))
            .isEqualTo("이미 ${names.joinToString(", ") { it.korName }}과(와) 연동된 계정이 있습니다.")
    }

    @Test
    fun localOnlyAccountGetsFindIdGuidance() {
        val e = duplicateEmailException(listOf(AuthProvider.LOCAL))

        assertThat(e.displayMessage(Language.KO)).isEqualTo("이미 가입된 이메일입니다. 아이디 찾기를 이용해주세요.")
    }
}
