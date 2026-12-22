UPDATE lecture l
JOIN course c ON c.id = l.course_id
SET l.course_id = NULL
WHERE l.instructor IS NULL OR TRIM(l.instructor) = '' OR TRIM(c.instructor) = '';

UPDATE course c
JOIN lecture l ON l.id = c.latest_lecture_id
SET c.latest_lecture_id = NULL
WHERE l.course_id IS NULL;
