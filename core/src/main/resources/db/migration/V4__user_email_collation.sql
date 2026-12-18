-- 이메일 조회(아이디 찾기, 중복 확인)가 서버 기본 collation에 기대지 않고 대소문자를 무시하도록 명시한다.
ALTER TABLE `user`
    MODIFY email VARCHAR(255) COLLATE utf8mb4_0900_ai_ci NULL,
    MODIFY active_email VARCHAR(255) COLLATE utf8mb4_0900_ai_ci GENERATED ALWAYS AS (IF(active AND is_email_verified, LOWER(email), NULL)) VIRTUAL;
