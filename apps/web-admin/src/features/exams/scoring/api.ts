import type { components } from "@thi360/api-client";
import { createBrowserApiClient } from "@/lib/api/client";
import { toExamsApiError } from "../errors";
import {
  SCORING_MODES,
  SCORING_STATUSES,
  WRONG_SELECTION_POLICIES,
  type ExamScoring,
  type InputMode,
  type KindDefault,
  type OverrideScope,
  type RestorePreview,
  type RestoreScope,
  type RuleTemplate,
  type ScoringCell,
  type ScoringDraft,
  type ScoringFingerprint,
  type ScoringIssue,
  type ScoringLevel,
  type ScoringOverride,
  type ScoringRule,
  type ScoringSettings,
  type ScoringStatus,
  type ScoringUnit,
  type SetupMode,
  type TrialAnswer,
  type TrialResult,
} from "./types";

type ApiScoring = components["schemas"]["ExamScoringResponse"];
type ApiRule = components["schemas"]["ScoringRule"];
type ApiSettings = components["schemas"]["ScoringSettings"];
type ApiIssue = components["schemas"]["ExamScoringIssue"];
type ApiFingerprint = components["schemas"]["ExamScoringFingerprint"];
type ApiUpdate = components["schemas"]["UpdateExamScoringRequest"];
type ApiCell = components["schemas"]["ExamScoringCell"];
type ApiUnit = components["schemas"]["ExamScoringUnit"];
type ApiOverride = components["schemas"]["ExamScoringOverride"];
type ApiKindDefault = components["schemas"]["ExamScoringKindDefault"];
type ApiTemplate = components["schemas"]["ExamScoringRuleTemplate"];

const LEVELS: readonly ScoringLevel[] = ["PART_OVERRIDE", "SUBJECT_OVERRIDE", "KIND_DEFAULT", "EXAM_FALLBACK"];
const SETUP_MODES: readonly SetupMode[] = ["BY_SUBJECT", "BY_PART"];
const INPUT_MODES: readonly InputMode[] = ["PER_QUESTION", "PART_TOTAL"];
const OVERRIDE_SCOPES: readonly OverrideScope[] = ["PART", "SUBJECT"];

function oneOf<T extends string>(values: readonly T[], value: string | undefined | null): T | null {
  return values.find((candidate) => candidate === value) ?? null;
}

function num(value: number | undefined | null): number | null {
  return typeof value === "number" && Number.isFinite(value) ? value : null;
}

export function mapRule(rule: ApiRule | undefined | null): ScoringRule | null {
  if (!rule) return null;
  const ma = rule.multiAnswer;
  const tables: Record<number, (number | null)[]> = {};
  if (ma?.tables) {
    for (const [k, list] of Object.entries(ma.tables)) {
      const n = Number(k);
      if (Number.isInteger(n) && Array.isArray(list)) {
        tables[n] = list.map((v) => num(v));
      }
    }
  }
  return {
    mode: oneOf(SCORING_MODES, rule.mode),
    points: num(rule.points),
    unitPoints: num(rule.unitPoints),
    levels: rule.levels ? rule.levels.map((v) => num(v)) : null,
    multiAnswer: ma
      ? {
          tables,
          wrongPolicy: oneOf(WRONG_SELECTION_POLICIES, ma.wrongPolicy),
          wrongPenalty: num(ma.wrongPenalty),
        }
      : null,
    wrongPoints: num(rule.wrongPoints),
    blankPoints: num(rule.blankPoints),
  };
}

export function toApiRule(rule: ScoringRule): ApiRule {
  const body: ApiRule = {};
  if (rule.mode) body.mode = rule.mode;
  if (rule.points !== null) body.points = rule.points;
  if (rule.unitPoints !== null) body.unitPoints = rule.unitPoints;
  if (rule.levels) body.levels = rule.levels as number[];
  if (rule.multiAnswer) {
    const tables: Record<string, number[]> = {};
    for (const [k, row] of Object.entries(rule.multiAnswer.tables)) {
      tables[String(k)] = row as number[];
    }
    body.multiAnswer = {
      tables,
      ...(rule.multiAnswer.wrongPolicy ? { wrongPolicy: rule.multiAnswer.wrongPolicy } : {}),
      ...(rule.multiAnswer.wrongPenalty !== null ? { wrongPenalty: rule.multiAnswer.wrongPenalty } : {}),
    };
  }
  if (rule.wrongPoints !== null) body.wrongPoints = rule.wrongPoints;
  if (rule.blankPoints !== null) body.blankPoints = rule.blankPoints;
  return body;
}

