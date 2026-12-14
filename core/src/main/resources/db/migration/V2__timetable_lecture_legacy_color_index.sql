ALTER TABLE timetable_lecture
    ADD COLUMN legacy_color_index INT NULL AFTER palette_index,
    ADD CONSTRAINT ck_timetable_lecture_legacy_color_index CHECK (
        legacy_color_index IS NULL OR (legacy_color_index BETWEEN 1 AND 9 AND custom_color IS NOT NULL)
    );
