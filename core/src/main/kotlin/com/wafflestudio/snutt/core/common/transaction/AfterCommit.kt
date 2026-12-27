package com.wafflestudio.snutt.core.common.transaction

import org.slf4j.LoggerFactory
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

private val log = LoggerFactory.getLogger("com.wafflestudio.snutt.core.common.transaction.AfterCommit")

fun afterCommit(action: () -> Unit) {
    TransactionSynchronizationManager.registerSynchronization(
        object : TransactionSynchronization {
            override fun afterCommit() {
                runCatching(action).onFailure { log.error("커밋 뒤 작업 실패", it) }
            }
        },
    )
}

// 커밋한 트랜잭션의 DB 커넥션은 afterCommit이 끝날 때까지 반납되지 않으므로 외부 호출은 다른 스레드에서 실행한다.
fun afterCommitAsync(action: () -> Unit) =
    afterCommit {
        Thread.startVirtualThread {
            runCatching(action).onFailure { log.error("커밋 뒤 작업 실패", it) }
        }
    }