function mapSettings(settings: ApiSettings | undefined | null): ScoringSettings {
  return {
    bands: (settings?.bands ?? []).map((band) => ({ from: num(band.from), to: num(band.to), label: band.label ?? "" })),
  };
}

function toApiSettings(settings: ScoringSettings): ApiSettings {
  return {
    bands: settings.bands.map((band) => ({
      ...(band.from !== null ? { from: band.from } : {}),
      ...(band.to !== null ? { to: band.to } : {}),
      label: band.label,
    })),
  };
}

function mapIssue(issue: ApiIssue): ScoringIssue {
  return {
    code: issue.code ?? "",
    cellKey: issue.cellKey ?? null,
    field: issue.field ?? null,
    blocking: issue.blocking ?? false,
    args: issue.args ?? [],
  };
}

function mapFingerprint(fp: ApiFingerprint | undefined | null): ScoringFingerprint | null {
  if (!fp) return null;
  return {
    questionCount: num(fp.questionCount),
    unitsPerQuestion: num(fp.unitsPerQuestion),
    omitted: fp.omitted ?? false,
  };
}

function mapKindDefault(d: ApiKindDefault): KindDefault {
  return {
    questionType: d.questionType,
    rule: mapRule(d.rule),
    ruleTemplateCode: d.ruleTemplateCode ?? null,
    ruleTemplateName: d.ruleTemplateName ?? null,
    status: oneOf(SCORING_STATUSES, d.status) ?? "UNDEFINED",
    source: d.source ?? null,
    usedByUnitCount: d.usedByUnitCount ?? 0,
    overriddenUnitCount: d.overriddenUnitCount ?? 0,
    revision: d.revision ?? 0,
  };
}

function mapTemplate(t: ApiTemplate): RuleTemplate {
  return {
    code: t.code,
    name: t.name,
    nameEn: t.nameEn ?? null,
    questionType: t.questionType,
    rule: mapRule(t.rule) ?? {
      mode: null,
      points: null,
      unitPoints: null,
      levels: null,
      multiAnswer: null,
      wrongPoints: null,
      blankPoints: null,
    },
    status: oneOf(SCORING_STATUSES, t.status) ?? "OFFICIAL",
    source: t.source ?? null,
    usedByKinds: t.usedByKinds ?? [],
    revision: t.revision ?? 0,
  };
}

function mapUnit(u: ApiUnit, fallbackKind: ScoringUnit["unitKind"]): ScoringUnit {
  return {
    unitId: u.unitId,
    unitKind: u.unitKind === "PART" ? "PART" : u.unitKind === "SUBJECT" ? "SUBJECT" : fallbackKind,
    name: u.name,
    subjectCodes: u.subjectCodes ?? [],
    questionCount: u.questionCount ?? 0,
    actualTotal: num(u.actualTotal),
    targetScale: num(u.targetScale),
    scaleMatch: u.scaleMatch ?? true,
    hasOverride: u.hasOverride ?? false,
    needsReview: u.needsReview ?? false,
    missingRuleCount: u.missingRuleCount ?? 0,
  };
}

function mapCell(c: ApiCell): ScoringCell {
  return {
    cellKey: c.cellKey,
    unitId: c.unitId,
    partId: c.partId,
    partName: c.partName ?? "",
    partOrder: c.partOrder ?? 0,
    subjectCode: c.subjectCode ?? null,
    optionId: c.optionId ?? null,
    optionCode: c.optionCode ?? null,
    optionName: c.optionName ?? null,
    questionType: c.questionType,
    requiredCount: c.requiredCount ?? 0,
    onPaperCount: c.onPaperCount ?? 0,
    unitsPerQuestion: num(c.unitsPerQuestion),
    omitted: c.omitted ?? false,
    fromCluster: c.fromCluster ?? false,
    blockIds: c.blockIds ?? [],
    effectiveRule: mapRule(c.effectiveRule),
    defaultRule: mapRule(c.defaultRule),
    level: oneOf(LEVELS, c.level),
    ruleTemplateCode: c.ruleTemplateCode ?? null,
    ruleTemplateName: c.ruleTemplateName ?? null,
    inputMode: oneOf(INPUT_MODES, c.inputMode) ?? "PER_QUESTION",
    partTotal: num(c.partTotal),
    maxPerQuestion: num(c.maxPerQuestion),
    cellMax: num(c.cellMax),
    status: oneOf(SCORING_STATUSES, c.status),
    source: c.source ?? null,
    overridden: c.overridden ?? false,
    needsReview: c.needsReview ?? false,
    fingerprint: mapFingerprint(c.fingerprint),
    previous: mapFingerprint(c.previous),
    issues: (c.issues ?? []).map(mapIssue),
    blockPoints: (c.blockPoints ?? []).map((bp) => ({
      blockId: bp.blockId,
      blockName: bp.blockName ?? null,
      questionCount: bp.questionCount ?? 0,
      pointsPerQuestion: bp.pointsPerQuestion,
    })),
  };
}

