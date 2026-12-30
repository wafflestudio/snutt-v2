ALTER TABLE user_device
    ADD COLUMN active_device_id VARCHAR(128) GENERATED ALWAYS AS (IF(is_deleted, NULL, device_id)) VIRTUAL,
    ADD CONSTRAINT uk_user_device_user_active_device_id UNIQUE (user_id, active_device_id);
