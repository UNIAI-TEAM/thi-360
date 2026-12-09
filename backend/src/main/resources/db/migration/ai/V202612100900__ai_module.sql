CREATE TABLE ai.config (
    id smallint PRIMARY KEY CHECK (id = 1),
    enabled boolean NOT NULL DEFAULT false,
    version bigint NOT NULL DEFAULT 0,
    updated_by uuid,
    updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO ai.config (id, enabled, version, updated_at)
VALUES (1, false, 0, now())
ON CONFLICT (id) DO NOTHING;

CREATE TABLE ai.connection (
    role text PRIMARY KEY CHECK (role IN ('MAIN', 'VISION', 'STT')),
    enabled boolean NOT NULL DEFAULT false,
    mode text NOT NULL CHECK (mode IN ('OWN', 'SHARED')),
    provider text CHECK (provider IS NULL OR provider IN ('OPENAI', 'ANTHROPIC', 'CUSTOM', 'ELEVENLABS')),
    api_style text CHECK (api_style IS NULL OR api_style IN ('CHAT_COMPLETIONS', 'RESPONSES')),
    base_url text,
    key_enc text,
    key_last4 text,
    model text,
    models jsonb NOT NULL DEFAULT '[]'::jsonb,
    models_loaded_at timestamptz,
    CHECK (role <> 'MAIN' OR mode = 'OWN'),
    CHECK (provider IS DISTINCT FROM 'ELEVENLABS' OR (role = 'STT' AND mode = 'OWN')),
    CHECK (role <> 'STT' OR provider IS DISTINCT FROM 'ANTHROPIC'),
    CHECK (
        api_style IS NULL
        OR (provider IS NOT NULL
            AND (role = 'MAIN' OR (role = 'VISION' AND mode = 'OWN'))
            AND provider IN ('OPENAI', 'CUSTOM'))
    ),
    CHECK (
        mode <> 'SHARED'
        OR (provider IS NULL AND api_style IS NULL AND base_url IS NULL AND key_enc IS NULL AND key_last4 IS NULL)
    )
);

INSERT INTO ai.connection (role, enabled, mode)
VALUES ('MAIN', false, 'OWN'),
       ('VISION', false, 'SHARED'),
       ('STT', false, 'SHARED')
ON CONFLICT (role) DO NOTHING;

CREATE TABLE ai.task (
    id uuid PRIMARY KEY,
    feature text NOT NULL CHECK (feature IN ('EXPLANATION', 'STRENGTH_WEAKNESS', 'IMAGE_DESCRIPTION', 'AUDIO_TRANSCRIPT')),
    result_key text NOT NULL,
    owner_id uuid,
    subject jsonb NOT NULL,
    locale text,
    fingerprint text NOT NULL,
    state text NOT NULL CHECK (state IN ('REQUESTED', 'RUNNING', 'COMPLETED', 'FAILED')),
    failure text CHECK (failure IS NULL OR failure IN ('TIMEOUT', 'PROVIDER_UNAVAILABLE', 'INVALID_RESULT', 'SOURCE_UNAVAILABLE')),
    config_version bigint,
    created_at timestamptz NOT NULL DEFAULT now(),
    started_at timestamptz,
    finished_at timestamptz,
    CHECK ((state = 'FAILED') = (failure IS NOT NULL))
);

CREATE UNIQUE INDEX uq_ai_task_active
    ON ai.task (feature, result_key)
    WHERE state IN ('REQUESTED', 'RUNNING');

CREATE TABLE ai.model_call (
    id uuid PRIMARY KEY,
    task_id uuid REFERENCES ai.task (id),
    usage_feature text NOT NULL CHECK (usage_feature IN ('EXPLANATION', 'ANALYSIS', 'IMAGE_DESCRIPTION', 'AUDIO_TRANSCRIPT', 'CONNECTION_TEST')),
    call_no smallint NOT NULL,
    model_sent text NOT NULL,
    model_returned text,
    input_tokens bigint,
    output_tokens bigint,
    audio_seconds numeric(10, 3),
    audio_duration_unreadable boolean NOT NULL DEFAULT false,
    outcome text CHECK (outcome IS NULL OR outcome IN ('OK', 'TIMEOUT', 'HTTP_5XX', 'HTTP_429', 'HTTP_4XX', 'NO_RESPONSE', 'INVALID_RESULT')),
    http_status int,
    provider_code text,
    sent_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    CHECK ((input_tokens IS NULL) = (output_tokens IS NULL)),
    CHECK (NOT audio_duration_unreadable OR (audio_seconds IS NOT NULL AND audio_seconds = 0))
);

CREATE INDEX idx_ai_model_call_sent_at ON ai.model_call (sent_at);

CREATE TABLE ai.output (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL UNIQUE REFERENCES ai.task (id),
    feature text NOT NULL CHECK (feature IN ('EXPLANATION', 'STRENGTH_WEAKNESS', 'IMAGE_DESCRIPTION', 'AUDIO_TRANSCRIPT')),
    result_key text NOT NULL,
    scope_key text,
    fingerprint text NOT NULL,
    owner_id uuid,
    locale text,
    subject jsonb NOT NULL,
    content jsonb NOT NULL,
    schema_version int NOT NULL,
    prompt_version int NOT NULL,
    cited_items uuid[] NOT NULL DEFAULT '{}',
    published_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_ai_output_published
    ON ai.output (feature, result_key)
    WHERE published_at IS NOT NULL;

CREATE TABLE ai.media_text (
    id uuid PRIMARY KEY,
    asset_id uuid NOT NULL,
    content_digest text NOT NULL,
    kind text NOT NULL CHECK (kind IN ('IMAGE_DESCRIPTION', 'AUDIO_TRANSCRIPT')),
    text text NOT NULL,
    model text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (asset_id, content_digest, kind)
);
