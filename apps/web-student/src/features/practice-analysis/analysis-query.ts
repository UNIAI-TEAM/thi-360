import { isUuid } from "@/features/attempt-result/format";
import type { AnalysisRange, PracticeAnalysisSubjectOption } from "./api";

export const ANALYSIS_RANGES: readonly AnalysisRange[] = ["D30", "D90", "ALL"] as const;
export const DEFAULT_ANALYSIS_RANGE: AnalysisRange = "D90";

export interface AnalysisFilterState {
  kind: string;
  subject: string;
  range: AnalysisRange;
}

export function isAnalysisRange(value: string | null | undefined): value is AnalysisRange {
  return value === "D30" || value === "D90" || value === "ALL";
}

export function parseAnalysisSearchParams(searchParams: URLSearchParams): AnalysisFilterState {
  const kindRaw = searchParams.get("kind")?.trim().toUpperCase() ?? "";
  const subjectRaw = (searchParams.get("subject") ?? searchParams.get("subjectItemId") ?? "").trim();
  const rangeRaw = searchParams.get("range")?.trim().toUpperCase() ?? "";
  return {
    kind: kindRaw,
    subject: kindRaw ? subjectRaw : "",
    range: isAnalysisRange(rangeRaw) ? rangeRaw : DEFAULT_ANALYSIS_RANGE,
  };
}

export function toAnalysisSearchString(state: AnalysisFilterState): string {
  const params = new URLSearchParams();
  if (state.kind) {
    params.set("kind", state.kind);
  }
  if (state.kind && state.subject) {
    params.set("subject", state.subject);
  }
  params.set("range", state.range);
  return params.toString();
}

export function buildAnalysisHref(params: {
  kind?: string;
  subject?: string;
  range?: AnalysisRange;
}): string {
  const qs = toAnalysisSearchString({
    kind: params.kind?.trim().toUpperCase() ?? "",
    subject: params.subject?.trim() ?? "",
    range: params.range ?? DEFAULT_ANALYSIS_RANGE,
  });
  return `/history/analysis?${qs}`;
}

export function resolveSubjectItemId(
  subjectParam: string,
  availableSubjects: readonly PracticeAnalysisSubjectOption[] | undefined,
): string | undefined {
  const trimmed = subjectParam.trim();
  if (!trimmed) return undefined;
  const uuidCandidate: string = trimmed;
  if (isUuid(uuidCandidate)) return uuidCandidate;
  if (!availableSubjects || availableSubjects.length === 0) return undefined;
  const upper = trimmed.toUpperCase();
  const matched = availableSubjects.find((item) => item.code?.trim().toUpperCase() === upper);
  return matched?.subjectItemId;
}

export function updateAnalysisFilters(
  current: AnalysisFilterState,
  patch: Partial<AnalysisFilterState>,
): AnalysisFilterState {
  const nextKind = patch.kind !== undefined ? patch.kind.trim().toUpperCase() : current.kind;
  const kindChanged = patch.kind !== undefined && nextKind !== current.kind;
  const nextSubject = kindChanged
    ? ""
    : patch.subject !== undefined
      ? patch.subject.trim()
      : current.subject;
  const nextRange = patch.range !== undefined ? patch.range : current.range;
  return {
    kind: nextKind,
    subject: nextKind ? nextSubject : "",
    range: nextRange,
  };
}
