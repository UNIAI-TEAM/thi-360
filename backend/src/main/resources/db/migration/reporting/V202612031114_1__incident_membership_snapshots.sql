-- One completed replay for an exact team selection at a FLOW commit position.
-- A header without member rows is an observed empty set. Incomplete replays write no header.
CREATE TABLE reporting.incident_membership_snapshot (
    id uuid PRIMARY KEY,
    dataset text NOT NULL CHECK (dataset IN ('OFFICIAL','PREVIEW','TEST')),
    team_ids uuid[] NOT NULL CHECK (cardinality(team_ids)>0 AND array_position(team_ids,NULL) IS NULL),
    epoch uuid NOT NULL,
    bootstrap_through bigint NOT NULL CHECK (bootstrap_through>=0),
    source_through bigint NOT NULL CHECK (source_through>=bootstrap_through),
    covered_from timestamptz NOT NULL,
    captured_at timestamptz NOT NULL,
    period_from timestamptz NOT NULL,
    period_until timestamptz NOT NULL,
    -- Membership is observed at the captured cursor. A baseline incident can be older than covered_from.
    CHECK (period_from<period_until AND covered_from<=captured_at AND period_until<=captured_at)
);

CREATE TABLE reporting.incident_membership_snapshot_row (
    snapshot_id uuid NOT NULL REFERENCES reporting.incident_membership_snapshot,
    team_id uuid NOT NULL,
    incident_id uuid NOT NULL,
    PRIMARY KEY(snapshot_id,team_id,incident_id)
);
