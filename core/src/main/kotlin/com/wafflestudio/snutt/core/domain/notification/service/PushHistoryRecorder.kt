package com.wafflestudio.snutt.core.domain.notification.service

import com.google.auth.oauth2.GoogleCredentials
import com.google.auth.oauth2.ServiceAccountCredentials
import com.google.cloud.bigquery.BigQuery
import com.google.cloud.bigquery.BigQueryOptions
import com.google.cloud.bigquery.InsertAllRequest
import com.google.cloud.bigquery.TableId
import com.wafflestudio.snutt.core.domain.notification.model.PushHistory
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 푸시 발송 기록을 남긴다. 기록 실패가 푸시 발송을 막거나 실패시키면 안 되므로 예외를 던지지 않는다.
 */
fun interface PushHistoryRecorder {
    fun record(pushHistory: PushHistory)
}

@Component
@Profile("dev | prod")
class BigQueryPushHistoryRecorder(
    @param:Value("\${snutt.bigquery.push-history.enabled:false}") private val enabled: Boolean,
    @Value("\${snutt.bigquery.push-history.project-id:}") projectId: String,
    @Value("\${snutt.bigquery.push-history.dataset:server_events}") dataset: String,
    @Value("\${snutt.bigquery.push-history.table:push_history}") table: String,
    @param:Value("\${snutt.fcm.service-account}") private val serviceAccountJson: String,
) : PushHistoryRecorder,
    DisposableBean {
    private val log = LoggerFactory.getLogger(javaClass)

    private val executor = Executors.newSingleThreadExecutor()

    private val tableId: TableId by lazy {
        TableId.of(projectId.ifBlank { (credentials as ServiceAccountCredentials).projectId }, dataset, table)
    }

    private val credentials: GoogleCredentials by lazy { GoogleCredentials.fromStream(serviceAccountJson.byteInputStream()) }

    private val bigQuery: BigQuery by lazy {
        BigQueryOptions
            .newBuilder()
            .setProjectId(tableId.project)
            .setCredentials(credentials)
            .build()
            .service
    }

    override fun record(pushHistory: PushHistory) {
        if (!enabled) return
        runCatching {
            executor.execute {
                runCatching { insert(pushHistory) }
                    .onFailure { log.warn("push_history BigQuery 적재 실패 (push_id={})", pushHistory.pushId, it) }
            }
        }.onFailure { log.warn("push_history BigQuery 적재 요청 실패 (push_id={})", pushHistory.pushId, it) }
    }

    // batch는 발송 직후 프로세스가 끝나므로 종료 전에 남은 적재를 기다린다
    override fun destroy() {
        executor.shutdown()
        if (!executor.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            log.warn("종료 전에 push_history 적재 {}건을 마치지 못했습니다", executor.shutdownNow().size)
        }
    }

    private fun insert(pushHistory: PushHistory) {
        val request =
            InsertAllRequest
                .newBuilder(tableId)
                // 같은 push_id 재전송 시 BigQuery가 best-effort로 중복 제거
                .addRow(pushHistory.pushId, pushHistory.toRow())
                .build()
        val response = bigQuery.insertAll(request)
        if (response.hasErrors()) {
            log.warn("push_history BigQuery 적재 실패 (push_id={}, insertErrors={})", pushHistory.pushId, response.insertErrors)
        }
    }

    private fun PushHistory.toRow(): Map<String, Any?> =
        mapOf(
            "push_id" to pushId,
            "push_type" to pushType,
            "sent_at" to sentAt.toString(),
            "target_user_count" to targetUserCount,
            "sent_user_count" to sentUserCount,
            "sent_token_count" to sentTokenCount,
            "is_global" to isGlobal,
            "topic" to topic,
            "title" to title,
        )

    private companion object {
        const val SHUTDOWN_TIMEOUT_SECONDS = 10L
    }
}
