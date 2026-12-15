import createClient, { type Client, type ClientOptions } from "openapi-fetch";
import type { components, operations, paths } from "./schema";

export type { components, operations, paths };
export type ApiError = components["schemas"]["ApiError"];
export type FieldError = components["schemas"]["FieldError"];
export type PingResponse = components["schemas"]["PingResponse"];
export type ApiClient = Client<paths>;

function resolveBaseUrl(baseUrl?: string): string {
  if (baseUrl !== undefined) {
    return baseUrl;
  }
  const locationOrigin =
    typeof globalThis.location !== "undefined" ? globalThis.location?.origin : undefined;
  if (locationOrigin && locationOrigin !== "null") {
    return locationOrigin;
  }
  throw new Error(
    "createApiClient requires an explicit baseUrl origin when globalThis.location is unavailable",
  );
}

export function createApiClient(
  baseUrl?: string,
  options?: Omit<ClientOptions, "baseUrl">,
): ApiClient {
  return createClient<paths>({
    ...options,
    baseUrl: resolveBaseUrl(baseUrl),
  });
}

type Schema = components["schemas"];
type TicketCommand = operations["createSupportTicket"]["requestBody"]["content"]["application/json"];
type MessageCommand = operations["addMySupportMessage"]["requestBody"]["content"]["application/json"];
type PageQuery = NonNullable<operations["listMySupportReceipts"]["parameters"]["query"]>;
type TicketQuery = NonNullable<operations["listMySupportTickets"]["parameters"]["query"]>;
type FileMime = keyof operations["putMySupportUpload"]["requestBody"]["content"];

function fileMime(value: string | null): value is FileMime {
  return value === "image/jpeg" || value === "image/png" || value === "application/pdf";
}

type Reply<T> = { response: Response; data?: T; error?: unknown };

function apiError(value: unknown): value is ApiError {
  return typeof value === "object" && value !== null &&
    "code" in value && typeof value.code === "string" &&
    "message" in value && typeof value.message === "string" &&
    "traceId" in value && typeof value.traceId === "string" &&
    "fieldErrors" in value && Array.isArray(value.fieldErrors) &&
    value.fieldErrors.every((f: unknown) => typeof f === "object" && f !== null &&
      "field" in f && typeof f.field === "string" && "code" in f && typeof f.code === "string" &&
      "message" in f && typeof f.message === "string");
}

/** HTTP rejection (including bodyless HEAD); an unrecognized body has no invented API code. */
export class SupportHttpError extends Error {
  constructor(readonly status: number, readonly detail: ApiError | undefined) {
    super(detail?.message ?? `Unexpected support response (HTTP ${status})`);
    this.name = "SupportHttpError";
  }
}

function status(reply: Reply<unknown>, expected: number) {
  if (reply.response.status !== expected || reply.response.redirected) {
    throw new SupportHttpError(reply.response.status, apiError(reply.error) ? reply.error : undefined);
  }
}

function invalid(): never {
  throw new TypeError("Invalid learner support response");
}

async function payload<T>(pending: Promise<Reply<T>>): Promise<NonNullable<T>> {
  const reply = await pending;
  status(reply, 200);
  return reply.data ?? invalid();
}

function issued(value: string | undefined) {
  return typeof value === "string" && value.length > 0 ? value : invalid();
}

function ticketReceipt(row: Schema["TicketReceipt"], key = row.requestKey) {
  if (issued(row.requestKey) !== key) return invalid();
  const { result, requestKey } = row;
  if (result === "RECORDED") {
    return {
      result,
      requestKey,
      ticketId: issued(row.ticketId),
      receivedAt: issued(row.receivedAt),
      ...(row.code ? { code: issued(row.code) } : {}),
    };
  }
  if (result === "NOT_RECORDED" && row.ticketId == null && row.receivedAt == null) {
    return { result, requestKey, ticketId: null, receivedAt: null };
  }
  return invalid();
}

function messageReceipt(row: Schema["MessageReceipt"], id: string, key: string) {
  if (row.messageKey !== key || row.ticketId !== id || !Array.isArray(row.fileIds)) return invalid();
  const { result, messageKey, ticketId } = row;
  if (result === "RECORDED") {
    return { result, messageKey, ticketId, messageId: issued(row.messageId),
      receivedAt: issued(row.receivedAt), fileIds: row.fileIds.map(issued) };
  }
  if (result === "NOT_RECORDED" && row.messageId == null && row.receivedAt == null && !row.fileIds.length) {
    return { result, messageKey, ticketId, messageId: null, receivedAt: null, fileIds: row.fileIds };
  }
  return invalid();
}

