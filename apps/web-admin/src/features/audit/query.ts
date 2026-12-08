import type { AuditListQuery } from "@thi360/api-client";
import { vietnamDay } from "../support/filters";

export const fields = [
  "targetType",
  "targetId",
  "targetVersion",
  "actorId",
  "relatedAccountId",
  "orderCode",
  "paymentCode",
  "correlationId",
  "module",
  "action",
  "from",
  "to",
] as const;
export function readFilters(params: URLSearchParams): AuditListQuery | null {
  const q: AuditListQuery = { sort: "occurredAt,desc", size: 20, page: 0 };
  for (const key of fields) {
    const value = params.get(key)?.trim();
    if (value) q[key] = value;
  }
  const actor = params.get("actorType"),
    outcome = params.get("outcome");
  if (actor) {
    if (actor !== "USER" && actor !== "PLATFORM" && actor !== "SYSTEM")
      return null;
    q.actorType = actor;
  }
  if (outcome) {
    if (outcome !== "SUCCESS" && outcome !== "FAILURE") return null;
    q.outcome = outcome;
  }
  for (const key of ["page", "size"] as const) {
    if (!params.has(key)) continue;
    const value = params.get(key)!;
    if (!/^\d+$/.test(value) || !Number.isSafeInteger(+value)) return null;
    q[key] = +value;
  }
  if (q.size! < 1 || q.size! > 100 || q.page! > 2147483647) return null;
  const { from, to } = apiQuery(q);
  if ((q.from && !from) || (q.to && !to)) return null;
  if (from && to && Date.parse(from) > Date.parse(to)) return null;
  return q;
}
/** Date filters stay as typed in the URL; the API receives instants (a date means that whole Vietnam day). */
export function apiQuery(query: AuditListQuery): AuditListQuery {
  return { ...query, from: instant(query.from, false), to: instant(query.to, true) };
}
function instant(value: string | undefined, end: boolean) {
  if (!value) return undefined;
  if (/(Z|[+-]\d\d:\d\d)$/i.test(value)) return Number.isFinite(Date.parse(value)) ? value : undefined;
  return vietnamDay(value, end) ?? undefined;
}
export function listParams(query: AuditListQuery) {
  return new URLSearchParams(
    Object.entries(query).map(([key, value]) => [key, String(value)]),
  );
}
