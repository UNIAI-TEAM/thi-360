CREATE INDEX IF NOT EXISTS idx_audit_event_target_lower
    ON audit.audit_event (lower(target_type), target_id, occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_event_action_lower
    ON audit.audit_event (lower(action), occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_event_module_lower
    ON audit.audit_event (lower(module), occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_event_archive_target_lower
    ON audit.audit_event_archive (lower(target_type), target_id, occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_event_archive_action_lower
    ON audit.audit_event_archive (lower(action), occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_event_archive_module_lower
    ON audit.audit_event_archive (lower(module), occurred_at DESC);
