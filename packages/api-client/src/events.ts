import type { ApiClient } from "./index";
import type { PrincipalGuard } from "./principal";

export type SseFrame = {
  event: string;
  key: string | null;
};

export type StreamOpen =
  | { kind: "open"; principal: string; frames: AsyncIterable<SseFrame>; close(): void }
  | { kind: "rejected"; status: number; code: string | null }
  | { kind: "mismatch" };

export interface OpenEventStreamOptions {
  signal?: AbortSignal;
  guard?: PrincipalGuard;
}

export async function openEventStream(
  _client: ApiClient,
  _path: string,
  _options: OpenEventStreamOptions = {},
): Promise<StreamOpen> {
  return { kind: "rejected", status: 0, code: null };
}
