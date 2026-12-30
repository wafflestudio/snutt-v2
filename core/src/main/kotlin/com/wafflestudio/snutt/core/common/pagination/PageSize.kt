package com.wafflestudio.snutt.core.common.pagination

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException

const val MAX_PAGE_SIZE = 200

fun validateLimit(limit: Int) {
    if (limit !in 1..MAX_PAGE_SIZE) throw SnuttException(ErrorType.INVALID_PARAMETER)
}
