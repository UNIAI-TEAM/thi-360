CREATE TABLE identity.support_group (
    id uuid PRIMARY KEY,
    name_vi text NOT NULL CHECK (char_length(btrim(name_vi)) BETWEEN 1 AND 80),
    name_en text NOT NULL CHECK (char_length(btrim(name_en)) BETWEEN 1 AND 80),
    name_vi_norm text NOT NULL CHECK (btrim(name_vi_norm) <> ''),
    name_en_norm text NOT NULL CHECK (btrim(name_en_norm) <> ''),
    status text NOT NULL CHECK (status IN ('ACTIVE', 'INACTIVE')),
    intake boolean NOT NULL DEFAULT false,
    version int NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid,
    CONSTRAINT uq_support_group_name_vi_norm UNIQUE (name_vi_norm),
    CONSTRAINT uq_support_group_name_en_norm UNIQUE (name_en_norm),
    CHECK (NOT intake OR status = 'ACTIVE')
);

CREATE UNIQUE INDEX uq_support_group_intake
    ON identity.support_group (intake)
    WHERE intake;

INSERT INTO identity.support_group (
    id, name_vi, name_en, name_vi_norm, name_en_norm, status, intake, version, created_at, updated_at
)
VALUES (
    'd15691d1-54c0-42b9-a3e8-dc44167a0d95'::uuid,
    'Tiếp nhận chung',
    'General intake',
    'tiếp nhận chung',
    'general intake',
    'ACTIVE',
    true,
    0,
    now(),
    now()
)
ON CONFLICT (id) DO NOTHING;

WITH referenced AS (
    SELECT group_key::uuid AS id FROM identity.ops_group_grant WHERE kind = 'QUEUE'
    UNION
    SELECT queue_id AS id FROM support.ticket
    UNION
    SELECT queue_id AS id FROM support.incident
    UNION
    SELECT queue_id AS id FROM support.workflow_change
),
missing AS (
    SELECT r.id, row_number() OVER (ORDER BY r.id) AS seq
    FROM referenced r
    WHERE NOT EXISTS (SELECT 1 FROM identity.support_group sg WHERE sg.id = r.id)
)
INSERT INTO identity.support_group (
    id, name_vi, name_en, name_vi_norm, name_en_norm, status, intake, version, created_at, updated_at
)
SELECT
    m.id,
    'Nhóm cũ ' || m.seq,
    'Legacy group ' || m.seq,
    'nhóm cũ ' || m.seq,
    'legacy group ' || m.seq,
    'INACTIVE',
    false,
    0,
    now(),
    now()
FROM missing m
ON CONFLICT (id) DO NOTHING;
