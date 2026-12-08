CREATE TABLE support.evidence (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL,
    intent_key varchar(128) NOT NULL,
    file_key varchar(128) NOT NULL,
    digest bytea NOT NULL CHECK (octet_length(digest) = 32),
    media_type text NOT NULL CHECK (media_type IN ('image/png','image/jpeg','application/pdf')),
    byte_count integer NOT NULL CHECK (byte_count BETWEEN 1 AND 10485760),
    received_at timestamptz NOT NULL,
    state text NOT NULL CHECK (state IN ('PENDING','READY','REJECTED','QUARANTINED','REVOKED')),
    message_id uuid REFERENCES support.message(id),
    version bigint NOT NULL DEFAULT 0,
    UNIQUE (owner_id,intent_key,file_key)
);
CREATE INDEX evidence_bound ON support.evidence(message_id) WHERE message_id IS NOT NULL;
CREATE TABLE support.evidence_erasure (
    file_id uuid PRIMARY KEY REFERENCES support.evidence(id)
);
CREATE TABLE support.evidence_hold (
    file_id uuid PRIMARY KEY REFERENCES support.evidence(id),
    case_id uuid NOT NULL,
    basis varchar(120) NOT NULL CHECK (btrim(basis) <> ''),
    responsible_id uuid NOT NULL,
    review_at timestamptz NOT NULL
);
CREATE FUNCTION support.evidence_due(received timestamptz, closed timestamptz, attached boolean)
RETURNS timestamptz LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE WHEN NOT attached THEN received + interval '24 hours'
        WHEN closed < received + interval '2160 hours' THEN closed + interval '2160 hours'
        ELSE received + interval '2160 hours' END
$$;