function mapOverride(o: ApiOverride): ScoringOverride {
  return {
    scope: oneOf(OVERRIDE_SCOPES, o.scope) ?? "PART",
    partId: o.partId ?? null,
    subjectCode: o.subjectCode ?? null,
    questionType: o.questionType ?? "",
    rule: mapRule(o.rule),
    ruleTemplateCode: o.ruleTemplateCode ?? null,
    inputMode: oneOf(INPUT_MODES, o.inputMode) ?? "PER_QUESTION",
    partTotal: num(o.partTotal),
    status: oneOf(SCORING_STATUSES, o.status) ?? "CONVENTION",
    source: o.source ?? null,
  };
}

export function mapScoring(data: ApiScoring): ExamScoring {
  const setupMode = oneOf(SETUP_MODES, data.setupMode) ?? "BY_SUBJECT";
  const defaultUnitKind: ScoringUnit["unitKind"] = setupMode === "BY_PART" ? "PART" : "SUBJECT";
  return {
    examId: data.examId,
    revision: data.revision,
    source: data.source
      ? {
          templateCode: data.source.templateCode ?? null,
          templateLabel: data.source.templateLabel ?? null,
          kindCode: data.source.kindCode ?? null,
          kindName: data.source.kindName ?? null,
          scope: data.source.scope ?? null,
          partCode: data.source.partCode ?? null,
          subjectCode: data.source.subjectCode ?? null,
          structureYear: num(data.source.structureYear),
          migrated: data.source.migrated ?? false,
        }
      : null,
    setupMode,
    kindDefaults: (data.kindDefaults ?? []).map(mapKindDefault),
    kindDefaultsStatus: oneOf(SCORING_STATUSES, data.kindDefaultsStatus) ?? "OFFICIAL",
    templates: (data.templates ?? []).map(mapTemplate),
    units: (data.units ?? []).map((u) => mapUnit(u, defaultUnitKind)),
    cells: (data.cells ?? []).map(mapCell),
    overrides: (data.overrides ?? []).map(mapOverride),
    examRule: mapRule(data.examRule),
    settings: mapSettings(data.settings),
    checks: {
      scaleMatched: data.checks?.scaleMatched ?? true,
      questionCountMatched: data.checks?.questionCountMatched ?? true,
      allTypesHaveRules: data.checks?.allTypesHaveRules ?? true,
      conventionRuleCount: data.checks?.conventionRuleCount ?? 0,
      undefinedRuleCount: data.checks?.undefinedRuleCount ?? 0,
      needsReviewCount: data.checks?.needsReviewCount ?? 0,
      mismatchedUnitIds: data.checks?.mismatchedUnitIds ?? [],
      canCompleteStep3: data.checks?.canCompleteStep3 ?? false,
    },
    issues: (data.issues ?? []).map(mapIssue),
    examTotal: num(data.examTotal),
    examTargetScale: num(data.examTargetScale),
    examComplete: data.examComplete ?? false,
    blocking: data.blocking ?? false,
    hasOverrides: data.hasOverrides ?? false,
  };
}

export function toUpdateRequest(draft: ScoringDraft, revision: number): ApiUpdate {
  return {
    expectedRevision: revision,
    ...(draft.examRule ? { examRule: toApiRule(draft.examRule) } : {}),
    overrides: draft.overrides.map((ov) => ({
      scope: ov.scope,
      ...(ov.partId ? { partId: ov.partId } : {}),
      ...(ov.subjectCode ? { subjectCode: ov.subjectCode } : {}),
      questionType: ov.questionType,
      ...(ov.rule ? { rule: toApiRule(ov.rule) } : {}),
      ...(ov.ruleTemplateCode ? { ruleTemplateCode: ov.ruleTemplateCode } : {}),
      inputMode: ov.inputMode,
      ...(ov.inputMode === "PART_TOTAL" && ov.partTotal !== null ? { partTotal: ov.partTotal } : {}),
      status: ov.status,
      ...(ov.source ? { source: ov.source } : {}),
    })),
    reviewedCellKeys: draft.reviewedCellKeys,
    settings: toApiSettings(draft.settings),
  };
}

