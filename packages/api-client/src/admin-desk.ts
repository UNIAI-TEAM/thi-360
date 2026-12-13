import type { ApiClient, components, operations } from "./index";
import { PRINCIPAL_HEADER_NAME } from "./principal";
type S = components["schemas"];
type Query<K extends keyof operations> = NonNullable<operations[K]["parameters"]["query"]>;
const init = { cache: "no-store", redirect: "error" } as const;
const filePath = "/api/v1/admin/support/files/{id}/content";
const maxFile = 10 * 1024 * 1024;
const maxErrorEnvelope = 16 * 1024;
export class DeskHttpError extends Error {
  constructor(readonly status: number, readonly code?: string) {
    super("Support desk request failed (HTTP " + status + ")");
    this.name = "DeskHttpError";
  }
}
function check(r: { response: Response; error?: unknown }, expected: number) {
  if (r.response.status === expected && !r.response.redirected) return;
  const e = r.error;
  const code =
    r.response.status >= 400 &&
    r.response.status < 500 &&
    typeof e === "object" &&
    e !== null &&
    "code" in e &&
    typeof e.code === "string" &&
    e.code.length > 0
      ? e.code
      : undefined;
  throw new DeskHttpError(r.response.status, code);
}
function data<T>(r: {response: Response; data?: T; error?: unknown}) {
  check(r, 200);
  if (r.data == null) throw new TypeError("Missing desk response");
  return r.data;
}
function segment(id: string) {
  if (!/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(id)) throw new TypeError("Invalid resource identifier");
  return id;
}
function version(n: number) {
  if (!Number.isSafeInteger(n) || n < 0) throw new TypeError("Invalid expectedVersion");
  return n;
}
const deskChannels = ["WEB", "ANDROID", "IOS", "SYSTEM"] as const;
function deskChannel(v: S["DeskTicket"]["channel"]) {
  return deskChannels.find(c => c === v);
}
function deskTicket(t: S["DeskTicket"], id?: string) {
  if (!t.ticket || !t.ticket.ticketId || (id && id !== t.ticket.ticketId) || t.version === undefined) throw new TypeError("Invalid desk ticket");
  const { ticketId, receivedAt, state, category, code } = t.ticket;
  const channel = deskChannel(t.channel);
  const target = t.destination;
  const destination = id && target?.key && (target.kind === "ORDER" || target.kind === "ATTEMPT" || target.kind === "AI_OUTPUT")
    ? {
        kind: target.kind,
        key: target.key,
        ...(target.label ? { label: target.label } : {}),
        ...(target.kind === "ORDER" && target.grantClock ? { grantClock: target.grantClock } : {}),
      }
    : undefined;
  const conflict = t.questionConflict;
  const questionConflict = conflict?.questionId && conflict.outputId && typeof conflict.description === "string"
    ? {
        questionId: conflict.questionId,
        versionNo: conflict.versionNo,
        description: conflict.description,
        reportCount: conflict.reportCount,
        outputId: conflict.outputId,
      }
    : undefined;
  const assignee =
    t.assignee?.id && (t.assignee.realm === "APP" || t.assignee.realm === "MASTER")
      ? {
          realm: t.assignee.realm,
          id: t.assignee.id,
          ...(t.assignee.displayName ? { displayName: t.assignee.displayName } : {}),
          ...(t.assignee.username ? { username: t.assignee.username } : {}),
        }
      : undefined;
  const incident =
    t.incident?.incidentId && t.incident.code && t.incident.title
      ? { incidentId: t.incident.incidentId, code: t.incident.code, title: t.incident.title }
      : undefined;
  return {
    ownerId: t.ownerId,
    queueId: t.queueId,
    version: version(t.version),
    ...(channel ? { channel } : {}),
    ...(destination ? { destination } : {}),
    ...(questionConflict ? { questionConflict } : {}),
    ...(t.ownerName ? { ownerName: t.ownerName } : {}),
    ...(t.ownerUsername ? { ownerUsername: t.ownerUsername } : {}),
    ...(t.ownerEmailMasked ? { ownerEmailMasked: t.ownerEmailMasked } : {}),
    ...(assignee ? { assignee } : {}),
    ...(t.summary ? { summary: t.summary } : {}),
    ...(t.responseDueAt ? { responseDueAt: t.responseDueAt } : {}),
    ...(incident ? { incident } : {}),
    ...(t.queueCode ? { queueCode: t.queueCode } : {}),
    ...(typeof t.defaultIntakeQueue === "boolean" ? { defaultIntakeQueue: t.defaultIntakeQueue } : {}),
    ticket: { ticketId, receivedAt, state, category, ...(code ? { code } : {}) },
  };
}
export type DeskAiSource = Omit<S["AiSource"], "content" | "subject"> & {
  outputId: string;
  content?: Record<string, unknown>;
  subject?: Record<string, unknown>;
};
type StaffDraft = Omit<S["StaffMessage"], "text">;
export type DeskPublicReply = StaffDraft & { publicText: string };
export type DeskInternalNote = StaffDraft & { internalText: string };
function receipt(r: S["MessageReceipt"], id: string, key: string) {
  if (r.ticketId !== id || r.messageKey !== key || !Array.isArray(r.fileIds) ||
      (r.result !== "RECORDED" && r.result !== "NOT_RECORDED") ||
      (r.result === "RECORDED" && !r.messageId)) throw new TypeError("Invalid staff message receipt");
  return r;
}
function applied(r: S["Applied"]) {
  if (!r.transitionId || r.version == null) throw new TypeError("Invalid workflow acknowledgement");
  return {transitionId: r.transitionId, version: version(r.version)};
}
function createBoundedErrorCodeStream(
  source: ReadableStream<Uint8Array>,
  maxBytes: number,
  skipBody: boolean,
): ReadableStream<Uint8Array> {
  let reader: ReadableStreamDefaultReader<Uint8Array> | null = null;
  let cancelled = false;
  let cancelPromise: Promise<void> | null = null;

  const releaseReader = (expected?: ReadableStreamDefaultReader<Uint8Array>): void => {
    const active = reader;
    if (!active || (expected !== undefined && active !== expected)) {
      return;
    }
    reader = null;
    try {
      active.releaseLock();
    } catch {
      // already released
    }
  };

  const cancelSource = (reason?: unknown): Promise<void> => {
    if (cancelPromise) return cancelPromise;
    cancelPromise = (async () => {
      const active = reader;
      if (active) {
        reader = null;
        try {
          await active.cancel(reason);
        } catch {
          // stream already closed or errored
        } finally {
          try {
            active.releaseLock();
          } catch {
            // already released
          }
        }
      } else if (!source.locked) {
        await source.cancel(reason).catch(() => {});
      }
    })();
    return cancelPromise;
  };

  return new ReadableStream<Uint8Array>(
    {
      async pull(controller) {
        if (cancelled) return;
        if (skipBody) {
          await cancelSource();
          if (!cancelled) {
            controller.close();
          }
          return;
        }
        const active = source.getReader();
        reader = active;
        const chunks: Uint8Array[] = [];
        let total = 0;
        for (;;) {
          let chunk: ReadableStreamReadResult<Uint8Array>;
          try {
            chunk = await active.read();
          } catch (error) {
            if (cancelled) return;
            releaseReader(active);
            controller.error(error);
            return;
          }
          if (cancelled) return;
          if (chunk.done) break;
          total += chunk.value.byteLength;
          if (total > maxBytes) {
            await cancelSource();
            if (!cancelled) {
              controller.close();
            }
            return;
          }
          chunks.push(chunk.value);
        }
        releaseReader(active);
        if (total > 0) {
          const combined = new Uint8Array(total);
          let offset = 0;
          for (const chunk of chunks) {
            combined.set(chunk, offset);
            offset += chunk.byteLength;
          }
          try {
            const parsed: unknown = JSON.parse(new TextDecoder("utf-8").decode(combined));
            if (
              typeof parsed === "object" &&
              parsed !== null &&
              "code" in parsed &&
              typeof parsed.code === "string" &&
              parsed.code.length > 0
            ) {
              controller.enqueue(new TextEncoder().encode(JSON.stringify({ code: parsed.code })));
            }
          } catch {
            // Non-JSON rejection body carries no API error code.
          }
        }
        if (!cancelled) {
          controller.close();
        }
      },
      async cancel(reason) {
        cancelled = true;
        await cancelSource(reason);
      },
    },
    { highWaterMark: 0 },
  );
}
const guarded = new WeakSet<ApiClient>();
function guardFile(c: ApiClient) {
  if (guarded.has(c)) return;
  // Filter rejection bodies lazily so header-level middlewares (e.g. PrincipalGuard) run before any read.
  c.use({
    onResponse({ schemaPath, options, response }) {
      if (schemaPath !== filePath || options.parseAs !== "stream" || response.ok) return;
      const headers = new Headers();
      const principal = response.headers.get(PRINCIPAL_HEADER_NAME);
      if (principal !== null) {
        headers.set(PRINCIPAL_HEADER_NAME, principal);
      }
      if (!response.body) {
        return new Response(null, { status: response.status, headers });
      }
      const rawLength = response.headers.get("content-length");
      const declaredLength = rawLength && /^\d+$/.test(rawLength) ? Number(rawLength) : null;
      const skipBody =
        response.status < 400 ||
        response.status >= 500 ||
        (declaredLength !== null && declaredLength > maxErrorEnvelope);
      if (!skipBody) {
        headers.set("content-type", "application/json");
      }
      return new Response(
        createBoundedErrorCodeStream(response.body, maxErrorEnvelope, skipBody),
        { status: response.status, headers },
      );
    },
  });
  guarded.add(c);
}
export async function getDeskSupportFile(c: ApiClient, id: string): Promise<Blob> {
  guardFile(c);
  const r = await c.GET(filePath, {...init, params:{path:{id:segment(id)}}, parseAs:"stream"});
  if (r.response.status !== 200 || r.response.redirected) {
    if (r.response.ok) await r.response.body?.cancel();
    check(r,200);
  }
  const h=r.response.headers, mime=h.get("content-type")?.split(";")[0]?.trim(), raw=h.get("content-length"), size=Number(raw);
  if (!r.response.body || !mime || !["image/jpeg","image/png","application/pdf"].includes(mime) ||
      h.get("content-disposition") !== "attachment" || h.get("x-content-type-options") !== "nosniff" ||
      !raw || !/^\d+$/.test(raw) || size < 1 || size > maxFile) {
    await r.response.body?.cancel(); throw new TypeError("Invalid evidence headers");
  }
  const reader=r.response.body.getReader(), parts:ArrayBuffer[]=[];
  let seen=0;
  try {
    for (;;) {
      const {done,value}=await reader.read(); if (done) break;
      seen+=value.byteLength;
      if (seen>size) { await reader.cancel(); throw new TypeError("Evidence exceeds declared size"); }
      parts.push(new Uint8Array(value).buffer);
    }
  } finally {reader.releaseLock();}
  if (seen!==size) throw new TypeError("Incomplete evidence");
  return new Blob(parts,{type:mime});
}

