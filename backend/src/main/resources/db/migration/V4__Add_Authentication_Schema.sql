ALTER TABLE users
    ADD COLUMN username_normalized VARCHAR(50),
    ADD COLUMN email VARCHAR(254),
    ADD COLUMN email_normalized VARCHAR(254),
    ADD COLUMN email_verified_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN account_status VARCHAR(32),
    ADD COLUMN password_changed_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN updated_at TIMESTAMP WITH TIME ZONE;

UPDATE users
SET username_normalized = 'legacy:' || id::text,
    account_status = 'LEGACY',
    password_changed_at = created_at AT TIME ZONE 'UTC',
    updated_at = created_at AT TIME ZONE 'UTC';

ALTER TABLE users
    ALTER COLUMN username_normalized SET NOT NULL,
    ALTER COLUMN account_status SET NOT NULL,
    ALTER COLUMN password_changed_at SET NOT NULL,
    ALTER COLUMN updated_at SET NOT NULL;

ALTER TABLE users
    ADD CONSTRAINT uq_users_username_normalized UNIQUE (username_normalized),
    ADD CONSTRAINT uq_users_email_normalized UNIQUE (email_normalized),
    ADD CONSTRAINT ck_users_username_without_at
        CHECK (
            account_status = 'LEGACY'
            OR (
                POSITION('@' IN username) = 0
                AND POSITION('@' IN username_normalized) = 0
            )
        ),
    ADD CONSTRAINT ck_users_account_status
        CHECK (account_status IN ('PENDING_VERIFICATION', 'ACTIVE', 'DISABLED', 'LEGACY')),
    ADD CONSTRAINT ck_users_email_pair
        CHECK (
            (email IS NULL AND email_normalized IS NULL)
            OR (email IS NOT NULL AND email_normalized IS NOT NULL)
        ),
    ADD CONSTRAINT ck_users_non_legacy_email
        CHECK (
            account_status = 'LEGACY'
            OR (email IS NOT NULL AND email_normalized IS NOT NULL)
        ),
    ADD CONSTRAINT ck_users_active_verified
        CHECK (account_status <> 'ACTIVE' OR email_verified_at IS NOT NULL);

CREATE TABLE auth_sessions (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL,
    device_id_hash BYTEA NOT NULL,
    device_name VARCHAR(100) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_used_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at TIMESTAMP WITH TIME ZONE,
    revoke_reason VARCHAR(32),
    CONSTRAINT fk_auth_sessions_user
        FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_auth_sessions_device_hash
        CHECK (OCTET_LENGTH(device_id_hash) = 32),
    CONSTRAINT ck_auth_sessions_device_name
        CHECK (CHAR_LENGTH(device_name) BETWEEN 1 AND 100),
    CONSTRAINT ck_auth_sessions_expiry
        CHECK (expires_at > created_at),
    CONSTRAINT ck_auth_sessions_revocation
        CHECK (
            (revoked_at IS NULL AND revoke_reason IS NULL)
            OR (
                revoked_at IS NOT NULL
                AND revoke_reason IN (
                    'LOGOUT',
                    'LOGOUT_ALL',
                    'PASSWORD_CHANGED',
                    'PASSWORD_RESET',
                    'ACCOUNT_DISABLED',
                    'REFRESH_TOKEN_REUSE',
                    'EXPIRED'
                )
            )
        )
);

CREATE INDEX idx_auth_sessions_user_id
    ON auth_sessions (user_id);
CREATE INDEX idx_auth_sessions_user_active
    ON auth_sessions (user_id, expires_at)
    WHERE revoked_at IS NULL;

