package com.wafflestudio.snutt.core.domain.theme.service

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.error.conflictAs
import com.wafflestudio.snutt.core.common.pagination.CursorCodec
import com.wafflestudio.snutt.core.common.pagination.CursorPage
import com.wafflestudio.snutt.core.common.pagination.validateLimit
import com.wafflestudio.snutt.core.common.util.CopyTitle
import com.wafflestudio.snutt.core.domain.friend.repository.FriendRepository
import com.wafflestudio.snutt.core.domain.theme.dto.ThemePublicationDisplay
import com.wafflestudio.snutt.core.domain.theme.dto.TimetableThemeDisplay
import com.wafflestudio.snutt.core.domain.theme.model.ColorSet
import com.wafflestudio.snutt.core.domain.theme.model.PublishedTheme
import com.wafflestudio.snutt.core.domain.theme.model.ThemeKind
import com.wafflestudio.snutt.core.domain.theme.model.TimetableTheme
import com.wafflestudio.snutt.core.domain.theme.model.UserPreference
import com.wafflestudio.snutt.core.domain.theme.repository.PublishedThemeRepository
import com.wafflestudio.snutt.core.domain.theme.repository.TimetableThemeRepository
import com.wafflestudio.snutt.core.domain.theme.repository.UserPreferenceRepository
import com.wafflestudio.snutt.core.domain.timetable.model.TimetableLecture
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableLectureRepository
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableRepository
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.springframework.data.domain.Limit
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class PublishedThemeCursor(
    val downloadCount: Long,
    val publicationId: Long,
)

