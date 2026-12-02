package com.wafflestudio.snutt.core.common.push

import com.wafflestudio.snutt.core.domain.device.repository.PushTarget

data class DevicePush(
    val target: PushTarget,
    val message: PushMessage,
)

// 기기별 메시지를 보내기 전에 기기의 앱 버전에 맞게 고치는 훅. 구현이 없으면 메시지를 그대로 보낸다.
fun interface DevicePushRewriter {
    fun rewrite(pushes: List<DevicePush>): List<DevicePush>
}
