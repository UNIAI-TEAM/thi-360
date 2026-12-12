"use client";

import { Button, Card, Checkbox, FormField, IconButton, Input, Select } from "@thi360/ui";
import { CircleAlert, Play, Plus, Trash2 } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { formatDisplayScore } from "../display-number";
import { parseChoiceSelection, type LiveCell } from "./model";
import { useTrialExamScoring } from "./queries";
import type { ScoringDraft, TrialAnswer, TrialResult } from "./types";

type Outcome = "correct" | "wrong" | "blank";

interface TrialInput {
  key: number;
  cellKey: string;
  outcome: Outcome;
  correctUnits: number;
  choiceText: string;
  totalCorrect: number;
}

function inputKind(live: LiveCell | undefined): "units" | "multi" | "single" {
  if (!live) return "single";
  if (live.rule?.mode === "MULTI_ANSWER") return "multi";
  if ((live.cell.unitsPerQuestion ?? 1) > 1) return "units";
  return "single";
}

function toAnswer(input: TrialInput, live: LiveCell | undefined): TrialAnswer {
  const kind = inputKind(live);
  if (input.outcome === "blank") return { cellKey: input.cellKey, blank: true };
  if (kind === "multi") {
    const parsed = parseChoiceSelection(input.choiceText, input.totalCorrect);
    if (parsed.blank) return { cellKey: input.cellKey, blank: true, totalCorrect: input.totalCorrect };
    return {
      cellKey: input.cellKey,
      correctSelected: parsed.correctSelected,
      wrongSelected: parsed.wrongSelected,
      totalCorrect: input.totalCorrect,
    };
  }
  if (kind === "units") return { cellKey: input.cellKey, correctUnits: input.correctUnits };
  return { cellKey: input.cellKey, correctUnits: input.outcome === "correct" ? 1 : 0 };
}

