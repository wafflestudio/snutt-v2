-- v1 계정 중 isEmailVerified 필드가 없던 계정을 NULL로 이관한다. v1compat은 NULL을 false와 달리 통과시킨다.
ALTER TABLE `user`
    MODIFY is_email_verified BOOLEAN NULL DEFAULT FALSE;
