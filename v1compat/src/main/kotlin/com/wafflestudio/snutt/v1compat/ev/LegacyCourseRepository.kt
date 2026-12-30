package com.wafflestudio.snutt.v1compat.ev

import com.linecorp.kotlinjdsl.dsl.jpql.Jpql
import com.linecorp.kotlinjdsl.dsl.jpql.jpql
import com.linecorp.kotlinjdsl.querymodel.jpql.predicate.Predicate
import com.linecorp.kotlinjdsl.support.spring.data.jpa.repository.KotlinJdslJpqlExecutor
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.client.select
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.model.YearAndSemester
import com.wafflestudio.snutt.core.common.search.KeywordIntent
import com.wafflestudio.snutt.core.common.search.SearchKeywordClassifier
import com.wafflestudio.snutt.core.domain.evaluation.model.Course
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import org.springframework.data.repository.Repository

data class LegacyCourseSearchCriteria(
    val query: String = "",
    val language: Language = Language.KO,
    val classification: List<String> = emptyList(),
    val credit: List<Int> = emptyList(),
    val academicYear: List<String> = emptyList(),
    val department: List<String> = emptyList(),
    val category: List<String> = emptyList(),
    val yearSemesters: List<YearAndSemester> = emptyList(),
)

data class LegacyCourseMetadata(
    val id: Long,
    val courseNumber: String,
    val instructor: String,
    val title: String,
    val department: String?,
    val credit: Int?,
    val academicYear: String?,
    val category: String?,
    val classification: String?,
    val evalCount: Long,
    val avgRating: Double?,
    val avgGradeSatisfaction: Double?,
    val avgTeachingSkill: Double?,
    val avgGains: Double?,
    val avgLifeBalance: Double?,
    val titleEn: String?,
    val instructorEn: String?,
    val departmentEn: String?,
    val academicYearEn: String?,
    val categoryEn: String?,
    val classificationEn: String?,
) {
    fun localized(language: Language): LegacyCourseMetadata =
        copy(
            title = language.select(title, titleEn),
            instructor = language.select(instructor, instructorEn),
            department = language.select(department, departmentEn),
            academicYear = language.select(academicYear, academicYearEn),
            category = language.select(category, categoryEn),
            classification = language.select(classification, classificationEn),
        )
}