/** Chấm thử toàn bài bằng đúng bộ chấm máy chủ (`ScoringRules.apply`). */
export function ScoringTrialCard({
  examId,
  lives,
  draft,
}: {
  examId: string;
  lives: readonly LiveCell[];
  draft: { draft: ScoringDraft; revision: number } | null;
}) {
  const t = useTranslations("exams.scoring.trial");
  const tScoring = useTranslations("exams.scoring");
  const format = useFormatter();
  const n = (value: number) => formatDisplayScore(format, value);
  const trial = useTrialExamScoring(examId);
  const scoredCells = lives;
  const [inputs, setInputs] = useState<TrialInput[]>([]);
  const [nextKey, setNextKey] = useState(1);
  const [result, setResult] = useState<TrialResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const headingId = useId();
  const liveOf = (cellKey: string) => lives.find((lc) => lc.cell.cellKey === cellKey);

  const add = () => {
    const first = scoredCells[0];
    if (!first) return;
    setInputs((current) => [
      ...current,
      {
        key: nextKey,
        cellKey: first.cell.cellKey,
        outcome: "correct",
        correctUnits: first.cell.unitsPerQuestion ?? 1,
        choiceText: "A, C",
        totalCorrect: 2,
      },
    ]);
    setNextKey((k) => k + 1);
    setResult(null);
  };

  const update = (key: number, patch: Partial<TrialInput>) => {
    setInputs((current) => current.map((item) => (item.key === key ? { ...item, ...patch } : item)));
    setResult(null);
  };

  const run = async () => {
    setError(null);
    try {
      setResult(await trial.mutateAsync({ answers: inputs.map((i) => toAnswer(i, liveOf(i.cellKey))), draft }));
    } catch {
      setError(t("failed"));
    }
  };

  const integer = (value: string, max: number) => Math.max(0, Math.min(max, Number.parseInt(value, 10) || 0));

  return (
    <Card className="flex flex-col gap-3" aria-labelledby={headingId} data-testid="scoring-trial">
      <div className="flex flex-col gap-0.5">
        <h3 id={headingId} className="text-title font-semibold text-text-primary">
          {t("title")}
        </h3>
        <p className="text-caption text-text-muted">{draft ? t("descriptionDraft") : t("description")}</p>
      </div>
      {scoredCells.length === 0 ? <p className="text-body text-text-secondary">{t("noRows")}</p> : null}
      {inputs.map((input, index) => {
        const live = liveOf(input.cellKey);
        const kind = inputKind(live);
        const units = live?.cell.unitsPerQuestion ?? 1;
        const line = result?.lines[index];
        return (
          <div key={input.key} className="flex flex-col gap-2 rounded-lg border border-border px-3 py-3" data-testid="scoring-trial-line">
            <div className="grid grid-cols-1 items-end gap-2 sm:grid-cols-[2fr_1fr_auto]">
              <FormField label={t("partType")}>
                {(props) => (
                  <Select
                    id={props.id}
                    value={input.cellKey}
                    options={scoredCells.map((lc) => ({
                      value: lc.cell.cellKey,
                      label: `${lc.cell.partName} · ${tScoring(`types.${lc.cell.questionType}`)}`,
                    }))}
                    onValueChange={(cellKey) =>
                      update(input.key, {
                        cellKey,
                        correctUnits: liveOf(cellKey)?.cell.unitsPerQuestion ?? 1,
                      })
                    }
                  />
                )}
              </FormField>
              {kind === "units" ? (
                <FormField label={t("correctUnits", { units })}>
                  {(props) => (
                    <Input
                      {...props}
                      type="number"
                      min={0}
                      max={units}
                      disabled={input.outcome === "blank"}
                      value={input.correctUnits}
                      onChange={(e) => update(input.key, { correctUnits: integer(e.target.value, units) })}
                    />
                  )}
                </FormField>
              ) : kind === "multi" ? (
                <FormField label={t("choiceInput")}>
                  {(props) => (
                    <Input
                      {...props}
                      disabled={input.outcome === "blank"}
                      placeholder="A, C"
                      value={input.choiceText}
                      onChange={(e) => update(input.key, { choiceText: e.target.value })}
                    />
                  )}
                </FormField>
              ) : (
                <FormField label={t("outcome")}>
                  {(props) => (
                    <Select
                      id={props.id}
                      value={input.outcome}
                      options={(["correct", "wrong", "blank"] as const).map((o) => ({ value: o, label: t(`outcomes.${o}`) }))}
                      onValueChange={(v) => update(input.key, { outcome: v === "wrong" ? "wrong" : v === "blank" ? "blank" : "correct" })}
                    />
                  )}
                </FormField>
              )}
              <IconButton
                aria-label={t("remove", { index: index + 1 })}
                icon={<Trash2 />}
                onClick={() => setInputs((cur) => cur.filter((item) => item.key !== input.key))}
              />
            </div>
            {kind === "multi" ? (
              <div className="flex flex-wrap items-center gap-3">
                <FormField label={t("totalCorrect")}>
                  {(props) => (
                    <Select
                      id={props.id}
                      value={String(input.totalCorrect)}
                      options={[2, 3, 4].map((cnt) => ({ value: String(cnt), label: tScoring("multi.correctCountOption", { count: cnt }) }))}
                      onValueChange={(v) => update(input.key, { totalCorrect: Number(v) || 2 })}
                    />
                  )}
                </FormField>
              </div>
            ) : null}
            {kind !== "single" ? (
              <label className="flex items-center gap-2 text-caption text-text-secondary">
                <Checkbox
                  checked={input.outcome === "blank"}
                  onCheckedChange={(checked) => update(input.key, { outcome: checked === true ? "blank" : "correct" })}
                />
                {t("outcomes.blank")}
              </label>
            ) : null}
            {line ? (
              <p className="text-body" data-testid="scoring-trial-result-line">
                <strong className="tabular-nums">
                  {t("lineScore", { earned: n(line.earned), max: line.max === null ? "—" : n(line.max) })}
                </strong>{" "}
                <span className="text-text-secondary">· {t(`reasons.${line.reason ?? "UNKNOWN"}`)}</span>
              </p>
            ) : null}
          </div>
        );
      })}
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="secondary" size="sm" disabled={scoredCells.length === 0} onClick={add}>
          <Plus aria-hidden />
          {t("add")}
        </Button>
        <Button type="button" size="sm" disabled={inputs.length === 0} loading={trial.isPending} onClick={() => void run()}>
          <Play aria-hidden />
          {t("run")}
        </Button>
      </div>
      {error ? (
        <p role="alert" className="flex items-start gap-1.5 text-body text-danger">
          <CircleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
          {error}
        </p>
      ) : null}
      {result ? (
        <dl className="grid grid-cols-2 gap-3 rounded-lg bg-subtle px-3 py-2.5 sm:grid-cols-3" data-testid="scoring-trial-total" aria-live="polite">
          <div>
            <dt className="text-caption text-text-muted">{t("total")}</dt>
            <dd className="font-semibold tabular-nums">{n(result.total)}</dd>
          </div>
          <div>
            <dt className="text-caption text-text-muted">{t("max")}</dt>
            <dd className="font-semibold tabular-nums">{n(result.max)}</dd>
          </div>
          <div>
            <dt className="text-caption text-text-muted">{t("band")}</dt>
            <dd className="font-semibold">{result.band ?? t("noBand")}</dd>
          </div>
        </dl>
      ) : null}
    </Card>
  );
}
