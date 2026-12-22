ALTER TABLE lecture
    DROP INDEX idx_lecture_department,
    DROP INDEX idx_lecture_academic_year,
    DROP INDEX idx_lecture_category,
    DROP INDEX idx_lecture_category_pre2025,
    DROP INDEX idx_lecture_credit,
    DROP INDEX idx_lecture_classification_course,
    ADD INDEX idx_lecture_department_course (department, course_id, year, semester, credit, classification),
    ADD INDEX idx_lecture_academic_year_course (academic_year, credit, classification, course_id),
    ADD INDEX idx_lecture_category_course (category, course_id, credit),
    ADD INDEX idx_lecture_category_pre2025_course (category_pre2025, course_id),
    ADD INDEX idx_lecture_credit_course (credit, classification, academic_year, course_id),
    ADD INDEX idx_lecture_classification_course (classification, course_id, credit, academic_year),
    ALGORITHM=INPLACE, LOCK=NONE;
