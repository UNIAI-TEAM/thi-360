"use client";

import { useTranslations } from "next-intl";
import { AiText } from "./ai-text";

export type ExplanationOutcome = "WRONG" | "PARTIAL" | "CORRECT" | "BLANK";
export type ExplanationPartStatus = "CORRECT" | "WRONG" | "MISSING";

export interface ExplanationPartItem {
  label: string;
  status: ExplanationPartStatus;
  note: string;
}

export interface ParsedExplanationContent {
  outcome: ExplanationOutcome;
  whyCorrect?: string;
  whyChosenWrong?: string;
  basis?: string;
  howToStart?: string;
  howToSolve?: string;
  parts: readonly ExplanationPartItem[];
}

function readString(record: Record<string, unknown>, key: string): string | undefined {
  const value = record[key];
  if (typeof value !== "string") return undefined;
  const trimmed = value.trim();
  return trimmed.length > 0 ? trimmed : undefined;
}

function parseOutcome(value: unknown): ExplanationOutcome | null {
  if (value === "WRONG" || value === "PARTIAL" || value === "CORRECT" || value === "BLANK") {
    return value;
  }
  return null;
}

function parsePartStatus(value: unknown): ExplanationPartStatus | null {
  if (value === "CORRECT" || value === "WRONG" || value === "MISSING") {
    return value;
  }
  return null;
}

function parseParts(value: unknown): ExplanationPartItem[] {
  if (!Array.isArray(value)) return [];
  const items: ExplanationPartItem[] = [];
  for (const entry of value) {
    if (!entry || typeof entry !== "object") continue;
    const record = entry as Record<string, unknown>;
    const label = readString(record, "label");
    const status = parsePartStatus(record.status);
    const note = readString(record, "note");
    if (label && status && note) {
      items.push({ label, status, note });
    }
  }
  return items;
}

export function parseExplanationContent(raw: unknown): ParsedExplanationContent | null {
  if (!raw || typeof raw !== "object") return null;
  const record = raw as Record<string, unknown>;
  const outcome = parseOutcome(record.outcome);
  if (!outcome) return null;

  return {
    outcome,
    whyCorrect: readString(record, "whyCorrect"),
    whyChosenWrong: readString(record, "whyChosenWrong"),
    basis: readString(record, "basis"),
    howToStart: readString(record, "howToStart"),
    howToSolve: readString(record, "howToSolve"),
    parts: parseParts(record.parts),
  };
}

function formatPartLabel(label: string): string {
  return label.endsWith(".") || label.endsWith(":") ? label : `${label}.`;
}

function TextSection({ heading, text }: { heading: string; text: string }) {
  return (
    <section className="flex flex-col gap-1">
      <h5 className="text-label font-semibold text-text">{heading}</h5>
      <AiText as="p" text={text} className="text-body text-text-secondary" />
    </section>
  );
}

const PART_STATUS_ORDER: readonly ExplanationPartStatus[] = ["CORRECT", "WRONG", "MISSING"];

function PartsBreakdown({
  parts,
  t,
}: {
  parts: readonly ExplanationPartItem[];
  t: ReturnType<typeof useTranslations<"ai.explanation.sections">>;
}) {
  if (parts.length === 0) return null;

  const headingByStatus: Record<ExplanationPartStatus, string> = {
    CORRECT: t("partsCorrect"),
    WRONG: t("partsWrong"),
    MISSING: t("partsMissing"),
  };

  return (
    <>
      {PART_STATUS_ORDER.map((status) => {
        const group = parts.filter((part) => part.status === status);
        if (group.length === 0) return null;
        return (
          <section key={status} className="flex flex-col gap-1.5">
            <h5 className="text-label font-semibold text-text">{headingByStatus[status]}</h5>
            <ul className="flex flex-col gap-1.5 text-body text-text-secondary">
              {group.map((part) => (
                <li key={`${status}:${part.label}`} className="min-w-0 wrap-break-word">
                  <span className="font-semibold text-text">{formatPartLabel(part.label)}</span>{" "}
                  <AiText text={part.note} />
                </li>
              ))}
            </ul>
          </section>
        );
      })}
    </>
  );
}

export interface ExplanationContentProps {
  content: unknown;
}

export function ExplanationContent({ content }: ExplanationContentProps) {
  const t = useTranslations("ai.explanation.sections");
  const parsed = parseExplanationContent(content);
  if (!parsed) return null;

  switch (parsed.outcome) {
    case "WRONG":
      return (
        <div className="flex min-w-0 flex-col gap-3">
          {parsed.whyCorrect && <TextSection heading={t("whyCorrect")} text={parsed.whyCorrect} />}
          {parsed.whyChosenWrong && (
            <TextSection heading={t("whyChosenWrong")} text={parsed.whyChosenWrong} />
          )}
          <PartsBreakdown parts={parsed.parts} t={t} />
        </div>
      );
    case "PARTIAL":
      return (
        <div className="flex min-w-0 flex-col gap-3">
          <PartsBreakdown parts={parsed.parts} t={t} />
          {parsed.whyCorrect && <TextSection heading={t("whyCorrect")} text={parsed.whyCorrect} />}
          {parsed.whyChosenWrong && (
            <TextSection heading={t("whyChosenWrong")} text={parsed.whyChosenWrong} />
          )}
          {parsed.basis && <TextSection heading={t("basis")} text={parsed.basis} />}
          {parsed.howToStart && <TextSection heading={t("howToStart")} text={parsed.howToStart} />}
          {parsed.howToSolve && <TextSection heading={t("howToSolve")} text={parsed.howToSolve} />}
        </div>
      );
    case "CORRECT":
      return (
        <div className="flex min-w-0 flex-col gap-3">
          {parsed.basis && <TextSection heading={t("basis")} text={parsed.basis} />}
          <PartsBreakdown parts={parsed.parts} t={t} />
        </div>
      );
    case "BLANK":
      return (
        <div className="flex min-w-0 flex-col gap-3">
          {parsed.howToStart && <TextSection heading={t("howToStart")} text={parsed.howToStart} />}
          {parsed.howToSolve && <TextSection heading={t("howToSolve")} text={parsed.howToSolve} />}
          <PartsBreakdown parts={parsed.parts} t={t} />
        </div>
      );
  }
}
