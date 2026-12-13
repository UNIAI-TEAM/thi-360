CREATE TABLE identity.push_device (
    id uuid PRIMARY KEY,
    installation_id uuid NOT NULL UNIQUE,
    user_id uuid NOT NULL REFERENCES identity.user_account(id),
    session_id text NOT NULL,
    platform text NOT NULL CHECK (platform IN ('IOS', 'ANDROID')),
    token text NOT NULL CHECK (char_length(token) BETWEEN 1 AND 4096),
    token_digest bytea NOT NULL CHECK (octet_length(token_digest) = 32),
    apns_environment text NULL CHECK (apns_environment IN ('development', 'production')),
    app_locale text NULL CHECK (app_locale IN ('vi', 'en')),
    app_version text NULL CHECK (char_length(app_version) <= 32),
    registration_version int NOT NULL DEFAULT 1 CHECK (registration_version >= 1),
    client_sequence bigint NOT NULL CHECK (client_sequence >= 1),
    active boolean NOT NULL,
    inactive_reason text NULL CHECK (inactive_reason IN (
        'UNREGISTERED',
        'LOGOUT',
        'SESSION_ENDED',
        'ACCOUNT_LOCKED',
        'ACCOUNT_DELETED',
        'TOKEN_INVALID',
        'TOKEN_MOVED'
    )),
    created_at timestamptz NOT NULL,
    last_seen_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT chk_push_device_apns_env CHECK ((platform = 'IOS') = (apns_environment IS NOT NULL)),
    CONSTRAINT chk_push_device_active_reason CHECK (active = (inactive_reason IS NULL))
);

CREATE UNIQUE INDEX uq_push_device_active_token_digest
    ON identity.push_device (token_digest)
    WHERE active;

CREATE INDEX idx_push_device_token_digest
    ON identity.push_device (token_digest);

CREATE INDEX idx_push_device_active_user
    ON identity.push_device (user_id)
    WHERE active;

CREATE INDEX idx_push_device_active_session
    ON identity.push_device (session_id)
    WHERE active;