export async function listSupportIncidentQueues(c: ApiClient) {
  const r = data(await c.GET("/api/v1/admin/support/incidents/queues", { ...init }));
  return r;
}

export async function listSupportIncidentScopeOptions(
  c: ApiClient,
  query: Query<"listSupportIncidentScopeOptions"> = {},
) {
  const r = data(
    await c.GET("/api/v1/admin/support/incidents/scope-options", { ...init, params: { query } }),
  );
  return r;
}

export async function listSupportIncidents(c: ApiClient, query: Query<"listSupportIncidents"> = {}) {
  const r = data(await c.GET("/api/v1/admin/support/incidents", { ...init, params: { query } }));
  return r;
}

export async function createSupportIncident(c: ApiClient, command: S["NewIncident"]) {
  const r = data(await c.POST("/api/v1/admin/support/incidents", { ...init, body: {
    queueId: command.queueId,
    title: command.title,
    ...(command.lostAt ? { lostAt: command.lostAt } : {}),
    ...(command.restoredAt ? { restoredAt: command.restoredAt } : {}),
    ...(command.scopeIds ? { scopeIds: command.scopeIds } : {}),
  } }));
  return r;
}

export async function getSupportIncident(c: ApiClient, id: string) {
  const r = data(await c.GET("/api/v1/admin/support/incidents/{id}", { ...init, params: { path: { id: segment(id) } } }));
  return r;
}