function source(row: Schema["SourceRef"]) {
  return {
    kind: category(row.kind),
    id: issued(row.id),
    ...(row.label === undefined ? {} : { label: row.label === null ? null : issued(row.label) }),
  };
}

function category(value: TicketCommand["category"]) {
  switch (value) {
    case "ORDER": case "ATTEMPT": case "RESULT": case "AI": case "OTHER": return value;
    default: return invalid();
  }
}

function ticket(row: Schema["TicketView"]) {
  if (row.state !== "NEW" && row.state !== "IN_PROGRESS" && row.state !== "RESOLVED") return invalid();
  return { ticketId: issued(row.ticketId), category: category(row.category), state: row.state,
    ...(row.code === undefined ? {} : { code: issued(row.code) }),
    ...(row.shortTitle === undefined ? {} : { shortTitle: issued(row.shortTitle) }),
    ...(row.latestVisibleAt === undefined ? {} : { latestVisibleAt: issued(row.latestVisibleAt) }),
    ...(row.publicDeadlineAt === undefined ? {} : {
      publicDeadlineAt: row.publicDeadlineAt === null ? null : issued(row.publicDeadlineAt),
    }),
    receivedAt: issued(row.receivedAt), relatedTicketId: row.relatedTicketId == null ? null : issued(row.relatedTicketId),
    source: row.source == null ? null : source(row.source) };
}

function publicMessage(row: Schema["PublicMessage"]) {
  if ((row.author !== "LEARNER" && row.author !== "STAFF") || "kind" in row || typeof row.text !== "string") return invalid();
  return { messageId: issued(row.messageId), author: row.author, receivedAt: issued(row.receivedAt),
    text: row.text, files: row.files.map(f => ({ id: issued(f.id), name: issued(f.name) })) };
}

function page<T, U>(row: { items: T[]; nextCursor?: string }, project: (item: T) => U) {
  return { items: row.items.map(item => project(item)), nextCursor: row.nextCursor == null ? null : issued(row.nextCursor) };
}

function upload(row: Schema["SupportUploadStatus"]) {
  const { state } = row;
  switch (state) {
    case "PENDING": case "READY": case "REJECTED": case "QUARANTINED": case "REVOKED":
      return { state, fileId: issued(row.fileId) };
    default: return invalid();
  }
}

function fileHeaders(response: Response) {
  const mime = response.headers.get("Content-Type");
  const length = response.headers.get("Content-Length");
  if (!fileMime(mime)) return invalid();
  if (length !== null && (!/^\d+$/.test(length) || !Number.isSafeInteger(Number(length)))) return invalid();
  return { mime, contentLength: length === null ? null : Number(length) };
}

const tickets = "/api/v1/me/support/tickets";
const detail = "/api/v1/me/support/tickets/{id}";
const messages = "/api/v1/me/support/tickets/{id}/messages";
const uploads = "/api/v1/me/support/uploads/{messageKey}/{fileKey}";
const content = "/api/v1/me/support/files/{id}/content";

// A dot segment would be normalized by Request into a different route.
function segment(value: string) {
  if (!value || value === "." || value === "..") throw new TypeError("Invalid support path segment");
  return value;
}

/** Pass the application's authenticated client (including its XSRF middleware).
 * Retain the original command until confirmed. After a lost POST, pass it with "resume":
 * only an explicit NOT_RECORDED permits resubmitting the same intent with the same key.
 */
