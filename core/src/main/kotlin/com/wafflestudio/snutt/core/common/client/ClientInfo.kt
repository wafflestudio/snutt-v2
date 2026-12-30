package com.wafflestudio.snutt.core.common.client

data class ClientInfo(
    val osType: OsType,
    val osVersion: String? = null,
    val appType: String? = null,
    val appVersion: String? = null,
    val deviceId: String? = null,
    val deviceModel: String? = null,
    val language: Language = Language.KO,
)

fun clientInfoOf(
    header: (String) -> String?,
    osType: OsType,
): ClientInfo =
    ClientInfo(
        osType = osType,
        osVersion = header("x-os-version"),
        appType = header("x-app-type"),
        appVersion = header("x-app-version"),
        deviceId = header("x-device-id"),
        deviceModel = header("x-device-model"),
        language = languageOf(header),
    )
