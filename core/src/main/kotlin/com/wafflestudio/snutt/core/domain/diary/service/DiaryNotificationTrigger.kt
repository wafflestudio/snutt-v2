package com.wafflestudio.snutt.core.domain.diary.service

// 어드민이 강의 일기장 알림을 바로 보내게 하는 훅. 구현은 api 모듈의 DiaryScheduler이고 v1compat 어드민 경로도 이걸 쓴다.
fun interface DiaryNotificationTrigger {
    fun sendDiaryNotificationsNow()
}
