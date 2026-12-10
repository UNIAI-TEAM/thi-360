-- UNI-3194: reporting reads AI and Support metrics directly via module SPIs; drop unused feed/snapshot tables.
DROP TABLE IF EXISTS reporting.metric_coverage;
DROP TABLE IF EXISTS reporting.metric_event_fact;
DROP TABLE IF EXISTS reporting.metric_partition;
DROP TABLE IF EXISTS reporting.incident_membership_snapshot_row;
DROP TABLE IF EXISTS reporting.incident_membership_snapshot;
