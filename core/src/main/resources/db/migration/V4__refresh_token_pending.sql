ALTER TABLE refresh_token
    ADD COLUMN generation INT NOT NULL DEFAULT 0 AFTER expires_at,
    ADD COLUMN pending_token_hash CHAR(64) NULL AFTER generation,
    ADD COLUMN pending_salt CHAR(64) NULL AFTER pending_token_hash,
    ADD COLUMN pending_expires_at DATETIME(6) NULL AFTER pending_salt,
    ADD CONSTRAINT uk_refresh_token_pending_token_hash UNIQUE (pending_token_hash);