CREATE TABLE refresh_tokens (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL,
    secret_hash BYTEA NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at TIMESTAMP WITH TIME ZONE,
    revoked_at TIMESTAMP WITH TIME ZONE,
    replaced_by UUID,
    CONSTRAINT fk_refresh_tokens_session
        FOREIGN KEY (session_id) REFERENCES auth_sessions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_refresh_tokens_replaced_by
        FOREIGN KEY (replaced_by) REFERENCES refresh_tokens(id) ON DELETE RESTRICT,
    CONSTRAINT ck_refresh_tokens_secret_hash
        CHECK (OCTET_LENGTH(secret_hash) = 32),
    CONSTRAINT ck_refresh_tokens_status
        CHECK (status IN ('ACTIVE', 'USED', 'REVOKED')),
    CONSTRAINT ck_refresh_tokens_expiry
        CHECK (expires_at > created_at),
    CONSTRAINT ck_refresh_tokens_state_timestamps
        CHECK (
            (status = 'ACTIVE' AND used_at IS NULL AND revoked_at IS NULL)
            OR (status = 'USED' AND used_at IS NOT NULL AND revoked_at IS NULL)
            OR (status = 'REVOKED' AND revoked_at IS NOT NULL)
        ),
    CONSTRAINT ck_refresh_tokens_replacement
        CHECK (replaced_by IS NULL OR replaced_by <> id)
);

CREATE UNIQUE INDEX uq_refresh_tokens_one_active_per_session
    ON refresh_tokens (session_id)
    WHERE status = 'ACTIVE';
CREATE INDEX idx_refresh_tokens_session
    ON refresh_tokens (session_id);
CREATE INDEX idx_refresh_tokens_session_status
    ON refresh_tokens (session_id, status);
CREATE INDEX idx_refresh_tokens_expires_at
    ON refresh_tokens (expires_at);
CREATE INDEX idx_refresh_tokens_replaced_by
    ON refresh_tokens (replaced_by)
    WHERE replaced_by IS NOT NULL;

CREATE TABLE auth_challenges (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL,
    type VARCHAR(32) NOT NULL,
    code_mac BYTEA NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    last_sent_at TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_auth_challenges_user
        FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_auth_challenges_type
        CHECK (type IN ('EMAIL_VERIFICATION', 'PASSWORD_RESET')),
    CONSTRAINT ck_auth_challenges_code_mac
        CHECK (OCTET_LENGTH(code_mac) = 32),
    CONSTRAINT ck_auth_challenges_attempt_count
        CHECK (attempt_count BETWEEN 0 AND 5),
    CONSTRAINT ck_auth_challenges_expiry
        CHECK (expires_at > created_at),
    CONSTRAINT ck_auth_challenges_last_sent
        CHECK (last_sent_at >= created_at)
);

CREATE INDEX idx_auth_challenges_user_type
    ON auth_challenges (user_id, type);
CREATE INDEX idx_auth_challenges_current
    ON auth_challenges (user_id, type, expires_at)
    WHERE consumed_at IS NULL;
CREATE INDEX idx_auth_challenges_expires_at
    ON auth_challenges (expires_at);

CREATE TABLE auth_rate_limit_buckets (
    action VARCHAR(32) NOT NULL,
    dimension VARCHAR(16) NOT NULL,
    key_mac BYTEA NOT NULL,
    window_started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    request_count INTEGER NOT NULL,
    last_request_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (action, dimension, key_mac, window_started_at),
    CONSTRAINT ck_auth_rate_limit_action
        CHECK (
            action IN (
                'REGISTER',
                'LOGIN',
                'SEND_VERIFICATION',
                'FORGOT_PASSWORD',
                'VERIFY_CHALLENGE',
                'REFRESH'
            )
        ),
    CONSTRAINT ck_auth_rate_limit_dimension
        CHECK (dimension IN ('IDENTIFIER', 'IP')),
    CONSTRAINT ck_auth_rate_limit_key_mac
        CHECK (OCTET_LENGTH(key_mac) = 32),
    CONSTRAINT ck_auth_rate_limit_request_count
        CHECK (request_count > 0),
    CONSTRAINT ck_auth_rate_limit_timestamps
        CHECK (
            last_request_at >= window_started_at
            AND expires_at > window_started_at
        )
);

CREATE INDEX idx_auth_rate_limit_buckets_expires_at
    ON auth_rate_limit_buckets (expires_at);
