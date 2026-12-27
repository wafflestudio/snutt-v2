package com.wafflestudio.snutt.core.domain.evaluation.repository

import com.linecorp.kotlinjdsl.dsl.jpql.Jpql
import com.linecorp.kotlinjdsl.querymodel.jpql.expression.Subquery
import com.wafflestudio.snutt.core.domain.evaluation.dto.CourseSearchCursor
import com.wafflestudio.snutt.core.domain.evaluation.model.Course

data class CourseSearchRank(
    val courseId: Long,
    val evalCount: Long,
    val avgRating: Double?,
)

fun Jpql.groupedCourseSearch(
    representativeIds: Subquery<Long>?,
    cursor: CourseSearchCursor? = null,
) = run {
    val course = entity(Course::class, "representative")
    val member = entity(Course::class, "reviewCourse")
    val courseId = if (representativeIds == null) min(member.path(Course::id)) else course.path(Course::id)
    val memberCount = member.path(Course::evalCount)
    val evalCount = sum(memberCount)
    val avgRating =
        customExpression(
            Double::class,
            "sum({0} * {1}) / nullif(sum({1}), 0)",
            member.path(Course::avgRating),
            memberCount,
        )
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
