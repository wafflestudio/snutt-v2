package com.wafflestudio.snutt.core.common.util

/** user.email·user_social_auth.email에 저장하거나 그 값으로 찾을 때 쓰는 형태. 대소문자를 무시하려고 소문자로 맞춘다. */
fun normalizeEmail(email: String): String = email.trim().lowercase()
