"use client";

import { Chip } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { AiText } from "@/features/ai";
import type {
  CommentaryOutput,
  CommentaryPreliminaryNote,
  CommentaryPriorityItem,
  CommentaryStrengthItem,
} from "./api";

export function matchPriorityCommentary(
  content: CommentaryOutput | undefined,
  kind: string | undefined,
  subjectItemId: string | undefined,
  topicItemId: string | undefined,
): CommentaryPriorityItem | undefined {
  if (!content?.priorities || content.priorities.length === 0) {
    return undefined;
  }
  const targetId = kind === "TOPIC" ? topicItemId : subjectItemId;
  if (!targetId) return undefined;
  return content.priorities.find(
    (entry) =>
      entry.targetId === targetId &&
      (!kind || !entry.targetKind || entry.targetKind.toUpperCase() === kind.toUpperCase()),
  );
}

export function matchStrengthCommentary(
  content: CommentaryOutput | undefined,
  kind: string | undefined,
  subjectItemId: string | undefined,
  topicItemId: string | undefined,
): CommentaryStrengthItem | undefined {
  if (!content?.strengths || content.strengths.length === 0) {
    return undefined;
  }
  const targetId = kind === "TOPIC" ? topicItemId : subjectItemId;
  if (!targetId) return undefined;
  return content.strengths.find(
    (entry) =>
      entry.targetId === targetId &&
      (!kind || !entry.targetKind || entry.targetKind.toUpperCase() === kind.toUpperCase()),
  );
}

export function PriorityCommentaryFields({ item }: { item: CommentaryPriorityItem }) {
  const t = useTranslations("analysis.commentary.fields");

  const rows: Array<{ key: string; label: string; text: string | undefined }> = [
    { key: "focus", label: t("focus"), text: item.focus },
    { key: "evidence", label: t("evidence"), text: item.evidence },
    { key: "observation", label: t("observation"), text: item.observation },
    { key: "whyPriority", label: t("whyPriority"), text: item.whyPriority },
    { key: "nextAction", label: t("nextAction"), text: item.nextAction },
    { key: "selfCheck", label: t("selfCheck"), text: item.selfCheck },
    { key: "practicePlan", label: t("practicePlan"), text: item.practicePlan },
  ].filter((row) => Boolean(row.text?.trim()));

  if (rows.length === 0) return null;

  return (
    <dl className="flex flex-col gap-2">
      {rows.map((row) => (
        <div key={row.key} className="grid gap-1 sm:grid-cols-[7.5rem_minmax(0,1fr)] sm:gap-3">
          <dt className="text-caption font-semibold text-text-secondary">{row.label}</dt>
          <dd className="min-w-0 text-body wrap-break-word text-text">
            <AiText text={row.text!} />
          </dd>
        </div>
      ))}
    </dl>
  );
}

export function StrengthCommentaryNote({ item }: { item: CommentaryStrengthItem }) {
  const t = useTranslations("analysis.commentary");

  return (
    <div className="flex flex-col gap-1.5 rounded-lg border border-border bg-subtle px-3.5 py-2.5 text-body text-text">
      {item.focus && (
        <p className="font-medium">
          <AiText text={item.focus} />
        </p>
      )}
      {item.evidence && (
        <p className="text-caption text-text-secondary">
          <AiText text={item.evidence} />
        </p>
      )}
      {item.keepUpAction && (
        <p className="text-body text-text-secondary">
          <span className="font-semibold text-text">{t("strengthKeepUp")}: </span>
          <AiText text={item.keepUpAction} />
        </p>
      )}
    </div>
  );
}

export function PreliminaryCommentaryChip() {
  const t = useTranslations("analysis.commentary");

  return (
    <Chip
      variant="tag"
      data-preliminary-chip=""
      className="h-6 border-border bg-neutral-bg px-2.5 text-neutral"
    >
      {t("preliminaryBadge")}
    </Chip>
  );
}

