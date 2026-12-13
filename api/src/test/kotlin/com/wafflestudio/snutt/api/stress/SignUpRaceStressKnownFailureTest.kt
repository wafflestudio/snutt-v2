package com.wafflestudio.snutt.api.stress

import com.wafflestudio.snutt.core.test.IntegrationContainers
import com.wafflestudio.snutt.core.test.StressKnownFailure
import com.wafflestudio.snutt.core.test.concurrency.pollUntil
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.DriverManager
import java.time.Duration
import kotlin.concurrent.thread

/**
 * 재현된 버그: 같은 아이디로 동시에 가입하는 요청들이 InnoDB 데드락에 걸려 일부가 500을 받는다.
 * 기대 동작은 하나만 가입되고 나머지는 DUPLICATE_LOCAL_ID다(PR CI `AccountConcurrencyTest`, stress `signUpWithSameLocalId`와 같은 불변식).
 *
 * 원인: 같은 아이디를 넣는 트랜잭션들이 `uk_user_active_local_id` 중복 검사에서 같은 항목·간격에 공유(next-key) 락을 함께 잡으면,
 * 서로의 공유 락 때문에 삽입 의도 락을 받지 못해 데드락이 난다. 먼저 넣은 트랜잭션이 롤백되거나(다른 유일 키 충돌 등) 지움 표시된
 * 항목(탈퇴, purge 전)이 있을 때 생긴다. 희생된 요청의 `CannotAcquireLockException`은 `conflictAs`(DataIntegrityViolationException만
 * 받음)를 지나 500이 된다. stress `RaceScenarioStressTest`의 `signUpWithSameLocalId`가 반복 10번 중 한 번꼴로 같은 데드락을 냈다.
 *
 * 여기서는 순서를 정해 매번 재현한다: 다른 연결이 같은 아이디 행을 넣고 커밋하지 않은 채 가입 요청들이 그 행의 락을 기다리게 한 뒤
 * 롤백한다. 기다리던 요청들이 한꺼번에 공유 락을 받고 서로 막힌다.
 *
 * 고치면(예: 가입에서 데드락을 다시 시도하거나 DUPLICATE_LOCAL_ID로 바꾸기) 이 클래스를 지우고 `RaceScenarioStressTest.RACES`에
 * `signUpWithSameLocalId`를 되돌린다.
 */
@StressKnownFailure
class SignUpRaceStressKnownFailureTest : AbstractStressTest() {
    @Test
    fun `같은 아이디의 먼저 넣은 가입이 롤백돼도 나머지 동시 가입은 하나만 가입되고 나머지는 아이디 중복이다`() =
        stress("known-failure-signUpAfterRollback") {
            runRaceIterations(this, "signUpWithSameLocalId", RaceScenarioStressTest.RACE_TIMEOUT) { requests ->
                val blocker = rootConnection().apply { autoCommit = false }
                blocker.createStatement().use {
                    it.executeUpdate(
                        "INSERT INTO `user` (idv1, email, nickname, nickname_tag, local_id, last_login_at, " +
                            "notification_checked_at, created_at, updated_at) VALUES ('ffffffffffffffffffffffff', " +
                            "'blocker@snu.ac.kr', 'blocker', '0000', 'racer', NOW(6), NOW(6), NOW(6), NOW(6))",
                    )
                }
                thread(name = "signup-blocker") {
                    rootConnection().use { probe ->
                        try {
                            pollUntil(Duration.ofSeconds(60), { "가입 요청의 락 대기 ${lockWaits(probe)}" }) {
                                lockWaits(probe) >= minOf(requests, WAITERS)
                            }
                        } finally {
                            blocker.rollback()
                            blocker.close()
                        }
                    }
                }
                httpScenarios.signUpWithSameLocalId(requests)
            }
        }

    private fun rootConnection(): Connection {
        val mysql = IntegrationContainers.mysql
        return DriverManager.getConnection(mysql.jdbcUrl, "root", mysql.password)
    }

    private fun lockWaits(probe: Connection): Int =
        probe.createStatement().use { statement ->
            statement.executeQuery("SELECT COUNT(DISTINCT REQUESTING_ENGINE_TRANSACTION_ID) FROM performance_schema.data_lock_waits").use {
                it.next()
                it.getInt(1)
            }
        }

    companion object {
        /** 롤백 전에 락을 기다리게 할 가입 요청 수. 둘 이상이면 데드락이 난다. Hikari 풀(10)보다 작게 둔다. */
        private const val WAITERS = 3
    }
}