export async function updateSupportIncident(c: ApiClient, id: string, command: S["UpdateIncident"]) {
  const r = data(
    await c.PATCH("/api/v1/admin/support/incidents/{id}", {
      ...init,
      params: { path: { id: segment(id) } },
      body: {
        expectedRevision: version(command.expectedRevision),
        title: command.title,
        lostAt: command.lostAt,
        restoredAt: command.restoredAt,
        scopeIds: command.scopeIds,
      },
    }),
  );
  return r;
}

export async function setSupportIncidentPlatformFault(
  c: ApiClient,
  id: string,
  command: S["SetPlatformFault"],
) {
  const r = data(
    await c.POST("/api/v1/admin/support/incidents/{id}/platform-fault", {
      ...init,
      params: { path: { id: segment(id) } },
      body: {
        expectedRevision: version(command.expectedRevision),
        confirmed: command.confirmed,
        ...(command.note ? { note: command.note } : {}),
      },
    }),
  );
  return r;
}

export async function updateSupportIncidentStatus(
  c: ApiClient,
  id: string,
  command: S["UpdateIncidentStatus"],
) {
  const r = data(
    await c.POST("/api/v1/admin/support/incidents/{id}/status", {
      ...init,
      params: { path: { id: segment(id) } },
      body: {
        expectedRevision: version(command.expectedRevision),
        status: command.status,
        ...(command.note ? { note: command.note } : {}),
      },
    }),
  );
  return r;
}

