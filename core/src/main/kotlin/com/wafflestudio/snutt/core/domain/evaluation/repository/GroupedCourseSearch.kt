package com.wafflestudio.snutt.core.domain.evaluation.repository

import com.linecorp.kotlinjdsl.dsl.jpql.Jpql
import com.linecorp.kotlinjdsl.dsl.jpql.jpql
import com.linecorp.kotlinjdsl.querymodel.jpql.entity.Entity
import com.linecorp.kotlinjdsl.querymodel.jpql.expression.Subquery
import com.wafflestudio.snutt.core.domain.evaluation.dto.CourseSearchCursor
import com.wafflestudio.snutt.core.domain.evaluation.model.Course

data class CourseSearchRank(
    val courseId: Long,
    val evalCount: Long,
    val avgRating: Double?,
)

private fun Jpql.weightedRating(member: Entity<Course>) =
    customExpression(
        Double::class,
        "sum({0} * {1}) / nullif(sum({1}), 0)",
        member.path(Course::avgRating),
        member.path(Course::evalCount),
    )

internal fun Jpql.courseGroupRatings() =
    run {
        val member = entity(Course::class, "reviewCourse")
        val sameGroup =
            and(
                member.path(Course::title).equal(path(Course::title)),
                member.path(Course::instructor).equal(path(Course::instructor)),
            )
        val count = jpql { select(sum(member.path(Course::evalCount))).from(member).where(sameGroup) }.asSubquery()
        val rating = jpql { select(weightedRating(member)).from(member).where(sameGroup) }.asSubquery()
        coalesce(count, 0L) to rating
    }

fun Jpql.groupedCourseSearch(
    representativeIds: Subquery<Long>?,
    cursor: CourseSearchCursor? = null,
) = run {
    val course = entity(Course::class, "representative")
    val member = entity(Course::class, "reviewCourse")
    val courseId = if (representativeIds == null) min(member.path(Course::id)) else course.path(Course::id)
    val evalCount = sum(member.path(Course::evalCount))
    val avgRating = weightedRating(member)
    val selection = selectNew<CourseSearchRank>(courseId, evalCount, avgRating)
    val groups =
        if (representativeIds == null) {
            selection
                .from(member)
                .groupBy(member.path(Course::title), member.path(Course::instructor))
        } else {
            selection
                .from(
                    course,
                    join(member).on(
                        and(
                            member.path(Course::title).equal(course.path(Course::title)),
                            member.path(Course::instructor).equal(course.path(Course::instructor)),
                        ),
                    ),
                ).where(courseId.`in`(representativeIds))
                .groupBy(courseId)
        }
    groups
        .having(
            cursor?.let {
                or(evalCount.lessThan(it.evalCount), and(evalCount.equal(it.evalCount), courseId.greaterThan(it.courseId)))
            },
        ).orderBy(evalCount.desc(), courseId.asc())
}
