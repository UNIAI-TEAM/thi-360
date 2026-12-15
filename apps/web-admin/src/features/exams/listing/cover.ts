import { ExamsApiError } from "../review-api";

export type CoverErrorKey =
  | "type"
  | "tooLarge"
  | "empty"
  | "dimensionsLarge"
  | "corrupt"
  | "forbidden"
  | "generic";

const SERVER_CODES: Readonly<Record<string, CoverErrorKey>> = {
  EMPTY: "empty",
  TOO_LARGE: "tooLarge",
  UNSUPPORTED_TYPE: "type",
  UNREADABLE: "type",
  DIMENSIONS_TOO_LARGE: "dimensionsLarge",
  CORRUPT: "corrupt",
};

export function coverErrorKeyOf(error: unknown): CoverErrorKey {
  if (error instanceof ExamsApiError) {
    if (error.status === 413) return "tooLarge";
    if (error.status === 403) return "forbidden";
    const reason = error.fieldErrors.find((item) => item.field === "file")?.code;
    if (reason && SERVER_CODES[reason]) return SERVER_CODES[reason];
  } else if (typeof error === "object" && error !== null && "status" in error && typeof error.status === "number") {
    if (error.status === 413) return "tooLarge";
    if (error.status === 403) return "forbidden";
    if ("fieldErrors" in error && Array.isArray(error.fieldErrors)) {
      const match = (error.fieldErrors as readonly { field?: string; code?: string }[]).find(
        (item) => item.field === "file",
      )?.code;
      if (match && SERVER_CODES[match]) return SERVER_CODES[match];
    }
  }
  return "generic";
}
