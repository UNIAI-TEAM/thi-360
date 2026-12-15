"use client";

import * as api from "@thi360/api-client";
import type { DeskAiSource } from "@thi360/api-client";
import { useQuery } from "@tanstack/react-query";
import {
  Badge,
  Button,
  Card,
  cn,
  Drawer,
  DrawerContent,
  DrawerDescription,
  DrawerFooter,
  DrawerHeader,
  DrawerTitle,
  EmptyState,
  SectionTitle,
  Skeleton,
} from "@thi360/ui";
import { OutcomeChip, OutcomeGlyph, type QuestionOutcome } from "@thi360/ui/question";
import { renderMath, RichTextView } from "@thi360/ui/rich-text";
import { FileQuestion, TriangleAlert } from "lucide-react";
import { Fragment, useEffect, useMemo, useRef } from "react";
import { EventTime } from "@/features/audit/event-time";
import { getErrorStatus } from "@/lib/api/query-client";
import type { Desk } from "./shared";

const KNOWN_OUTCOMES: ReadonlySet<string> = new Set<QuestionOutcome>([
  "CORRECT",
  "PARTIAL",
  "WRONG",
  "BLANK",
  "PENDING_REVIEW",
]);

const KNOWN_FEATURES = {
  EXPLANATION: true,
  STRENGTH_WEAKNESS: true,
  ESSAY_DRAFT: true,
} as const;

const KNOWN_CONTENT_FIELDS = {
  outcome: true,
  summary: true,
  whyCorrect: true,
  whyChosenWrong: true,
  parts: true,
  label: true,
  status: true,
  note: true,
  basis: true,
  howToStart: true,
  howToSolve: true,
  keyTakeaway: true,
  contentConflict: true,
  present: true,
  description: true,
  overview: true,
  priorities: true,
  strengths: true,
  weaknesses: true,
  focus: true,
  evidence: true,
  observation: true,
  whyPriority: true,
  nextAction: true,
  selfCheck: true,
  nextSteps: true,
} as const;

const HTML_TAG_RE = /<\/?(?:p|div|span|sub|sup|br|ul|ol|li|table|thead|tbody|tr|td|th|strong|em|b|i|blockquote|figure|img)\b/i;

type MathSegment =
  | { kind: "text"; value: string }
  | { kind: "math"; latex: string; displayMode: boolean; raw: string };

function parseMathSegments(text: string): MathSegment[] {
  if (!text) return [];
  const segments: MathSegment[] = [];
  let cursor = 0;

  while (cursor < text.length) {
    const openInline = text.indexOf("\\(", cursor);
    const openBlock = text.indexOf("\\[", cursor);
    const index =
      openInline === -1 ? openBlock : openBlock === -1 ? openInline : Math.min(openInline, openBlock);

    if (index === -1) {
      segments.push({ kind: "text", value: text.slice(cursor) });
      break;
    }

    const displayMode = text[index + 1] === "[";
    const close = displayMode ? "\\]" : "\\)";
    const end = text.indexOf(close, index + 2);

    if (end === -1) {
      segments.push({ kind: "text", value: text.slice(cursor) });
      break;
    }

    if (index > cursor) {
      segments.push({ kind: "text", value: text.slice(cursor, index) });
    }
    segments.push({
      kind: "math",
      latex: text.slice(index + 2, end),
      displayMode,
      raw: text.slice(index, end + 2),
    });
    cursor = end + 2;
  }

  return segments;
}

function SafeMathText({ text, className }: { text: string; className?: string }) {
  const ref = useRef<HTMLDivElement>(null);
  const segments = useMemo(() => parseMathSegments(text), [text]);

  useEffect(() => {
    if (!ref.current) return;
    renderMath(ref.current);
  }, [text]);

  return (
    <div ref={ref} className={cn("rich-text-body whitespace-pre-wrap wrap-break-word", className)}>
      {segments.map((segment, index) =>
        segment.kind === "text" ? (
          <Fragment key={index}>{segment.value}</Fragment>
        ) : (
          <span
            key={`${index}:${segment.displayMode ? "b" : "i"}:${segment.latex}`}
            className={segment.displayMode ? "math-block block overflow-x-auto" : "math-inline"}
            data-latex={segment.latex}
          >
            {segment.raw}
          </span>
        ),
      )}
    </div>
  );
}

function QuestionRichText({ value, className }: { value: string; className?: string }) {
  if (HTML_TAG_RE.test(value)) {
    return <RichTextView html={value} className={className} />;
  }
  return <SafeMathText text={value} className={className} />;
}