export async function getExamScoring(examId: string): Promise<ExamScoring> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/exams/{examId}/scoring", {
    params: { path: { examId } },
  });
  if (!response.ok || !data) throw toExamsApiError(response.status, error);
  return mapScoring(data);
}

export async function updateExamScoring(examId: string, draft: ScoringDraft, revision: number): Promise<ExamScoring> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/exams/{examId}/scoring", {
    params: { path: { examId } },
    body: toUpdateRequest(draft, revision),
  });
  if (!response.ok || !data) throw toExamsApiError(response.status, error);
  return mapScoring(data);
}

export async function copyUnitScoring(
  examId: string,
  request: { revision: number; sourceUnitId: string; targetUnitIds: string[] },
): Promise<ExamScoring> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/exams/{examId}/scoring/copy-unit", {
    params: { path: { examId } },
    body: {
      expectedRevision: request.revision,
      sourceUnitId: request.sourceUnitId,
      targetUnitIds: request.targetUnitIds,
    },
  });
  if (!response.ok || !data) throw toExamsApiError(response.status, error);
  return mapScoring(data);
}

export async function restoreExamScoring(
  examId: string,
  request: { scope: RestoreScope; targetId: string | null; revision: number; apply: boolean },
): Promise<RestorePreview> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/exams/{examId}/scoring/restore", {
    params: { path: { examId } },
    body: {
      expectedRevision: request.revision,
      scope: request.scope,
      ...(request.targetId ? { targetId: request.targetId } : {}),
      apply: request.apply,
    },
  });
  if (!response.ok || !data) throw toExamsApiError(response.status, error);
  return {
    applied: data.applied ?? false,
    scoring: data.scoring ? mapScoring(data.scoring) : null,
    changes: (data.changes ?? []).map((change) => ({
      cellKey: change.cellKey ?? "",
      label: change.label ?? "",
      current: mapRule(change.current),
      defaults: mapRule(change.defaults),
      currentMax: num(change.currentMax),
      defaultMax: num(change.defaultMax),
    })),
  };
}

export async function updateKindScoringDefault(
  kindCode: string,
  questionType: string,
  payload: {
    rule: ScoringRule | null;
    ruleTemplateCode: string | null;
    updateSharedTemplate: boolean;
    status: ScoringStatus;
    source: string | null;
  },
): Promise<KindDefault> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/exams/scoring-defaults/{kindCode}/{questionType}", {
    params: { path: { kindCode, questionType } },
    body: {
      ...(payload.rule ? { rule: toApiRule(payload.rule) } : {}),
      ...(payload.ruleTemplateCode ? { ruleTemplateCode: payload.ruleTemplateCode } : {}),
      updateSharedTemplate: payload.updateSharedTemplate,
      status: payload.status,
      ...(payload.source ? { source: payload.source } : {}),
    },
  });
  if (!response.ok || !data) throw toExamsApiError(response.status, error);
  return mapKindDefault(data);
}

export async function trialExamScoring(
  examId: string,
  answers: readonly TrialAnswer[],
  draft: { draft: ScoringDraft; revision: number } | null,
): Promise<TrialResult> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/exams/{examId}/scoring/trial", {
    params: { path: { examId } },
    body: {
      ...(draft ? { draft: toUpdateRequest(draft.draft, draft.revision) } : {}),
      answers: answers.map((answer) => ({
        ...(answer.cellKey ? { cellKey: answer.cellKey } : {}),
        ...(answer.blockId ? { blockId: answer.blockId } : {}),
        ...(answer.rule ? { rule: toApiRule(answer.rule) } : {}),
        ...(answer.units !== undefined ? { units: answer.units } : {}),
        ...(answer.correctUnits !== undefined ? { correctUnits: answer.correctUnits } : {}),
        ...(answer.blank !== undefined ? { blank: answer.blank } : {}),
        ...(answer.correctSelected !== undefined ? { correctSelected: answer.correctSelected } : {}),
        ...(answer.wrongSelected !== undefined ? { wrongSelected: answer.wrongSelected } : {}),
        ...(answer.totalCorrect !== undefined ? { totalCorrect: answer.totalCorrect } : {}),
      })),
    },
  });
  if (!response.ok || !data) throw toExamsApiError(response.status, error);
  return {
    lines: (data.lines ?? []).map((line) => ({
      cellKey: line.cellKey ?? "",
      earned: num(line.earned) ?? 0,
      max: num(line.max),
      outcome: line.outcome ?? "",
      reason: line.reason ?? null,
      level: oneOf(LEVELS, line.level),
    })),
    total: num(data.total) ?? 0,
    max: num(data.max) ?? 0,
    band: data.band ?? null,
  };
}