export async function assessIncidentOutageEntitlements(
  c: ApiClient,
  id: string,
  expectedRevision: number,
) {
  const r = data(
    await c.POST("/api/v1/admin/support/incidents/{id}/outage-assessments", {
      ...init,
      params: { path: { id: segment(id) } },
      body: { expectedRevision: version(expectedRevision) },
    }),
  );
  return r;
}

export async function listSupportQueue(c: ApiClient, query: Query<"listSupportQueue"> = {}) {
  const r = data(await c.GET("/api/v1/admin/support/tickets", { ...init, params: { query } }));
  return { items: r.items.map(t => deskTicket(t)), nextCursor: r.nextCursor };
}

export async function searchSupportQueue(c: ApiClient, query: Query<"searchSupportQueue">) {
  if (query.filterVersion !== 1) throw new TypeError("Unsupported queue filter version");
  const r = data(await c.GET("/api/v1/admin/support/tickets/search", { ...init, params: { query } }));
  return r;
}

export async function getSupportDeskTicket(c: ApiClient, id: string) {
  const r = data(await c.GET("/api/v1/admin/support/tickets/{id}", { ...init, params: { path: { id: segment(id) } } }));
  return deskTicket(r, id);
}

export async function getSupportDeskAiSource(c: ApiClient, id: string): Promise<DeskAiSource> {
  const r = data(await c.GET("/api/v1/admin/support/tickets/{id}/ai-source", { ...init, params: { path: { id: segment(id) } } }));
  if (!r.outputId) throw new TypeError("Invalid AI source");
  return r as unknown as DeskAiSource;
}

export async function assignSupportTicket(c: ApiClient, id: string, command: S["Assign"]) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/assignments", { ...init, params: { path: { id: segment(id) } }, body: {
    expectedVersion: version(command.expectedVersion),
    recipient: command.recipient && { realm: command.recipient.realm, id: command.recipient.id },
  } }));
  return applied(r);
}