function isOutcome(value: string | undefined): value is QuestionOutcome {
  return value !== undefined && KNOWN_OUTCOMES.has(value);
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function contentFieldLabel(key: string, desk: Desk): string {
  if (Object.hasOwn(KNOWN_CONTENT_FIELDS, key)) {
    return desk.tQuestion(`drawer.fields.${key as keyof typeof KNOWN_CONTENT_FIELDS}`);
  }
  return key;
}

function featureLabel(feature: string | undefined, desk: Desk): string | null {
  if (!feature) return null;
  if (Object.hasOwn(KNOWN_FEATURES, feature)) {
    return desk.tQuestion(`drawer.features.${feature as keyof typeof KNOWN_FEATURES}`);
  }
  return feature;
}

function hasDisplayableValue(value: unknown): boolean {
  if (value == null) return false;
  if (typeof value === "string") return value.trim().length > 0;
  if (Array.isArray(value)) return value.some(hasDisplayableValue);
  if (isRecord(value)) return Object.values(value).some(hasDisplayableValue);
  return true;
}

function AiContentValue({
  value,
  desk,
  fieldKey,
}: {
  value: unknown;
  desk: Desk;
  fieldKey?: string;
}) {
  if (!hasDisplayableValue(value)) return null;
  if (typeof value === "string") {
    if ((fieldKey === "outcome" || fieldKey === "status") && isOutcome(value)) {
      return <OutcomeChip outcome={value} />;
    }
    return <SafeMathText text={value} className="text-body text-text" />;
  }
  if (typeof value === "number") {
    return <span className="text-body text-text tabular-nums">{value}</span>;
  }
  if (typeof value === "boolean") {
    return (
      <span className="text-body text-text">
        {desk.tQuestion(value ? "drawer.booleanYes" : "drawer.booleanNo")}
      </span>
    );
  }
  if (Array.isArray(value)) {
    const items = value.filter(hasDisplayableValue);
    if (items.length === 0) return null;
    return (
      <ul className="list-disc space-y-1.5 pl-5 text-body text-text">
        {items.map((entry, idx) => (
          <li key={idx}>
            <AiContentValue value={entry} desk={desk} />
          </li>
        ))}
      </ul>
    );
  }
  if (isRecord(value)) {
    const entries = Object.entries(value).filter(([, v]) => hasDisplayableValue(v));
    if (entries.length === 0) return null;
    return (
      <dl className="space-y-3">
        {entries.map(([key, entryValue]) => (
          <div key={key} className="space-y-1">
            <dt className="text-label font-semibold text-text-secondary">
              {contentFieldLabel(key, desk)}
            </dt>
            <dd>
              <AiContentValue value={entryValue} desk={desk} fieldKey={key} />
            </dd>
          </div>
        ))}
      </dl>
    );
  }
  return <span className="text-body text-text">{String(value)}</span>;
}

function QuestionContextSection({
  question,
  desk,
}: {
  question: NonNullable<DeskAiSource["question"]>;
  desk: Desk;
}) {
  const { tQuestion } = desk;
  const code = question.questionCode;
  return (
    <section className="space-y-3" aria-label={tQuestion("drawer.questionSection")}>
      <SectionTitle
        title={tQuestion("drawer.questionSection")}
        action={
          <div className="flex flex-wrap items-center gap-1.5">
            {code && <Badge className="tabular-nums">{code}</Badge>}
            {question.versionNo != null && (
              <Badge>{tQuestion("versionShort", { version: question.versionNo })}</Badge>
            )}
          </div>
        }
      />
      <Card padding="md" className="space-y-4">
        {question.stem && (
          <div data-exam-content className="text-body text-text">
            <QuestionRichText value={question.stem} />
          </div>
        )}
        {question.options && question.options.length > 0 && (
          <ul className="space-y-2">
            {question.options.map((opt, idx) => {
              const isCorrect = Boolean(opt.correct);
              const isChosen = Boolean(opt.chosen);
              const isWrongChoice = isChosen && !isCorrect;
              return (
                <li
                  key={`${opt.label ?? idx}-${idx}`}
                  className={cn(
                    "flex flex-wrap items-start gap-2.5 rounded-lg border px-3 py-2 text-body",
                    isCorrect
                      ? "border-success bg-success-bg text-text"
                      : isWrongChoice
                        ? "border-danger bg-danger-bg text-text"
                        : "border-border bg-surface text-text",
                  )}
                >
                  <span className="inline-flex size-6 shrink-0 items-center justify-center rounded-full border border-border-strong bg-surface text-caption font-semibold text-text">
                    {opt.label}
                  </span>
                  <div className="min-w-0 flex-1" data-exam-content>
                    <QuestionRichText value={opt.text ?? ""} />
                  </div>
                  <div className="flex flex-wrap items-center gap-1.5">
                    {isCorrect && (
                      <Badge className="gap-1 border-success/50 bg-surface text-success">
                        <OutcomeGlyph outcome="CORRECT" className="text-success" />
                        {tQuestion("drawer.correctBadge")}
                      </Badge>
                    )}
                    {isChosen && (
                      <Badge
                        className={cn(
                          "gap-1 bg-surface",
                          isWrongChoice
                            ? "border-danger/50 text-danger"
                            : "border-success/50 text-success",
                        )}
                      >
                        <OutcomeGlyph
                          outcome={isWrongChoice ? "WRONG" : "CORRECT"}
                          className={isWrongChoice ? "text-danger" : "text-success"}
                        />
                        {tQuestion("drawer.chosenBadge")}
                      </Badge>
                    )}
                  </div>
                </li>
              );
            })}
          </ul>
        )}
        {(question.outcome || question.learnerAnswer || question.correctAnswer) && (
          <dl className="grid gap-x-4 gap-y-2 border-t border-border pt-3 sm:grid-cols-[max-content_minmax(0,1fr)]">
            {question.outcome && (
              <>
                <dt className="text-label text-text-secondary">{tQuestion("drawer.outcome")}</dt>
                <dd>
                  {isOutcome(question.outcome) ? (
                    <OutcomeChip outcome={question.outcome} />
                  ) : (
                    <Badge>{question.outcome}</Badge>
                  )}
                </dd>
              </>
            )}
            {question.learnerAnswer && (
              <>
                <dt className="text-label text-text-secondary">
                  {tQuestion("drawer.learnerAnswer")}
                </dt>
                <dd className="text-body text-text">{question.learnerAnswer}</dd>
              </>
            )}
            {question.correctAnswer && (
              <>
                <dt className="text-label text-text-secondary">
                  {tQuestion("drawer.correctAnswer")}
                </dt>
                <dd className="text-body text-text">{question.correctAnswer}</dd>
              </>
            )}
          </dl>
        )}
      </Card>
    </section>
  );
}

export function AiSourceDrawer({
  desk,
  ticketId,
  outputId,
  variant,
  open,
  onOpenChange,
}: {
  desk: Desk;
  ticketId: string;
  outputId: string;
  variant: "question" | "ai";
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const { client, user, t, tQuestion } = desk;
  const query = useQuery({
    queryKey: ["desk-ai-source", user?.realm, user?.id, ticketId, outputId],
    enabled: open && !!user,
    retry: false,
    gcTime: 0,
    queryFn: () => api.getSupportDeskAiSource(client(), ticketId),
  });

  const errorStatus = getErrorStatus(query.error);
  const data = query.data;
  const hasContent = hasDisplayableValue(data?.content);
  const isEmpty = !!data && !data.question && !hasContent;
  const feature = featureLabel(data?.feature, desk);

  return (
    <Drawer open={open} onOpenChange={onOpenChange}>
      <DrawerContent className="sm:max-w-[600px]">
        <DrawerHeader>
          <DrawerTitle>
            {tQuestion(variant === "question" ? "drawer.aiOutputTitle" : "drawer.sourceTitle")}
          </DrawerTitle>
          <DrawerDescription>
            {tQuestion(
              variant === "question" ? "drawer.aiOutputDescription" : "drawer.sourceDescription",
            )}
          </DrawerDescription>
        </DrawerHeader>

        {query.isPending ? (
          <div
            role="status"
            aria-busy="true"
            aria-label={tQuestion("drawer.loading")}
            className="space-y-4"
          >
            <p className="text-caption text-text-muted">{tQuestion("drawer.loading")}</p>
            <Skeleton className="h-6 w-48" />
            <Skeleton className="h-28 w-full" />
            <Skeleton className="h-24 w-full" />
          </div>
        ) : query.isError ? (
          <div role="alert">
            <EmptyState
              headingLevel={3}
              icon={<TriangleAlert />}
              title={tQuestion(
                errorStatus === 403
                  ? "drawer.forbiddenTitle"
                  : errorStatus === 404
                    ? "drawer.notFoundTitle"
                    : "drawer.errorTitle",
              )}
              description={tQuestion(
                errorStatus === 403
                  ? "drawer.forbiddenDescription"
                  : errorStatus === 404
                    ? "drawer.notFoundDescription"
                    : "drawer.errorDescription",
              )}
              action={
                <Button variant="secondary" onClick={() => void query.refetch()}>
                  {t("retry")}
                </Button>
              }
            />
          </div>
        ) : isEmpty || !data ? (
          <EmptyState
            headingLevel={3}
            icon={<FileQuestion />}
            title={tQuestion("drawer.emptyTitle")}
            description={tQuestion("drawer.emptyDescription")}
          />
        ) : (
          <div className="space-y-5">
            <div className="flex flex-wrap items-center gap-2">
              {feature && <Badge>{feature}</Badge>}
              {data.locale && <Badge>{data.locale.toUpperCase()}</Badge>}
              {data.publishedAt && (
                <span className="text-caption text-text-muted">
                  {tQuestion("drawer.publishedAt")}: <EventTime value={data.publishedAt} />
                </span>
              )}
            </div>

            {data.question && <QuestionContextSection question={data.question} desk={desk} />}

            {hasContent && data.content && (
              <section className="space-y-3" aria-label={tQuestion("drawer.aiContentSection")}>
                <SectionTitle title={tQuestion("drawer.aiContentSection")} />
                <Card padding="md">
                  <AiContentValue value={data.content} desk={desk} />
                </Card>
              </section>
            )}
          </div>
        )}

        <DrawerFooter>
          <Button variant="secondary" onClick={() => onOpenChange(false)}>
            {tQuestion("drawer.close")}
          </Button>
        </DrawerFooter>
      </DrawerContent>
    </Drawer>
  );
}
