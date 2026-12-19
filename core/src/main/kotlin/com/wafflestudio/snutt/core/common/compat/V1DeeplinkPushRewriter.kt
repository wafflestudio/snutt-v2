package com.wafflestudio.snutt.core.common.compat

import com.wafflestudio.snutt.core.common.client.OsType
import com.wafflestudio.snutt.core.common.client.compareAppVersions
import com.wafflestudio.snutt.core.common.push.DevicePush
import com.wafflestudio.snutt.core.common.push.DevicePushRewriter
import com.wafflestudio.snutt.core.domain.device.repository.PushTarget
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Component

// 숫자 딥링크를 처리하는 앱 버전 미만의 기기에는 url_scheme의 v2 id를 ObjectId로 바꿔 보낸다.
// batch도 푸시를 보내므로 v1compat 모듈이 아닌 core의 compat 패키지에 두고, v1compat과 함께 제거한다.
@Component
class V1DeeplinkPushRewriter(
    private val jdbc: NamedParameterJdbcTemplate,
    // 예: "android:4.0.0,ios:4.0.0". 설정이 없는 플랫폼은 모든 버전에 ObjectId 링크를 보낸다.
    @Value("\${snutt.push.numeric-deeplink-min-versions:}") minVersions: String,
) : DevicePushRewriter {
    private val minVersions: Map<OsType, String> =
        minVersions
            .split(",")
            .filter { it.isNotBlank() }
            .associate { entry ->
                val (platform, version) = entry.split(":", limit = 2)
                OsType.fromValue(platform.trim()) to version.trim()
            }

    override fun rewrite(pushes: List<DevicePush>): List<DevicePush> {
        val legacy = pushes.filter(::needsV1Deeplink)
        if (legacy.isEmpty()) return pushes
        val ids = V1Deeplinks.idsOf(legacy.map { it.message.urlScheme })
        val timetableIdV1s = idV1s("timetable", ids.timetableIds)
        val lectureIdV1s = idV1s("lecture", ids.lectureIds)
        return pushes.map { push ->
            if (!needsV1Deeplink(push)) return@map push
            push.copy(message = push.message.copy(urlScheme = V1Deeplinks.toV1(push.message.urlScheme, timetableIdV1s, lectureIdV1s)))
        }
    }

    private fun needsV1Deeplink(push: DevicePush): Boolean = push.message.urlScheme != null && !supportsNumericDeeplink(push.target)

    fun supportsNumericDeeplink(target: PushTarget): Boolean {
        val minVersion = OsType.from(target.osType)?.let(minVersions::get) ?: return false
        val appVersion = target.appVersion ?: return false
        return compareAppVersions(appVersion, minVersion) >= 0
    }

    private fun idV1s(
        table: String,
        ids: Set<Long>,
    ): Map<Long, String> =
        ids
            .chunked(1000)
            .flatMap { chunk ->
                jdbc.query("SELECT id, idv1 FROM `$table` WHERE id IN (:ids)", mapOf("ids" to chunk)) { rs, _ ->
                    rs.getLong("id") to rs.getString("idv1")
                }
            }.toMap()
}
