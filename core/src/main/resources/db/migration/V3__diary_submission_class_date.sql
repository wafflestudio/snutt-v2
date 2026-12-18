ALTER TABLE diary_submission
    ADD COLUMN class_date DATE NULL AFTER comment,
    ADD INDEX idx_diary_submission_user_lecture_class_date (user_id, lecture_id, class_date);
