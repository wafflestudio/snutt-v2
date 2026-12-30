START TRANSACTION;

UPDATE lecture l
JOIN course c ON c.id = l.course_id
SET l.course_id = NULL
WHERE c.instructor NOT REGEXP '[^[:space:]]';

DELETE FROM course WHERE instructor NOT REGEXP '[^[:space:]]';

COMMIT;

ALTER TABLE course
    ADD CONSTRAINT ck_course_instructor_not_blank CHECK (instructor REGEXP '[^[:space:]]');
