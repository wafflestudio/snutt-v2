package com.wafflestudio.snutt.core.domain.theme.dto

import com.wafflestudio.snutt.core.domain.theme.model.ColorSet
import com.wafflestudio.snutt.core.domain.theme.model.ThemeKind
import java.time.Instant

data class TimetableThemeDisplay(
    val id: Long,
    val idV1: String,
    val userId: Long?,
    val name: String,
    val colors: List<ColorSet>,
    val kind: ThemeKind,
    val builtinCode: String?,
    val publicationId: Long?,
    val isDefault: Boolean,
    val updatedAt: Instant?,
)

data class ThemePublicationDisplay(
    val id: Long,
    val authorId: Long?,
    val name: String,
    val colors: List<ColorSet>,
    val authorAnonymous: Boolean,
    val authorNickname: String?,
    val listed: Boolean,
    val downloadCount: Long,
)
