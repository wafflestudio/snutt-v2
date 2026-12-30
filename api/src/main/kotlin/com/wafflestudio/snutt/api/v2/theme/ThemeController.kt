package com.wafflestudio.snutt.api.v2.theme

import com.wafflestudio.snutt.api.auth.CurrentUserId
import com.wafflestudio.snutt.core.common.pagination.CursorPage
import com.wafflestudio.snutt.core.domain.theme.dto.ThemePublicationDisplay
import com.wafflestudio.snutt.core.domain.theme.dto.TimetableThemeDisplay
import com.wafflestudio.snutt.core.domain.theme.model.ColorSet
import com.wafflestudio.snutt.core.domain.theme.model.ThemeKind
import com.wafflestudio.snutt.core.domain.theme.service.TimetableThemeService
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class ThemeResponse(
    val id: Long,
    val name: String,
    val colors: List<ColorSet>,
    val kind: ThemeKind,
    val builtinCode: String?,
    @field:Schema(description = "DOWNLOADED 테마의 원본 게시물 id. CUSTOM 테마의 게시 여부는 publication을 본다")
    val publicationId: Long?,
    val isDefault: Boolean,
    @field:Schema(description = "CUSTOM 테마를 현재 게시 중이면 그 게시물. 게시 취소는 이 게시물 id로 한다")
    val publication: ThemePublicationResponse?,
)

data class ThemePublicationResponse(
    val id: Long,
    val name: String,
    val colors: List<ColorSet>,
    val authorId: Long?,
    val authorNickname: String?,
    val authorAnonymous: Boolean,
    val listed: Boolean,
    val downloadCount: Long,
    @field:Schema(description = "현재 사용자가 게시한 게시물인지. 익명 게시물은 authorId가 null이므로 이 값으로 판단한다")
    val isMine: Boolean,
)

data class ThemeAddRequest(
    @field:NotBlank val name: String,
    val colors: List<ColorSet>,
)

data class ThemeModifyRequest(
    val name: String? = null,
    val colors: List<ColorSet>? = null,
)

data class ThemePublishRequest(
    @field:NotBlank val name: String,
    val authorAnonymous: Boolean,
)

private fun TimetableThemeDisplay.toResponse() =
    ThemeResponse(id, name, colors, kind, builtinCode, publicationId, isDefault, publication?.toResponse())

private fun ThemePublicationDisplay.toResponse() =
    ThemePublicationResponse(
        id,
        name,
        colors,
        authorId.takeUnless { authorAnonymous },
        authorNickname,
        authorAnonymous,
        listed,
        downloadCount,
        isMine,
    )

@RestController
@RequestMapping("/v2/themes")
class ThemeController(
    private val timetableThemeService: TimetableThemeService,
) {
    @GetMapping("")
    fun getThemes(
        @CurrentUserId userId: Long,
    ): List<ThemeResponse> = themes(userId)

    @GetMapping("/{themeId}")
    fun getTheme(
        @CurrentUserId userId: Long,
        @PathVariable themeId: Long,
    ): ThemeResponse = timetableThemeService.getTheme(userId, themeId).toResponse()

    @PostMapping("")
    fun addTheme(
        @CurrentUserId userId: Long,
        @Valid @RequestBody body: ThemeAddRequest,
    ): List<ThemeResponse> {
        timetableThemeService.addTheme(userId, body.name, body.colors)
        return themes(userId)
    }

    @PatchMapping("/{themeId}")
    fun modifyTheme(
        @CurrentUserId userId: Long,
        @PathVariable themeId: Long,
        @RequestBody body: ThemeModifyRequest,
    ): List<ThemeResponse> {
        timetableThemeService.modifyTheme(userId, themeId, body.name, body.colors)
        return themes(userId)
    }

    @DeleteMapping("/{themeId}")
    fun deleteTheme(
        @CurrentUserId userId: Long,
        @PathVariable themeId: Long,
    ): List<ThemeResponse> {
        timetableThemeService.deleteTheme(userId, themeId)
        return themes(userId)
    }

    @PostMapping("/{themeId}/copy")
    fun copyTheme(
        @CurrentUserId userId: Long,
        @PathVariable themeId: Long,
    ): List<ThemeResponse> {
        timetableThemeService.copyTheme(userId, themeId)
        return themes(userId)
    }

    @PostMapping("/{themeId}/default")
    fun setDefault(
        @CurrentUserId userId: Long,
        @PathVariable themeId: Long,
    ): List<ThemeResponse> {
        timetableThemeService.setDefault(userId, themeId)
        return themes(userId)
    }

    @DeleteMapping("/{themeId}/default")
    fun unsetDefault(
        @CurrentUserId userId: Long,
        @PathVariable themeId: Long,
    ): List<ThemeResponse> {
        timetableThemeService.unsetDefault(userId, themeId)
        return themes(userId)
    }

    @PostMapping("/{themeId}/publish")
    fun publishTheme(
        @CurrentUserId userId: Long,
        @PathVariable themeId: Long,
        @Valid @RequestBody body: ThemePublishRequest,
    ): ThemePublicationResponse = timetableThemeService.publishTheme(userId, themeId, body.name, body.authorAnonymous).toResponse()

    private fun themes(userId: Long): List<ThemeResponse> = timetableThemeService.getThemes(userId).map { it.toResponse() }
}

@RestController
@RequestMapping("/v2/theme-publications")
class ThemePublicationController(
    private val timetableThemeService: TimetableThemeService,
) {
    @GetMapping("")
    fun getPublications(
        @CurrentUserId userId: Long,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(defaultValue = "20") limit: Int,
        @RequestParam(required = false) query: String?,
    ): CursorPage<ThemePublicationResponse> = timetableThemeService.getPublications(userId, cursor, limit, query).map { it.toResponse() }

    @GetMapping("/friends")
    fun getFriendsPublications(
        @CurrentUserId userId: Long,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(defaultValue = "20") limit: Int,
    ): CursorPage<ThemePublicationResponse> = timetableThemeService.getFriendsPublications(userId, cursor, limit).map { it.toResponse() }

    @GetMapping("/me")
    fun getMyPublications(
        @CurrentUserId userId: Long,
    ): List<ThemePublicationResponse> = timetableThemeService.getMyPublications(userId).map { it.toResponse() }

    @GetMapping("/{publicationId}")
    fun getPublication(
        @CurrentUserId userId: Long,
        @PathVariable publicationId: Long,
    ): ThemePublicationResponse = timetableThemeService.getPublication(userId, publicationId).toResponse()

    @PostMapping("/{publicationId}/download")
    fun downloadTheme(
        @CurrentUserId userId: Long,
        @PathVariable publicationId: Long,
    ): List<ThemeResponse> {
        timetableThemeService.downloadTheme(userId, publicationId)
        return timetableThemeService.getThemes(userId).map { it.toResponse() }
    }

    @DeleteMapping("/{publicationId}")
    fun unpublishTheme(
        @CurrentUserId userId: Long,
        @PathVariable publicationId: Long,
    ) = timetableThemeService.unpublishTheme(userId, publicationId)
}
