export type AiFailureReason =
  | "TIMEOUT"
  | "PROVIDER_UNAVAILABLE"
  | "INVALID_RESULT"
  | "SOURCE_UNAVAILABLE";

export type AiRefreshAction = "CREATE" | "NONE";

export interface AiOutput<TContent = unknown> {
  id: string;
  createdAt: string;
  content: TContent;
  underReview: boolean;
}

export type AiBlockState<TContent = unknown> =
  | { kind: "Hidden" }
  | { kind: "Creatable" }
  | { kind: "Generating"; previous?: AiOutput<TContent> }
  | { kind: "Failed"; failure: AiFailureReason; previous?: AiOutput<TContent> }
  | { kind: "Ready"; output: AiOutput<TContent> }
  | { kind: "Outdated"; previous: AiOutput<TContent>; refresh: AiRefreshAction }
  | { kind: "Paused" }
  | { kind: "NoBenefit" }
  | { kind: "MediaUnsupported" }
  | { kind: "NotEnoughData"; reasons: readonly string[] };

export function displayedAiOutput<TContent>(state: AiBlockState<TContent>): AiOutput<TContent> | null {
  switch (state.kind) {
    case "Ready":
      return state.output;
    case "Generating":
    case "Failed":
      return state.previous ?? null;
    case "Outdated":
      return state.previous;
    case "Hidden":
    case "Creatable":
    case "Paused":
    case "NoBenefit":
    case "MediaUnsupported":
    case "NotEnoughData":
      return null;
  }
}