export function PreliminaryNotesList({
  notes,
}: {
  notes: readonly CommentaryPreliminaryNote[] | undefined;
}) {
  const t = useTranslations("analysis.commentary");

  if (!notes || notes.length === 0) return null;

  return (
    <section data-testid="commentary-preliminary-notes" className="flex flex-col gap-2.5">
      <h5 className="text-label font-semibold text-text">{t("preliminaryNotesTitle")}</h5>
      <ul className="flex flex-col gap-2.5">
        {notes.map((note, idx) => {
          const candidates: Array<{
            key: "evidence" | "observation" | "nextAction";
            label: string;
            text: string | undefined;
          }> = [
            { key: "evidence", label: t("preliminaryFields.evidence"), text: note.evidence },
            { key: "observation", label: t("preliminaryFields.observation"), text: note.observation },
            { key: "nextAction", label: t("preliminaryFields.nextAction"), text: note.nextAction },
          ];
          const rows = candidates.filter((row): row is typeof row & { text: string } =>
            Boolean(row.text?.trim()),
          );

          return (
            <li
              key={`${note.targetKind ?? "ITEM"}-${note.targetId ?? idx}`}
              data-preliminary-note=""
              className="flex flex-col gap-2 rounded-lg border border-border bg-subtle px-3.5 py-3 text-body text-text"
            >
              {note.targetName?.trim() && (
                <p className="text-body font-semibold text-text">{note.targetName}</p>
              )}
              {note.focus?.trim() && (
                <p className="text-body text-text-secondary">
                  <AiText text={note.focus} />
                </p>
              )}
              {rows.length > 0 && (
                <dl className="flex flex-col gap-2">
                  {rows.map((row) => (
                    <div
                      key={row.key}
                      className="grid gap-1 sm:grid-cols-[7.5rem_minmax(0,1fr)] sm:gap-3"
                    >
                      <dt className="text-caption font-semibold text-text-secondary">{row.label}</dt>
                      <dd className="min-w-0 text-body wrap-break-word text-text">
                        {row.key === "evidence" ? row.text : <AiText text={row.text} />}
                      </dd>
                    </div>
                  ))}
                </dl>
              )}
            </li>
          );
        })}
      </ul>
    </section>
  );
}

export function ScopeCommentaryBody({
  content,
  preliminaryNotesOnly = false,
}: {
  content: CommentaryOutput;
  preliminaryNotesOnly?: boolean;
}) {
  const t = useTranslations("analysis.commentary");

  return (
    <div className="flex flex-col gap-3">
      {!preliminaryNotesOnly && content.preliminary === true && (
        <p
          data-testid="commentary-preliminary-subtitle"
          className="text-caption text-text-secondary"
        >
          {t("preliminarySubtitle")}
        </p>
      )}
      {!preliminaryNotesOnly && content.summary && (
        <p className="text-body text-text">
          <AiText text={content.summary} />
        </p>
      )}
      <PreliminaryNotesList notes={content.preliminaryNotes} />
      {content.notEnoughData && (
        <dl className="flex flex-col gap-2 rounded-lg border border-border bg-subtle px-3.5 py-3">
          {content.notEnoughData.whatIsMissing && (
            <div className="flex flex-col gap-0.5">
              <dt className="text-caption font-semibold text-text-secondary">{t("notEnoughMissing")}</dt>
              <dd className="text-body text-text">
                <AiText text={content.notEnoughData.whatIsMissing} />
              </dd>
            </div>
          )}
          {content.notEnoughData.recommendedNextStep && (
            <div className="flex flex-col gap-0.5">
              <dt className="text-caption font-semibold text-text-secondary">{t("notEnoughNextStep")}</dt>
              <dd className="text-body text-text">
                <AiText text={content.notEnoughData.recommendedNextStep} />
              </dd>
            </div>
          )}
        </dl>
      )}
    </div>
  );
}

export function TrendCommentaryNote({ trend }: { trend: string }) {
  const t = useTranslations("analysis.commentary");
  if (!trend.trim()) return null;

  return (
    <div
      data-testid="commentary-trend-note"
      className="flex flex-col gap-1 rounded-lg border border-border bg-subtle px-3.5 py-2.5 text-body text-text"
    >
      <p className="text-caption font-semibold text-text-secondary">{t("trendLabel")}</p>
      <p className="min-w-0 wrap-break-word text-text">
        <AiText text={trend} />
      </p>
    </div>
  );
}
