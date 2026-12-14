CREATE TABLE notification.announcement (
    id uuid PRIMARY KEY,
    title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 80),
    body text NOT NULL CHECK (char_length(body) BETWEEN 1 AND 500),
    link_product_type text NULL CHECK (link_product_type IN ('EXAM', 'BUNDLE')),
    link_product_id uuid NULL,
    link_product_code text NULL,
    link_product_name text NULL,
    audience_type text NOT NULL CHECK (audience_type IN ('ALL_STUDENTS', 'BUYERS', 'SELECTED')),
    audience_product_type text NULL CHECK (audience_product_type IN ('EXAM', 'BUNDLE')),
    audience_product_id uuid NULL,
    timing_mode text NOT NULL CHECK (timing_mode IN ('NOW', 'SCHEDULED')),
    scheduled_at timestamptz NOT NULL,
    status text NOT NULL CHECK (status IN ('SCHEDULED', 'SENDING', 'SENT', 'CANCELLED', 'FAILED')),
    version int NOT NULL DEFAULT 0,
    estimated_count int NOT NULL CHECK (estimated_count >= 0),
    recipient_count int NULL CHECK (recipient_count IS NULL OR recipient_count >= 0),
    failure_code text NULL,
    idempotency_key text NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL,
    updated_by uuid NULL,
    updated_at timestamptz NULL,
    started_at timestamptz NULL,
    finished_at timestamptz NULL,
    cancelled_by uuid NULL,
    cancelled_at timestamptz NULL,
    CONSTRAINT chk_announcement_link_all_or_none CHECK (
        (link_product_type IS NULL
            AND link_product_id IS NULL
            AND link_product_code IS NULL
            AND link_product_name IS NULL)
        OR
        (link_product_type IS NOT NULL
            AND link_product_id IS NOT NULL
            AND link_product_code IS NOT NULL
            AND link_product_name IS NOT NULL)
    ),
    CONSTRAINT chk_announcement_audience_product CHECK (
        (audience_product_type IS NULL) = (audience_product_id IS NULL)
        AND (audience_type = 'BUYERS') = (audience_product_id IS NOT NULL)
    ),
    CONSTRAINT uq_announcement_creator_idempotency UNIQUE (created_by, idempotency_key)
);

CREATE INDEX idx_announcement_status_scheduled
    ON notification.announcement (status, scheduled_at)
    WHERE status IN ('SCHEDULED', 'SENDING');

CREATE INDEX idx_announcement_created_id
    ON notification.announcement (created_at DESC, id DESC);

CREATE TABLE notification.announcement_selected_user (
    announcement_id uuid NOT NULL REFERENCES notification.announcement (id) ON DELETE CASCADE,
    user_id uuid NOT NULL,
    position smallint NOT NULL,
    PRIMARY KEY (announcement_id, user_id)
);

CREATE TABLE notification.announcement_recipient (
    announcement_id uuid NOT NULL REFERENCES notification.announcement (id),
    user_id uuid NOT NULL,
    notification_id uuid NULL,
    PRIMARY KEY (announcement_id, user_id)
);

CREATE INDEX idx_announcement_recipient_pending
    ON notification.announcement_recipient (announcement_id)
    WHERE notification_id IS NULL;

CREATE INDEX idx_announcement_recipient_notification
    ON notification.announcement_recipient (notification_id);

CREATE TABLE notification.push_job (
    id uuid PRIMARY KEY,
    notification_id uuid NOT NULL,
    user_id uuid NOT NULL,
    announcement_id uuid NULL,
    registration_id uuid NOT NULL,
    registration_version int NOT NULL,
    platform text NOT NULL CHECK (platform IN ('IOS', 'ANDROID')),
    status text NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'FAILED')),
    attempts smallint NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    created_at timestamptz NOT NULL,
    deadline_at timestamptz NOT NULL,
    next_attempt_at timestamptz NOT NULL,
    claim_token uuid NULL,
    lease_until timestamptz NULL,
    final_reason text NULL CHECK (final_reason IN (
        'REGISTRATION_CHANGED',
        'REGISTRATION_INACTIVE',
        'SESSION_ENDED',
        'ACCOUNT_INACTIVE',
        'TOKEN_INVALID',
        'CHANNEL_CONFIG',
        'CHANNEL_DISABLED',
        'PAYLOAD_REJECTED',
        'RETRIES_EXHAUSTED',
        'DEADLINE_EXCEEDED')),
    CONSTRAINT chk_push_job_claim_lease CHECK ((claim_token IS NULL) = (lease_until IS NULL)),
    CONSTRAINT chk_push_job_failed_reason CHECK ((status = 'FAILED') = (final_reason IS NOT NULL)),
    CONSTRAINT chk_push_job_claim_only_pending CHECK (status = 'PENDING' OR claim_token IS NULL),
    CONSTRAINT uq_push_job_notif_reg_version UNIQUE (notification_id, registration_id, registration_version)
);

CREATE INDEX idx_push_job_pending_next_attempt
    ON notification.push_job (next_attempt_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_push_job_notification
    ON notification.push_job (notification_id);
