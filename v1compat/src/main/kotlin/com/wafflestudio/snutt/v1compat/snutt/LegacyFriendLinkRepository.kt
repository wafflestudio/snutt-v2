package com.wafflestudio.snutt.v1compat.snutt

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.v1compat.id.V1IdRepository
import com.wafflestudio.snutt.v1compat.id.V1IdTable
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Repository

// 기존 서버는 초대 링크를 Redis `friend-link:<key>` → 보낸 사람 ObjectId 로 저장했다.
@Repository
class LegacyFriendLinkRepository(
    private val redisTemplate: StringRedisTemplate,
    private val v1Ids: V1IdRepository,
) {
    fun senderId(key: String): Long {
        val senderIdV1 =
            redisTemplate.opsForValue().get(KEY_PREFIX + key) ?: throw SnuttException(ErrorType.FRIEND_LINK_NOT_FOUND)
        return v1Ids.id(V1IdTable.USER, senderIdV1)
    }

    companion object {
        const val KEY_PREFIX = "friend-link:"
    }
}
