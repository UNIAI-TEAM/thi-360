import { createLearnerSupportAdapter, SupportHttpError, type components } from "@thi360/api-client";
import { z } from "zod";
import { readCookieValue, XSRF_COOKIE_NAME } from "@thi360/web-kit/client";
import { isSessionLoss } from "@thi360/web-kit/realtime";
import { ApiStatusError, createBrowserApiClient } from "@/lib/api/client";
import { loadSession } from "@/features/session/api";

export class IntakeDenied extends Error {
  constructor(readonly decision: "closed" | "unavailable") { super(decision); }
}
/** The learner started an attempt; support writes wait until it ends. */
export class AttemptActive extends Error {}

export class SessionMarkerRotatedError extends Error {
  constructor() {
    super("Session marker rotated while reading support data");
    this.name = "SessionMarkerRotatedError";
  }
}

async function readForbiddenCode(response: Response): Promise<string | null> {
  try {
    const body = (await response.clone().json()) as { code?: unknown } | null;
    return typeof body?.code === "string" && body.code.length > 0 ? body.code : null;
  } catch {
    return null;
  }
}

export const supportApi = (
  marker: string | null,
  revoke?: () => void,
  beforeWrite?: () => Promise<void>,
  onMarkerRotated?: () => void,
) => {
  const client = createBrowserApiClient();
  function unchangedForWrite() {
    if (sessionMarker() !== marker) { revoke?.(); throw new SupportHttpError(401, undefined); }
  }
  function handleReadMarkerChange(response?: Response) {
    if (sessionMarker() === marker) return;
    if (response) {
      void response.body?.cancel().catch(() => {});
    }
    if (onMarkerRotated) {
      onMarkerRotated();
      throw new SessionMarkerRotatedError();
    }
    revoke?.();
    throw new SupportHttpError(401, undefined);
  }
  client.use({
    async onRequest({ request }) {
      const isRead = request.method === "GET" || request.method === "HEAD";
      if (isRead) {
        handleReadMarkerChange();
        return;
      }
      unchangedForWrite();
      await beforeWrite?.();
      unchangedForWrite();
    },
    async onResponse({ request, response }) {
      const isRead = request.method === "GET" || request.method === "HEAD";
      if (isRead) {
        handleReadMarkerChange(response);
      } else {
        unchangedForWrite();
      }
      if (response.status === 401) {
        revoke?.();
      } else if (response.status === 403) {
        const code = await readForbiddenCode(response);
        if (isSessionLoss({ status: 403, code })) {
          revoke?.();
        }
      }
    },
  });
  return createLearnerSupportAdapter(client);
};
export type SupportApi = ReturnType<typeof supportApi>;
export type Category = components["schemas"]["CreateTicket"]["category"];
const categories = z.enum(["ORDER", "ATTEMPT", "RESULT", "AI", "OTHER"]);
const ids = z.array(z.uuid()).max(3);
const intentSchema = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("ticket"), command: z.object({ requestKey: z.uuid(), category: categories,
    description: z.string().min(1).max(8000), fileIds: ids,
    source: z.object({ kind: categories, id: z.uuid() }).optional(), relatedTicketId: z.uuid().optional() }) }),
  z.object({ kind: z.literal("message"), ticketId: z.uuid(), command: z.object({ messageKey: z.uuid(),
    text: z.string().min(1).max(8000), fileIds: ids }) }),
]);
export type Intent = z.infer<typeof intentSchema>;
const draftSchema = z.object({
  key: z.uuid(), category: categories.optional(), text: z.string().max(8000), source: z.string(),
  files: z.array(z.object({ key: z.uuid(), name: z.string(), fileId: z.uuid().optional(),
    state: z.enum(["PENDING", "READY", "REJECTED", "QUARANTINED", "REVOKED", "UNKNOWN"]) })).max(3),
});
export type Draft = z.infer<typeof draftSchema>;
export function deliver(api: SupportApi, intent: Intent, mode: "submit" | "resume") {
  return intent.kind === "ticket" ? api.createSupportTicket(intent.command, mode)
    : api.addMySupportMessage(intent.ticketId, intent.command, mode);
}
export function isSessionDenial(error: unknown) {
  return isSessionLoss(error);
}
export function supportError(error: unknown) {
  if (error instanceof IntakeDenied) return error.decision === "closed" ? "closed" : "failed";
  if (error instanceof AttemptActive) return "active";
  if (error instanceof SupportHttpError || error instanceof ApiStatusError) {
    switch (error.status) {
      case 401: return "expired";
      case 403: return "closed";
      case 404: return "unavailable";
      case 409: return "conflict";
      case 400: return "invalid";
      case 413: case 415: return "badFile";
    }
  }
  return "failed";
}
export const validFile = (file: Blob) => file.size > 0 && file.size <= 10 * 1024 * 1024 &&
  ["image/png", "image/jpeg", "application/pdf"].includes(file.type);

const prefix = "thi360:support:";
// The rotating cookie only partitions transient browser storage. /me proves ownership.
export function sessionMarker() {
  return readCookieValue(document.cookie, XSRF_COOKIE_NAME);
}
export async function verifyOwner(owner: string, marker: string | null) {
  if (sessionMarker() !== marker) throw new SupportHttpError(401, undefined);
  const session = await loadSession();
  if (session.id !== owner || session.realm !== "APP" || session.access !== "EXAM" || sessionMarker() !== marker)
    throw new SupportHttpError(401, undefined);
}
export async function openJournal(owner: string, marker: string, slot: string) {
  const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(owner + ":" + marker)));
  const key = await crypto.subtle.importKey("raw", hash, "AES-GCM", false, ["encrypt", "decrypt"]);
  const partition = prefix + owner + ":" + Array.from(hash.slice(0, 8), b => b.toString(16).padStart(2, "0")).join("") + ":";
  // Do not persist a decryption key (including its full digest) with the command.
  const name = partition + slot;
  if (sessionMarker() !== marker) throw new SupportHttpError(401, undefined);
  for (const k of Object.keys(sessionStorage)) if (k.startsWith(prefix) && !k.startsWith(partition)) sessionStorage.removeItem(k);
  const fresh = () => { if (sessionMarker() !== marker) throw new SupportHttpError(401, undefined); };
  function record<T>(suffix: string, schema: z.ZodType<T>) {
    const storageKey = name + suffix;
    let revision = 0;
    return {
      async save(value: T) {
        const n = ++revision;
        const iv = crypto.getRandomValues(new Uint8Array(12));
        const bytes = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, new TextEncoder().encode(JSON.stringify(value)));
        fresh();
        if (n === revision) sessionStorage.setItem(storageKey, JSON.stringify([Array.from(iv), Array.from(new Uint8Array(bytes))]));
      },
      async read(): Promise<T | null> {
        fresh();
        const value = sessionStorage.getItem(storageKey);
        if (!value) return null;
        const [iv, bytes] = JSON.parse(value) as [number[], number[]];
        const plaintext = await crypto.subtle.decrypt({ name: "AES-GCM", iv: new Uint8Array(iv) }, key, new Uint8Array(bytes));
        fresh();
        return schema.parse(JSON.parse(new TextDecoder().decode(plaintext)));
      },
      clear() { revision++; sessionStorage.removeItem(storageKey); },
    };
  }
  return { ...record(":sent", intentSchema), draft: record(":draft", draftSchema) };
}
export type Journal = Awaited<ReturnType<typeof openJournal>>;