export async function recordChannelReceiptSupportTicket(c: ApiClient, id: string, command: S["ChannelReceipt"]) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/channel-receipts", { ...init, params: { path: { id: segment(id) } }, body: {
    channel: command.channel,
    expectedVersion: version(command.expectedVersion),
    receivedAt: command.receivedAt,
    sourceReference: command.sourceReference,
  } }));
  return applied(r);
}

export async function closeSupportTicket(c: ApiClient, id: string, command: S["Close"]) {
  if (!command.conclusion.trim() || !command.publicResponse.trim()) throw new TypeError("Closure requires both texts");
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/closure", { ...init, params: { path: { id: segment(id) } }, body: {
    conclusion: command.conclusion,
    expectedVersion: version(command.expectedVersion),
    publicResponse: command.publicResponse,
  } }));
  return applied(r);
}

export async function getSupportTicketHistory(c: ApiClient, id: string, query: Query<"getSupportTicketHistory"> = {}) {
  const r = data(await c.GET("/api/v1/admin/support/tickets/{id}/history", { ...init, params: { path: { id: segment(id) }, query } }));
  return r;
}

export async function listSupportTicketAssignees(
  c: ApiClient,
  id: string,
  query: Query<"listSupportTicketAssignees"> = {},
) {
  const r = data(
    await c.GET("/api/v1/admin/support/tickets/{id}/assignees", {
      ...init,
      params: { path: { id: segment(id) }, query },
    }),
  );
  return r;
}

export async function listSupportTransferQueues(c: ApiClient, id: string) {
  const r = data(
    await c.GET("/api/v1/admin/support/tickets/{id}/transfer-queues", {
      ...init,
      params: { path: { id: segment(id) } },
    }),
  );
  return r;
}

export async function linkSupportTicket(c: ApiClient, id: string, command: S["Link"]) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/incident-links", { ...init, params: { path: { id: segment(id) } }, body: {
    action: command.action,
    expectedVersion: version(command.expectedVersion),
    incidentId: command.incidentId,
    reason: command.reason,
  } }));
  return applied(r);
}

export async function investigateSupportTicket(c: ApiClient, id: string, command: S["Investigation"]) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/investigations", { ...init, params: { path: { id: segment(id) } }, body: {
    basis: command.basis,
    expectedVersion: version(command.expectedVersion),
  } }));
  return applied(r);
}

export async function listSupportDeskMessages(c: ApiClient, id: string, query: Query<"listSupportDeskMessages"> = {}) {
  const r = data(await c.GET("/api/v1/admin/support/tickets/{id}/messages", { ...init, params: { path: { id: segment(id) }, query } }));
  const publicMessages: S["DeskMessage"][] = [], internalNotes: S["DeskMessage"][] = [];
  for (const m of r.items) {
    switch (m.kind) {
      case "NOTE": internalNotes.push(m); break;
      case "INITIAL": case "SUPPLEMENT": case "REPLY": case "CONCLUSION": publicMessages.push(m); break;
      default: throw new TypeError("Unknown staff message kind");
    }
  }
  return { publicMessages, internalNotes, nextCursor: r.nextCursor };
}

export async function addInternalSupportNote(c: ApiClient, id: string, command: DeskInternalNote) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/notes", { ...init, params: { path: { id: segment(id) } }, body: {
    expectedVersion: version(command.expectedVersion),
    fileIds: command.fileIds,
    messageKey: command.messageKey,
    text: command.internalText,
  } }));
  return receipt(r, id, command.messageKey);
}

export async function getRefundCorrespondenceClock(c: ApiClient, id: string) {
  const r = data(await c.GET("/api/v1/admin/support/tickets/{id}/refund-clock", { ...init, params: { path: { id: segment(id) } } }));
  return r;
}

