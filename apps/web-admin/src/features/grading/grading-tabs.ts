import { hasPermission } from "@/features/session/permissions";
import type { SessionState } from "@/features/session/session-provider";

export const GRADING_READ_PERMISSIONS = [
  "GRADING.VIEW",
  "GRADING.MODIFY",
  "GRADING.MANAGE",
] as const;

export const GRADING_TABS = [
  { key: "queue", href: "/grading", manageOnly: false },
  { key: "approvals", href: "/grading/approvals", manageOnly: true },
  { key: "appeals", href: "/grading/appeals", manageOnly: true },
  { key: "stats", href: "/grading/stats", manageOnly: true },
  { key: "settings", href: "/grading/settings", manageOnly: true },
] as const;

export type GradingTabKey = (typeof GRADING_TABS)[number]["key"];

export function isPlatformAdminSession(state: SessionState): boolean {
  return state.status === "ready" && state.session.realm === "MASTER";
}

export function canAccessGrading(
  permissions: ReadonlySet<string>,
  isPlatformAdmin = false,
): boolean {
  return isPlatformAdmin || hasPermission(permissions, GRADING_READ_PERMISSIONS);
}

export function canManageGrading(
  permissions: ReadonlySet<string>,
  isPlatformAdmin = false,
): boolean {
  return isPlatformAdmin || permissions.has("GRADING.MANAGE");
}

export function canModifyGrading(
  permissions: ReadonlySet<string>,
  isPlatformAdmin = false,
): boolean {
  return isPlatformAdmin || permissions.has("GRADING.MODIFY");
}

export function getAllowedGradingTabs(
  permissions: ReadonlySet<string>,
  isPlatformAdmin = false,
): GradingTabKey[] {
  if (!canAccessGrading(permissions, isPlatformAdmin)) return [];
  const manage = canManageGrading(permissions, isPlatformAdmin);
  return GRADING_TABS.filter((tab) => !tab.manageOnly || manage).map((tab) => tab.key);
}

export function gradingTabFromPathname(pathname: string): GradingTabKey | null {
  const normalized = pathname.endsWith("/") && pathname.length > 1 ? pathname.slice(0, -1) : pathname;
  const match = GRADING_TABS.find((tab) => tab.href === normalized);
  return match ? match.key : null;
}

export function gradingTabHref(key: GradingTabKey): string {
  return GRADING_TABS.find((tab) => tab.key === key)?.href ?? "/grading";
}