export function createLearnerSupportAdapter(client: ApiClient) {
  async function getMySupportReceipt(requestKey: string) {
    return ticketReceipt(await payload(client.GET("/api/v1/me/support/receipts/{requestKey}", {
      params: { path: { requestKey: segment(requestKey) } },
    })), requestKey);
  }
  async function getMySupportMessageReceipt(id: string, messageKey: string) {
    return messageReceipt(await payload(client.GET("/api/v1/me/support/tickets/{id}/receipts/{messageKey}", {
      params: { path: { id: segment(id), messageKey: segment(messageKey) } },
    })), id, messageKey);
  }
  return {
    async getMySupportIntakeState(): Promise<Schema["SupportIntakeState"]> {
      const row = await payload(client.GET("/api/v1/me/support/intake-state", { cache: "no-store" }));
      if (typeof row.intakeAllowed !== "boolean") return invalid();
      return { intakeAllowed: row.intakeAllowed };
    },
    async listMySupportTickets(query: TicketQuery = {}) {
      return page(await payload(client.GET(tickets, { params: { query } })), ticket);
    },
    async getMySupportTicket(id: string) {
      const row = await payload(client.GET(detail, { params: { path: { id: segment(id) } } }));
      return row.ticketId === id ? ticket(row) : invalid();
    },
    async listMySupportSources(kind: operations["listMySupportSources"]["parameters"]["query"]["kind"]) {
      return (await payload(client.GET("/api/v1/me/support/sources", { params: { query: { kind } } }))).map(source);
    },
    async createSupportTicket(command: TicketCommand, mode: "submit" | "resume" = "submit") {
      const body = structuredClone(command);
      segment(body.requestKey);
      if (mode === "resume") {
        const receipt = await getMySupportReceipt(body.requestKey);
        if (receipt.result === "RECORDED") return receipt;
      }
      const row = ticketReceipt(await payload(client.POST(tickets, { body })), body.requestKey);
      return row.result === "RECORDED" ? row : invalid();
    },
    async listMySupportReceipts(query: PageQuery = {}) {
      return page(await payload(client.GET("/api/v1/me/support/receipts", { params: { query } })), ticketReceipt);
    },
    getMySupportReceipt,
    async listMySupportMessages(id: string, query: PageQuery = {}) {
      return page(await payload(client.GET(messages, { params: { path: { id: segment(id) }, query } })), publicMessage);
    },
    async addMySupportMessage(id: string, command: MessageCommand, mode: "submit" | "resume" = "submit") {
      const body = structuredClone(command);
      segment(body.messageKey);
      if (mode === "resume") {
        const receipt = await getMySupportMessageReceipt(id, body.messageKey);
        if (receipt.result === "RECORDED") return receipt;
      }
      const row = messageReceipt(await payload(client.POST(messages, { params: { path: { id: segment(id) } }, body })), id, body.messageKey);
      return row.result === "RECORDED" ? row : invalid();
    },
    getMySupportMessageReceipt,
    async putMySupportUpload(messageKey: string, fileKey: string, file: Blob) {
      if (!fileMime(file.type)) throw new TypeError("Unsupported support file MIME type");
      return upload(await payload(client.PUT(uploads, {
        params: { path: { messageKey: segment(messageKey), fileKey: segment(fileKey) } },
        headers: { "Content-Type": file.type },
        // The generator represents binary inputs as strings. Serialize the selected Blob itself.
        body: file as unknown as string, bodySerializer: () => file,
      })));
    },
    async getMySupportUpload(messageKey: string, fileKey: string) {
      return upload(await payload(client.GET(uploads, { params: { path: {
        messageKey: segment(messageKey), fileKey: segment(fileKey),
      } } })));
    },
    async removeMySupportUpload(messageKey: string, fileKey: string) {
      status(await client.DELETE(uploads, { params: { path: {
        messageKey: segment(messageKey), fileKey: segment(fileKey),
      } } }), 204);
    },
    async headMySupportFile(id: string) {
      const reply = await client.HEAD(content, { params: { path: { id: segment(id) } } });
      status(reply, 200);
      return fileHeaders(reply.response);
    },
    async getMySupportFile(id: string) {
      const reply = await client.GET(content, { params: { path: { id: segment(id) } }, parseAs: "blob" });
      status(reply, 200);
      const { contentLength } = fileHeaders(reply.response);
      if (!reply.data?.size || (contentLength !== null && reply.data.size !== contentLength)) return invalid();
      return reply.data;
    },
  };
}

export { listAuditEvents, getAuditTraceEventDetail, openAuditEventChain, AuditHttpError } from "./admin-audit";
export type { AuditListQuery, AuditChainQuery, AuditChain, AuditTerminal } from "./admin-audit";

export * from "./admin-desk";

export * from "./admin-reports";

export * from "./me-profile";

export {
  PRINCIPAL_HEADER_NAME,
  PrincipalMismatchError,
  createPrincipalGuard,
  onPrincipalEpochChange,
  readPrincipalHeader,
  type PrincipalGuard,
  type PrincipalMismatchReason,
} from "./principal";

export {
  openEventStream,
  type OpenEventStreamOptions,
  type SseFrame,
  type StreamOpen,
} from "./events";
