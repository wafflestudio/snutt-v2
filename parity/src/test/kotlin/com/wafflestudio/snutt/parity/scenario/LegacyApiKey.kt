package com.wafflestudio.snutt.parity.scenario

import com.wafflestudio.snutt.parity.env.ParityContainers
import io.jsonwebtoken.Jwts
import javax.crypto.spec.SecretKeySpec

/** v1 `ApiKeyWebFilter`와 v2 `LegacyApiKeyVerifier`가 함께 받는 구 앱 API key(JWT HS256, string + key_version). */
fun legacyApiKey(
    platform: String,
    keyVersion: String = "0",
): String =
    Jwts
        .builder()
        .claim("string", platform)
        .claim("key_version", keyVersion)
        .signWith(SecretKeySpec(ParityContainers.LEGACY_SECRET_KEY.toByteArray(), "HmacSHA256"), Jwts.SIG.HS256)
        .compact()
