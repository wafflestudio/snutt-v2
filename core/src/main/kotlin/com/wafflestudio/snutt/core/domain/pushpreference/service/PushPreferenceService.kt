package com.wafflestudio.snutt.core.domain.pushpreference.service

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreference
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.domain.pushpreference.repository.PushPreferenceRepository
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class PushPreferenceDto(
    val pushPreferences: List<PushPreferenceItem>,
)

data class PushPreferenceItem(
    val type: PushPreferenceType,
    val isEnabled: Boolean,
)

@Service
class PushPreferenceService(
    private val pushPreferenceRepository: PushPreferenceRepository,
    private val userRepository: UserRepository,
) {
    fun getPushPreferences(userId: Long): PushPreferenceDto =
        PushPreferenceDto(pushPreferenceRepository.findAllByUserId(userId).map { PushPreferenceItem(it.type, it.isEnabled) })

    @Transactional
    fun savePushPreferences(
        userId: Long,
        dto: PushPreferenceDto,
    ) {
        val requested = dto.pushPreferences.associate { it.type to it.isEnabled }
        val user = userRepository.findForUpdateByIdAndActiveTrue(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        val existing = pushPreferenceRepository.findAllByUserId(userId).associateBy { it.type }
        pushPreferenceRepository.deleteAll(existing.values.filter { it.type !in requested })
        requested.forEach { (type, isEnabled) ->
            val preference = existing[type] ?: PushPreference(user = user, type = type)
            preference.isEnabled = isEnabled
            pushPreferenceRepository.save(preference)
        }
    }
}
