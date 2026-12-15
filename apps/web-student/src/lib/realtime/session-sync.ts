export const STUDENT_EVENTS_PATH = "/api/v1/me/events";
export const STUDENT_SESSION_CHANNEL_NAME = "thi360-student-session";

export type StudentSessionSyncEvent =
  | { readonly type: "session-opened"; readonly sessionEventId: string }
  | { readonly type: "session-logged-out" };

type SessionEventListener = (event: StudentSessionSyncEvent) => void;

const localListeners = new Set<SessionEventListener>();
let seq = 0;

function generateEventId(): string {
  if (typeof globalThis.crypto?.randomUUID === "function") {
    return globalThis.crypto.randomUUID();
  }
  seq += 1;
  return `ss-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}-${seq}`;
}

const TAB_ID = generateEventId();

type WireSessionSyncMessage = StudentSessionSyncEvent & { readonly senderTabId?: string };

function broadcastEvent(event: StudentSessionSyncEvent): void {
  if (typeof globalThis.BroadcastChannel !== "function") return;
  try {
    const channel = new globalThis.BroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    const wire: WireSessionSyncMessage = { ...event, senderTabId: TAB_ID };
    channel.postMessage(wire);
    channel.close();
  } catch {
    // Ignore BroadcastChannel unavailability in restricted browser contexts.
  }
}

function emitLocal(event: StudentSessionSyncEvent): void {
  for (const listener of Array.from(localListeners)) {
    listener(event);
  }
}

export function notifyStudentSessionOpened(sessionEventId = generateEventId()): string {
  const event: StudentSessionSyncEvent = { type: "session-opened", sessionEventId };
  broadcastEvent(event);
  emitLocal(event);
  return sessionEventId;
}

export function notifyStudentSessionLoggedOut(): void {
  const event: StudentSessionSyncEvent = { type: "session-logged-out" };
  broadcastEvent(event);
  emitLocal(event);
}

function isStudentSessionSyncEvent(value: unknown): value is WireSessionSyncMessage {
  if (typeof value !== "object" || value === null || !("type" in value)) return false;
  if (value.type === "session-logged-out") return true;
  return (
    value.type === "session-opened" &&
    "sessionEventId" in value &&
    typeof value.sessionEventId === "string" &&
    value.sessionEventId.length > 0
  );
}

export function subscribeStudentSessionEvents(listener: SessionEventListener): () => void {
  localListeners.add(listener);
  let channel: BroadcastChannel | null = null;
  const onMessage = (message: MessageEvent) => {
    if (!isStudentSessionSyncEvent(message.data)) return;
    if (message.data.senderTabId === TAB_ID) return;
    listener(
      message.data.type === "session-opened"
        ? { type: "session-opened", sessionEventId: message.data.sessionEventId }
        : { type: "session-logged-out" },
    );
  };
  if (typeof globalThis.BroadcastChannel === "function") {
    try {
      channel = new globalThis.BroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
      channel.addEventListener("message", onMessage);
    } catch {
      channel = null;
    }
  }
  return () => {
    localListeners.delete(listener);
    if (channel) {
      channel.removeEventListener("message", onMessage);
      channel.close();
    }
  };
}
