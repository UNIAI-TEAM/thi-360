CREATE TABLE support.ticket (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL,
    request_key varchar(128) NOT NULL,
    fingerprint bytea NOT NULL,
    queue_id uuid NOT NULL,
    category text NOT NULL CHECK (category IN ('ORDER','ATTEMPT','RESULT','AI','OTHER')),
    channel text NOT NULL CHECK (channel IN ('WEB','ANDROID','IOS')),
    app_version varchar(80),
    source_id uuid,
    related_id uuid,
    state text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW','IN_PROGRESS','RESOLVED')),
    version bigint NOT NULL DEFAULT 0,
    received_at timestamptz NOT NULL,
    closed_at timestamptz,
    UNIQUE(owner_id,request_key),
    UNIQUE(owner_id,id),
    FOREIGN KEY(owner_id,related_id) REFERENCES support.ticket(owner_id,id),
    CHECK ((state='RESOLVED') = (closed_at IS NOT NULL))
);
CREATE INDEX ticket_by_owner ON support.ticket(owner_id,received_at DESC,id DESC);
CREATE INDEX ticket_by_queue ON support.ticket(queue_id,received_at DESC,id DESC);

CREATE TABLE support.message (
    id uuid PRIMARY KEY,
    ticket_id uuid NOT NULL REFERENCES support.ticket(id),
    author_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('INITIAL','SUPPLEMENT','REPLY','NOTE','CONCLUSION')),
    message_key varchar(128) NOT NULL,
    fingerprint bytea NOT NULL,
    body text,
    hidden boolean NOT NULL DEFAULT false,
    received_at timestamptz NOT NULL,
    UNIQUE(ticket_id,author_id,message_key)
);
CREATE UNIQUE INDEX ticket_initial_message ON support.message(ticket_id) WHERE kind='INITIAL';
CREATE INDEX ticket_messages ON support.message(ticket_id,received_at DESC,id DESC);

CREATE TABLE support.message_file (
    message_id uuid NOT NULL REFERENCES support.message(id),
    file_id uuid NOT NULL UNIQUE,
    PRIMARY KEY(message_id,file_id)
);