export async function attestRefundCorrespondence(c: ApiClient, id: string, command: S["RefundClockStamp"]) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/refund-clock/evidence", { ...init, params: { path: { id: segment(id) } }, body: {
    effectiveAt: command.effectiveAt,
    emailFields: command.emailFields,
    evidenceId: command.evidenceId,
    expectedVersion: version(command.expectedVersion),
    kind: command.kind,
    relatedEmail: command.relatedEmail,
  } }));
  return applied(r);
}

export async function replyToSupportTicket(c: ApiClient, id: string, command: DeskPublicReply) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/replies", { ...init, params: { path: { id: segment(id) } }, body: {
    expectedVersion: version(command.expectedVersion),
    fileIds: command.fileIds,
    messageKey: command.messageKey,
    text: command.publicText,
  } }));
  return receipt(r, id, command.messageKey);
}

export async function recordSupportTechnicalResponse(c: ApiClient, id: string, command: S["TechnicalResponse"]) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/technical-responses", { ...init, params: { path: { id: segment(id) } }, body: {
    expectedVersion: version(command.expectedVersion),
    receiptId: command.receiptId,
    respondedAt: command.respondedAt,
    sourceReference: command.sourceReference,
  } }));
  return applied(r);
}

export async function transferSupportTicket(c: ApiClient, id: string, command: S["Transfer"]) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{id}/transfers", { ...init, params: { path: { id: segment(id) } }, body: {
    destinationQueueId: command.destinationQueueId,
    expectedVersion: version(command.expectedVersion),
    reason: command.reason,
    recipient: command.recipient && { realm: command.recipient.realm, id: command.recipient.id },
  } }));
  return applied(r);
}

export async function quarantineSupportMessage(c: ApiClient, ticket: string, message: string) {
  check(await c.POST("/api/v1/admin/support/tickets/{ticket}/messages/{message}/quarantine", { ...init, params: { path: { ticket: segment(ticket), message: segment(message) } } }), 204);
}

export async function listTicketOutageGrants(c: ApiClient, ticket: string) {
  const r = data(
    await c.GET("/api/v1/admin/support/tickets/{ticket}/outage-assessment/grants", {
      ...init,
      params: { path: { ticket: segment(ticket) } },
    }),
  );
  return {
    ...(r.incidentId ? { incidentId: r.incidentId } : {}),
    ...(r.incidentCode ? { incidentCode: r.incidentCode } : {}),
    ...(r.incidentTitle ? { incidentTitle: r.incidentTitle } : {}),
    ...(r.incidentStatus ? { incidentStatus: r.incidentStatus } : {}),
    ...(r.incidentCreatedAt ? { incidentCreatedAt: r.incidentCreatedAt } : {}),
    ...(r.incidentLostAt ? { incidentLostAt: r.incidentLostAt } : {}),
    ...(r.incidentRestoredAt ? { incidentRestoredAt: r.incidentRestoredAt } : {}),
    ...(typeof r.incidentPlatformFaultConfirmed === "boolean"
      ? { incidentPlatformFaultConfirmed: r.incidentPlatformFaultConfirmed }
      : {}),
    ...(r.incidentPlatformFaultConfirmedAt
      ? { incidentPlatformFaultConfirmedAt: r.incidentPlatformFaultConfirmedAt }
      : {}),
    ...(typeof r.incidentScopeCount === "number"
      ? { incidentScopeCount: r.incidentScopeCount }
      : {}),
    grants: r.grants ?? [],
  };
}

export async function assessTicketOutageEntitlement(c: ApiClient, ticket: string, incident: string,
  grant: string, expectedVersion: number) {
  const r = data(await c.POST("/api/v1/admin/support/tickets/{ticket}/incidents/{incident}/grants/{grant}/outage-assessment",
    { ...init, params: { path: { ticket: segment(ticket), incident: segment(incident), grant: segment(grant) } },
      body: { expectedVersion: version(expectedVersion) } }));
  if (!r.transitionId || r.ticketVersion !== expectedVersion + 1 || !r.decision?.status || !r.decision.reason)
    throw new TypeError("Invalid outage assessment receipt");
  return r;
}
