-- 수강편람 동기화는 강의 반영(1단계)과 시간표 반영(2단계)을 따로 커밋한다. 2단계를 마치기 전에 실패하거나 프로세스가 죽어도 다음 실행이
-- 이어서 하도록, 1단계가 같은 트랜잭션에서 2단계가 할 일을 남긴다. 다음 실행은 엑셀 diff 전에 남은 일부터 처리한다.
--
-- 세 테이블 모두 외래 키를 두지 않는다. FK 검사는 부모 행(강의·시간표·사용자)에 공유 락을 잡는데, 동기화는 강의 행이나 시간표 행을
-- 쥔 채 여기에 쓰므로 사용자 행 → 시간표 → 강의 순으로 잠그는 사용자 요청과 락 사이클이 생긴다. 지워진 강의·시간표·사용자를 가리키는
-- 행은 처리할 때 건너뛴다.

-- 시간표에 반영해야 하는 강의 변경 하나. 1단계 트랜잭션이 넣고, 영향받는 시간표를 모두 반영한 뒤 관심강좌 알림을 남기면서 지운다.
-- notifiable이 꺼진 변경(영어 값만 바뀜)은 알림 없이 시간표 updated_at만 고친다.
-- created_at은 timetable_lecture.created_at(Hibernate가 시스템 시각으로 채운다)과 비교하므로 같은 시스템 시각으로 채운다.
CREATE TABLE sugang_sync_pending_lecture
(
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    lecture_id          BIGINT       NOT NULL,
    class_times_changed BOOLEAN      NOT NULL,
    changed_labels      VARCHAR(512) NOT NULL,
    changed_labels_en   VARCHAR(512) NOT NULL,
    notifiable          BOOLEAN      NOT NULL,
    created_at          DATETIME(6)  NOT NULL
);

-- 강의 변경이 닿는 시간표. processed는 2단계 묶음 트랜잭션이 그 시간표를 반영하면서 같은 트랜잭션에서 켠다(같은 시간표를 두 번 반영하지 않는다).
-- notify는 1단계가 커밋되기 전부터 강의를 담고 있던 시간표인지다(timetable_lecture.created_at <= 강의 변경의 created_at). 꺼진 행은
-- 1단계 뒤에 강의를 담았거나(바뀐 수업 시간으로 겹침을 검사했다) 반영 전 시간표를 복사한 시간표다. 겹침만 바로잡고 변경 알림은 보내지 않는다.
CREATE TABLE sugang_sync_pending_timetable
(
    pending_lecture_id BIGINT  NOT NULL,
    timetable_id       BIGINT  NOT NULL,
    notify             BOOLEAN NOT NULL,
    processed          BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (pending_lecture_id, timetable_id),
    INDEX idx_sugang_sync_pending_timetable_todo (processed, timetable_id)
);

-- 동기화가 남길 알림. 시간표·강의를 잠근 트랜잭션에서는 notification(사용자 FK)에 바로 넣지 않고 여기에 넣은 뒤, 커밋 뒤 따로
-- notification으로 옮기고 같은 트랜잭션에서 지운다. push_kind가 있는 행은 옮긴 뒤 사용자별로 모아 푸시를 보낸다.
CREATE TABLE sugang_sync_outbox
(
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id    BIGINT       NOT NULL,
    title      VARCHAR(255) NOT NULL,
    title_en   VARCHAR(255) NULL,
    message    TEXT         NOT NULL,
    message_en TEXT         NULL,
    type       VARCHAR(32)  NOT NULL,
    deeplink   VARCHAR(512) NULL,
    push_kind  VARCHAR(16)  NULL,
    created_at DATETIME(6)  NOT NULL
);

-- 알림을 notification으로 옮긴 사용자별 시간표 변경 수. outbox를 옮기는 트랜잭션에서 더하고, 푸시를 보낸 뒤 지운다.
-- 푸시를 보낸 뒤 지우기 전에 죽으면 다음 실행이 한 번 더 보낸다(푸시는 잃지 않되 드물게 두 번 갈 수 있다).
CREATE TABLE sugang_sync_push_outbox
(
    user_id BIGINT PRIMARY KEY,
    updated INT NOT NULL,
    deleted INT NOT NULL
);

-- 동기화 1단계가 남은 일을 넣기 전에 이미 기록한 (강의 변경, 시간표)를 시간표 id로 찾는다(findTimetablePairs, processed 조건 없음).
-- (processed, timetable_id) 인덱스는 앞 열 조건이 없으면 인덱스 전체를 읽으므로 timetable_id 인덱스를 따로 둔다.
CREATE INDEX idx_sugang_sync_pending_timetable_timetable ON sugang_sync_pending_timetable (timetable_id);