interface LegacyCourseRepository :
    Repository<Course, Long>,
    KotlinJdslJpqlExecutor {
    fun get(courseId: Long): LegacyCourseMetadata = getByIds(listOf(courseId))[courseId] ?: throw SnuttException(ErrorType.COURSE_NOT_FOUND)

    fun getByIds(courseIds: Collection<Long>): Map<Long, LegacyCourseMetadata> {
        if (courseIds.isEmpty()) return emptyMap()
        return findAll {
            jpql {
                selectNew<LegacyCourseMetadata>(
                    path(Course::id),
                    path(Course::courseNumber),
                    path(Course::instructor),
                    path(Course::title),
                    path(Course::department),
                    path(Course::credit),
                    path(Course::academicYear),
                    path(Course::category),
                    path(Course::classification),
                    path(Course::evalCount),
                    path(Course::avgRating),
                    path(Course::avgGradeSatisfaction),
                    path(Course::avgTeachingSkill),
                    path(Course::avgGains),
                    path(Course::avgLifeBalance),
                    path(Course::titleEn),
                    path(Course::instructorEn),
                    path(Course::departmentEn),
                    path(Course::academicYearEn),
                    path(Course::categoryEn),
                    path(Course::classificationEn),
                ).from(entity(Course::class))
                    .where(path(Course::id).`in`(courseIds))
            }
        }.filterNotNull().associateBy { it.id }
    }

    fun search(
        criteria: LegacyCourseSearchCriteria,
        page: Int,
        size: Int,
    ): List<LegacyCourseMetadata> {
        if (page < 0 || size <= 0 || page > Int.MAX_VALUE / size) throw SnuttException(ErrorType.INVALID_PARAMETER)
        return findAll(offset = page * size, limit = size) {
            jpql {
                selectNew<LegacyCourseMetadata>(
                    path(Course::id),
                    path(Course::courseNumber),
                    path(Course::instructor),
                    path(Course::title),
                    path(Course::department),
                    path(Course::credit),
                    path(Course::academicYear),
                    path(Course::category),
                    path(Course::classification),
                    path(Course::evalCount),
                    path(Course::avgRating),
                    path(Course::avgGradeSatisfaction),
                    path(Course::avgTeachingSkill),
                    path(Course::avgGains),
                    path(Course::avgLifeBalance),
                    path(Course::titleEn),
                    path(Course::instructorEn),
                    path(Course::departmentEn),
                    path(Course::academicYearEn),
                    path(Course::categoryEn),
                    path(Course::classificationEn),
                ).from(entity(Course::class))
                    .where(and(*predicates(criteria).toTypedArray()))
                    .orderBy(path(Course::evalCount).desc(), path(Course::id).asc())
            }
        }.filterNotNull()
    }

    fun count(criteria: LegacyCourseSearchCriteria): Long =
        findAll {
            jpql {
                select(count(path(Course::id)))
                    .from(entity(Course::class))
                    .where(and(*predicates(criteria).toTypedArray()))
            }
        }.first()!!

    private fun Jpql.predicates(criteria: LegacyCourseSearchCriteria): List<Predicate> {
        if (criteria.yearSemesters.isEmpty()) return filters(criteria)
        val ids =
            jpql {
                select(path(Lecture::courseId))
                    .from(entity(Lecture::class))
                    .where(and(*filters(criteria).toTypedArray()))
            }
        return listOf(path(Course::id).`in`(ids.asSubquery()))
    }

    private fun Jpql.filters(criteria: LegacyCourseSearchCriteria): List<Predicate> {
        val historical = criteria.yearSemesters.isNotEmpty()
        val classification = if (historical) path(Lecture::classification) else path(Course::classification)
        val academicYear = if (historical) path(Lecture::academicYear) else path(Course::academicYear)
        val category = if (historical) path(Lecture::category) else path(Course::category)
        val department = if (historical) path(Lecture::department) else path(Course::department)
        val credit = if (historical) path(Lecture::credit) else path(Course::credit)
        val conditions = mutableListOf<Predicate>()
        if (historical) {
            conditions +=
                or(
                    *criteria.yearSemesters
                        .map { and(path(Lecture::year).equal(it.year), path(Lecture::semester).equal(it.semester)) }
                        .toTypedArray(),
                )
        }
        if (criteria.department.isNotEmpty()) conditions += department.`in`(criteria.department)
        if (criteria.credit.isNotEmpty()) conditions += credit.`in`(criteria.credit)
        if (criteria.classification.isNotEmpty()) conditions += classification.`in`(criteria.classification)
        if (criteria.academicYear.isNotEmpty()) conditions += academicYear.`in`(criteria.academicYear)
        if (criteria.category.isNotEmpty()) conditions += category.`in`(criteria.category)
        if (criteria.query.isBlank()) return conditions

        val title = if (historical) path(Lecture::courseTitle) else path(Course::title)
        val instructor = if (historical) path(Lecture::instructor) else path(Course::instructor)
        val courseNumber = if (historical) path(Lecture::courseNumber) else path(Course::courseNumber)
        val titleEn = if (historical) path(Lecture::courseTitleEn) else path(Course::titleEn)
        val instructorEn = if (historical) path(Lecture::instructorEn) else path(Course::instructorEn)

        fun plain(keyword: String) =
            or(
                title.like("%$keyword%"),
                instructor.like("%$keyword%"),
                courseNumber.like(keyword),
                titleEn.like("%$keyword%"),
                instructorEn.like("%$keyword%"),
            )

        fun fuzzy(keyword: String): Predicate {
            val pattern = keyword.fold("%") { acc, character -> "$acc$character%" }
            val departmentMatch =
                when (keyword.last()) {
                    '과', '부' -> department.like(pattern.substring(1, pattern.length - 2))
                    '학' -> null
                    else -> department.like(pattern.substring(1))
                }
            return or(
                title.like(pattern),
                category.like(pattern),
                instructor.equal(keyword),
                academicYear.equal(keyword),
                classification.equal(keyword),
                departmentMatch,
            )
        }

        criteria.query.split(' ').filter { it.isNotBlank() }.forEach { word ->
            conditions +=
                when (val intent = SearchKeywordClassifier.classify(word, criteria.language)) {
                    KeywordIntent.Empty -> return@forEach
                    KeywordIntent.Major -> classification.`in`(listOf("전선", "전필"))
                    KeywordIntent.Graduate -> academicYear.`in`(SearchKeywordClassifier.GRADUATE_YEARS)
                    KeywordIntent.Undergraduate -> academicYear.notIn(SearchKeywordClassifier.GRADUATE_YEARS)
                    KeywordIntent.PhysicalEducation -> category.equal("체육")
                    is KeywordIntent.Fuzzy -> fuzzy(intent.keyword)
                    KeywordIntent.EnglishLecture -> fuzzy("영강")
                    KeywordIntent.MilitaryLeave -> fuzzy("군휴학")
                    KeywordIntent.Recommended -> fuzzy("권장과목")
                    is KeywordIntent.Place -> plain(intent.keyword)
                    is KeywordIntent.Plain -> plain(intent.keyword)
                }
        }
        return conditions
    }
}
