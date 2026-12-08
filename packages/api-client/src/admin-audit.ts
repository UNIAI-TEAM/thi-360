import type { ApiClient, operations, components } from "./index";

type S = components["schemas"];
export type AuditListQuery = NonNullable<operations["listAuditEvents"]["parameters"]["query"]>;
export type AuditChainQuery = NonNullable<operations["openAuditEventChain"]["parameters"]["query"]>;
type Wire = operations["openAuditEventChain"]["responses"][200]["content"]["application/json"];
type EventId = operations["getAuditTraceEventDetail"]["parameters"]["path"]["id"];

export type AuditTerminal = {
  state: Exclude<NonNullable<S["Unavailable"]["state"]>, "PRESENT">;
};
export type AuditChain =
  | AuditTerminal
  | { branches: AuditChain[] }
  | { state: "PRESENT"; targets: S["Ref"][]; edges: S["Edge"][];
      nextAfter?: string; unavailable?: AuditTerminal[] };

export class AuditHttpError extends Error {
  constructor(readonly status: number, readonly detail?: S["ApiError"]) {
    super(detail?.message ?? "Audit request failed (HTTP " + status + ")");
    this.name = "AuditHttpError";
  }
}

function content<T>(reply: { response: Response; data?: T; error?: S["ApiError"] }): T {
  if (reply.response.status !== 200 || reply.response.redirected) {
    throw new AuditHttpError(reply.response.status, reply.error);
  }
  if (reply.data == null) throw new TypeError("Missing audit response");
  return reply.data;
}

function terminal(row: S["Unavailable"]): AuditTerminal {
  switch (row.state) {
    case "RESTRICTED": case "NOT_APPLICABLE": case "NOT_YET": case "MISSING_SOURCE":
      return { state: row.state };
    default: throw new TypeError("Invalid audit terminal");
  }
}

function chain(row: Wire): AuditChain {
  if (row.state && row.state !== "PRESENT") return terminal(row);
  if (row.state === "PRESENT" && Array.isArray(row.targets) && Array.isArray(row.edges)) {
    return { state: "PRESENT", targets: row.targets, edges: row.edges,
      ...(row.nextAfter === undefined ? {} : { nextAfter: row.nextAfter }),
      ...(row.unavailable === undefined ? {} : { unavailable: row.unavailable.map(terminal) }) };
  }
  if (Array.isArray(row.branches) && row.state === undefined) return { branches: row.branches.map(chain) };
  throw new TypeError("Invalid audit chain response");
}

export async function listAuditEvents(client: ApiClient, query: AuditListQuery = {}): Promise<S["PageResponseAuditEventResponse"]> {
  return content(await client.GET("/api/v1/admin/audit-events", { params: { query } }));
}

export async function getAuditTraceEventDetail(client: ApiClient, id: EventId): Promise<S["AuditEventSummary"]> {
  return content(await client.GET("/api/v1/admin/audit-events/{id}", { params: { path: { id } } }));
}

export async function openAuditEventChain(client: ApiClient, id: EventId, query: AuditChainQuery = {}): Promise<AuditChain> {
  return chain(content(await client.GET("/api/v1/admin/audit-events/{id}/chain", { params: { path: { id }, query } })));
}
