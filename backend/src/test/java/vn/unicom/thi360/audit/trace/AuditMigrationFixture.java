package vn.unicom.thi360.audit.trace;

/** Isolated audit-role databases run all production migrations, not just the audit migrations. */
public final class AuditMigrationFixture {
    private AuditMigrationFixture() {}

    public static String[] applicationSchemas() {
        return new String[] {"shared", "identity", "catalog", "audit", "classroom", "questionbank", "exam",
                "commerce", "attempt", "support", "reporting"};
    }
}
