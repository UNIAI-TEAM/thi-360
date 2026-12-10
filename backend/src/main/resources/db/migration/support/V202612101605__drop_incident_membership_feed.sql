-- UNI-3194: reporting reads incidents directly via SupportReportSource SPI; drop unused incident membership feed tables and triggers.
DROP TRIGGER IF EXISTS capture_incident_membership ON support.ticket;
DROP TRIGGER IF EXISTS membership_immutable ON support.incident_membership_fact;
DROP TABLE IF EXISTS support.incident_membership_fact;
DROP TABLE IF EXISTS support.incident_membership_head;
DROP FUNCTION IF EXISTS support.capture_incident_membership();
DROP FUNCTION IF EXISTS support.append_incident_membership(uuid, uuid, bigint, text, uuid, uuid);
DROP FUNCTION IF EXISTS support.reject_membership_rewrite();