@Service
class TimetableThemeService(
    private val timetableThemeRepository: TimetableThemeRepository,
    private val publishedThemeRepository: PublishedThemeRepository,
    private val userPreferenceRepository: UserPreferenceRepository,
    private val timetableRepository: TimetableRepository,
    private val timetableLectureRepository: TimetableLectureRepository,
    private val userRepository: UserRepository,
    private val friendRepository: FriendRepository,
    private val cursorCodec: CursorCodec,
) {
    fun getThemes(userId: Long): List<TimetableThemeDisplay> {
        val defaultId = getDefaultThemeId(userId)
        val themes =
            (
                timetableThemeRepository.findByUserIdOrderById(userId) +
                    timetableThemeRepository.findByBuiltinCodeIsNotNullOrderById()
            ).sortedBy { it.id }
        return displays(themes, defaultId, viewerId = userId).values.toList()
    }

    fun getTheme(
        userId: Long,
        themeId: Long,
    ): TimetableThemeDisplay =
        displays(listOf(findThemeAvailableToUser(userId, themeId)), getDefaultThemeId(userId), viewerId = userId).getValue(themeId)

    fun getThemesByIds(themeIds: Collection<Long>): Map<Long, TimetableThemeDisplay> =
        displays(timetableThemeRepository.findAllById(themeIds.distinct()))

    @Transactional
    fun addTheme(
        userId: Long,
        name: String,
        colors: List<ColorSet>,
    ): TimetableThemeDisplay {
        validateName(name)
        validatePalette(colors)
        val theme = timetableThemeRepository.save(TimetableTheme(userId, name = name, colors = colors.toList()))
        return displays(listOf(theme)).getValue(theme.id!!)
    }

    @Transactional
    fun modifyTheme(
        userId: Long,
        themeId: Long,
        name: String?,
        colors: List<ColorSet>?,
    ): TimetableThemeDisplay {
        val theme = editableTheme(userId, themeId)
        name?.let {
            validateName(it)
            theme.name = it
        }
        colors?.let { palette ->
            validatePalette(palette)
            val timetableIds = timetableRepository.findForUpdateByUserIdAndThemeId(userId, themeId).map { it.id!! }
            timetableLectureRepository.findForUpdateByTimetableIdIn(timetableIds).forEach { lecture ->
                lecture.legacyPaletteSlot(theme.colors)?.let { slot ->
                    lecture.customColor = palette[slot % palette.size]
                }
                lecture.paletteIndex %= palette.size
                lecture.legacyColorIndex = lecture.legacyColorIndex?.let { (it - 1) % palette.size + 1 }
            }
            theme.colors = palette.toList()
        }
        return displays(listOf(theme), getDefaultThemeId(userId), viewerId = userId).getValue(themeId)
    }

    private fun TimetableLecture.legacyPaletteSlot(palette: List<ColorSet>): Int? {
        val color = customColor ?: return null
        val index = legacyColorIndex ?: return null

        fun matches(candidate: ColorSet): Boolean =
            color.backgroundColor.equals(candidate.backgroundColor, ignoreCase = true) &&
                color.foregroundColor.equals(candidate.foregroundColor, ignoreCase = true)

        if (index == paletteIndex + 1 && palette.getOrNull(paletteIndex)?.let(::matches) == true) return paletteIndex
        return palette.indexOfLast(::matches).takeIf { it >= 0 }
    }

    @Transactional
    fun copyTheme(
        userId: Long,
        themeId: Long,
    ): TimetableThemeDisplay {
        val source = getTheme(userId, themeId)
        return addTheme(userId, CopyTitle.next(source.name, getThemes(userId).map { it.name }), source.colors)
    }

    @Transactional
    fun deleteTheme(
        userId: Long,
        themeId: Long,
    ) {
        val theme =
            timetableThemeRepository.findByIdAndUserId(themeId, userId)
                ?: throw SnuttException(ErrorType.THEME_NOT_FOUND)
        val fallback = builtinTheme("snutt")
        val fallbackId = fallback.id!!
        userPreferenceRepository.findByUserId(userId)?.let { preference ->
            if (preference.defaultThemeId == themeId) {
                preference.defaultThemeId = fallbackId
                userPreferenceRepository.saveAndFlush(preference)
            }
        }
        val timetables = timetableRepository.findForUpdateByUserIdAndThemeId(userId, themeId)
        timetables.forEach { it.themeId = fallbackId }
        val paletteSize = fallback.colors.size
        timetableLectureRepository.findForUpdateByTimetableIdIn(timetables.map { it.id!! }).forEach { lecture ->
            lecture.legacyPaletteSlot(theme.colors)?.let { slot ->
                lecture.paletteIndex = slot
                lecture.customColor = null
            }
            lecture.legacyColorIndex = null
            lecture.paletteIndex %= paletteSize
        }
        timetableRepository.flush()
        timetableThemeRepository.delete(theme)
    }

    @Transactional
    fun setDefault(
        userId: Long,
        themeId: Long,
    ): TimetableThemeDisplay {
        val theme = findThemeAvailableToUser(userId, themeId)
        userPreferenceRepository.save(UserPreference(userId, themeId))
        return displays(listOf(theme), themeId, viewerId = userId).getValue(themeId)
    }

    @Transactional
    fun unsetDefault(
        userId: Long,
        themeId: Long,
    ): TimetableThemeDisplay {
        if (getDefaultThemeId(userId) != themeId) throw SnuttException(ErrorType.NOT_DEFAULT_THEME)
        val fallback = builtinTheme("snutt")
        val fallbackId = fallback.id!!
        userPreferenceRepository.save(UserPreference(userId, fallbackId))
        return displays(listOf(fallback), fallbackId).getValue(fallbackId)
    }

    fun getDefaultThemeId(userId: Long): Long = userPreferenceRepository.findByUserId(userId)?.defaultThemeId ?: builtinThemeId("snutt")

    fun builtinThemeId(code: String): Long = builtinTheme(code).id!!

    private fun builtinTheme(code: String): TimetableTheme =
        timetableThemeRepository.findByBuiltinCode(code) ?: throw SnuttException(ErrorType.THEME_NOT_FOUND)

    private fun findThemeAvailableToUser(
        userId: Long,
        themeId: Long,
    ): TimetableTheme =
        (timetableThemeRepository.findByIdOrNull(themeId) ?: throw SnuttException(ErrorType.THEME_NOT_FOUND)).also {
            if (it.kind != ThemeKind.BUILTIN && it.userId != userId) throw SnuttException(ErrorType.THEME_NOT_FOUND)
        }

    @Transactional
    fun publishTheme(
        userId: Long,
        themeId: Long,
        name: String,
        authorAnonymous: Boolean,
    ): ThemePublicationDisplay {
        val source = editableTheme(userId, themeId)
        validateName(name)
        publishedThemeRepository
            .findByAuthorIdAndSourceThemeIdInAndListedTrue(userId, listOf(themeId))
            .forEach { it.listed = false }
        val publication =
            publishedThemeRepository.save(
                PublishedTheme(userId, themeId, name, source.colors.toList(), authorAnonymous),
            )
        return publicationDisplays(listOf(publication), userId).single()
    }

    @Transactional
    fun downloadTheme(
        userId: Long,
        publicationId: Long,
    ): TimetableThemeDisplay {
        val publication =
            publishedThemeRepository
                .findByIdOrNull(publicationId)
                ?.takeIf { it.listed } ?: throw SnuttException(ErrorType.NOT_PUBLISHED_THEME)
        if (publication.authorId == userId) throw SnuttException(ErrorType.CANNOT_DOWNLOAD_OWN_THEME)
        val theme =
            conflictAs(ErrorType.ALREADY_DOWNLOADED_THEME) {
                timetableThemeRepository.saveAndFlush(
                    TimetableTheme(userId, name = publication.name, colors = publication.colors, publicationId = publicationId),
                )
            }
        publishedThemeRepository.incrementDownloadCount(publication.id!!)
        return displays(listOf(theme)).getValue(theme.id!!)
    }

    @Transactional
    fun unpublishTheme(
        userId: Long,
        publicationId: Long,
    ) {
        val publication =
            publishedThemeRepository.findByIdOrNull(publicationId)
                ?: throw SnuttException(ErrorType.NOT_PUBLISHED_THEME)
        if (publication.authorId != userId) throw SnuttException(ErrorType.THEME_NOT_FOUND)
        publication.listed = false
    }

    fun getPublication(
        userId: Long,
        publicationId: Long,
    ): ThemePublicationDisplay {
        val publication =
            publishedThemeRepository.findByIdOrNull(publicationId)
                ?: throw SnuttException(ErrorType.NOT_PUBLISHED_THEME)
        if (!publication.listed &&
            publication.authorId != userId &&
            !timetableThemeRepository.existsByUserIdAndPublicationId(userId, publicationId)
        ) {
            throw SnuttException(ErrorType.NOT_PUBLISHED_THEME)
        }
        return publicationDisplays(listOf(publication), userId).single()
    }

    fun getPublications(
        userId: Long,
        cursor: String?,
        limit: Int,
        query: String? = null,
    ): CursorPage<ThemePublicationDisplay> {
        validateLimit(limit)
        val after = decodeCursor(cursor)
        return publishedThemeRepository
            .findListed(query, after?.downloadCount, after?.publicationId, Limit.of(limit + 1))
            .toPublicationPage(userId, limit)
    }

    fun getFriendsPublications(
        userId: Long,
        cursor: String?,
        limit: Int,
    ): CursorPage<ThemePublicationDisplay> {
        validateLimit(limit)
        val userIds = friendRepository.findActiveByUserId(userId).map { it.getPartnerUserId(userId) }
        if (userIds.isEmpty()) return CursorPage.of(emptyList(), null, limit)
        val after = decodeCursor(cursor)
        return publishedThemeRepository
            .findListedAuthoredOrDownloadedBy(userIds, after?.downloadCount, after?.publicationId, Limit.of(limit + 1))
            .toPublicationPage(userId, limit)
    }

    fun getMyPublications(userId: Long): List<ThemePublicationDisplay> =
        publicationDisplays(publishedThemeRepository.findByAuthorIdOrderByIdDesc(userId), userId)

    private fun editableTheme(
        userId: Long,
        themeId: Long,
    ): TimetableTheme =
        findThemeAvailableToUser(userId, themeId).also {
            if (it.kind != ThemeKind.CUSTOM) throw SnuttException(ErrorType.NOT_CUSTOM_THEME)
        }

    /** [viewerId]가 직접 만든 테마에만 현재 게시 중인 게시물을 붙인다. 남의 테마에는 게시 정보를 노출하지 않는다. */
    private fun displays(
        themes: List<TimetableTheme>,
        defaultId: Long? = null,
        viewerId: Long? = null,
    ): Map<Long, TimetableThemeDisplay> {
        val ownCustomThemeIds = themes.filter { it.kind == ThemeKind.CUSTOM && it.userId == viewerId }.map { it.id!! }
        val publications =
            if (viewerId == null || ownCustomThemeIds.isEmpty()) {
                emptyMap()
            } else {
                val listed =
                    publishedThemeRepository
                        .findByAuthorIdAndSourceThemeIdInAndListedTrue(viewerId, ownCustomThemeIds)
                        .sortedBy { it.id }
                listed.zip(publicationDisplays(listed, viewerId)).associate { (publication, display) ->
                    publication.sourceThemeId to display
                }
            }
        return themes.associate { theme ->
            theme.id!! to
                TimetableThemeDisplay(
                    id = theme.id!!,
                    idV1 = theme.idV1,
                    userId = theme.userId,
                    name = theme.name,
                    colors = theme.colors,
                    kind = theme.kind,
                    builtinCode = theme.builtinCode,
                    publicationId = theme.publicationId,
                    isDefault = theme.id == defaultId,
                    updatedAt = theme.updatedAt,
                    publication = publications[theme.id],
                )
        }
    }

    private fun publicationDisplays(
        publications: List<PublishedTheme>,
        viewerId: Long,
    ): List<ThemePublicationDisplay> {
        val authors = userRepository.findAllById(publications.mapNotNull { it.authorId }.distinct()).associateBy { it.id!! }
        return publications.map {
            ThemePublicationDisplay(
                id = it.id!!,
                authorId = it.authorId,
                name = it.name,
                colors = it.colors,
                authorAnonymous = it.authorAnonymous,
                authorNickname = if (it.authorAnonymous) null else authors[it.authorId]?.nickname,
                listed = it.listed,
                downloadCount = it.downloadCount,
                isMine = it.authorId == viewerId,
            )
        }
    }

    private fun List<PublishedTheme>.toPublicationPage(
        viewerId: Long,
        limit: Int,
    ): CursorPage<ThemePublicationDisplay> =
        cursorCodec.pageOf(
            items = this,
            pageSize = limit,
            cursorOf = { PublishedThemeCursor(it.downloadCount, it.id!!) },
            transform = { publicationDisplays(it, viewerId) },
        )

    private fun decodeCursor(cursor: String?): PublishedThemeCursor? =
        cursorCodec.decode<PublishedThemeCursor>(cursor)?.also {
            if (it.downloadCount < 0 || it.publicationId <= 0) throw SnuttException(ErrorType.INVALID_CURSOR)
        }

    private fun validateName(name: String) {
        if (name.isBlank() || name.length > 128) throw SnuttException(ErrorType.INVALID_REQUEST_BODY)
    }

    private fun validatePalette(colors: List<ColorSet>) {
        if (colors.size !in 1..9) throw SnuttException(ErrorType.INVALID_THEME_COLOR_COUNT)
    }
}
