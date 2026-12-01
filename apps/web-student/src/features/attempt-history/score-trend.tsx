"use client";

import { Select } from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { formatScoreValue } from "@/features/attempt-result/format";
import type { AttemptHistoryItem } from "./api";

type Point = { id: string; value: number; max: number; time: number; attempt?: number };

export function scoreSeries(items: readonly AttemptHistoryItem[]) {
  const groups = new Map<string, { name: string; version?: number; points: Point[] }>();
  for (const item of items) {
    const scaled = item.displayScore != null;
    const value = scaled ? item.displayScore : item.rawScore;
    const max = scaled ? (item.scaleMax ?? item.maxScore) : item.maxScore;
    const time = Date.parse(item.startedAt ?? "");
    if (
      item.state !== "SCORED" ||
      item.regrading ||
      !item.examId ||
      !item.attemptId ||
      !item.examName ||
      value == null ||
      max == null ||
      !Number.isFinite(value) ||
      !Number.isFinite(max) ||
      max <= 0 ||
      !Number.isFinite(time)
    )
      continue;
    const key = JSON.stringify([item.examId, item.examVersionNo, scaled, max]);
    const group = groups.get(key) ?? { name: item.examName, version: item.examVersionNo, points: [] };
    group.points.push({ id: item.attemptId, value, max, time, attempt: item.attemptNo });
    groups.set(key, group);
  }
  for (const g of groups.values()) g.points.sort((a, b) => a.time - b.time || a.id.localeCompare(b.id));
  return [...groups].sort(
    ([, a], [, b]) =>
      b.points.length - a.points.length ||
      b.points[b.points.length - 1]!.time - a.points[a.points.length - 1]!.time,
  );
}

export function ScoreTrend({ items }: { items: readonly AttemptHistoryItem[] }) {
  const t = useTranslations("workspace.trend");
  const locale = useLocale();
  const sets = useMemo(() => scoreSeries(items), [items]);
  const [selection, setSelection] = useState("");
  const entry = sets.find(([key]) => key === selection) ?? sets[0];
  if (!entry) return null;
  const [key, group] = entry;
  const latest = group.points[group.points.length - 1]!;
  const previous = group.points[group.points.length - 2];
  const label = (n: number) => formatScoreValue(n, locale);
  const plot = group.points.map((p, i, all) => ({
    ...p,
    x: all.length === 1 ? 156 : 22 + (i * 268) / (all.length - 1),
    y: 94 - 72 * Math.max(0, Math.min(1, p.value / p.max)),
  }));
  return (
    <section
      aria-label={t("title")}
      className="grid items-center gap-4 rounded-xl bg-primary-fill p-5 text-on-primary sm:grid-cols-2 sm:p-6"
    >
      <div className="min-w-0">
        <h2 className="text-caption font-semibold">{t("title")}</h2>
        <div className="mt-2 max-w-sm">
          <Select
            aria-label={t("exam")}
            value={key}
            onValueChange={setSelection}
            options={sets.map(([value, row]) => ({
              value,
              label: t.rich("option", {
                exam: row.name,
                examContent: (chunks) => <span data-exam-content>{chunks}</span>,
                max: label(row.points[0]!.max),
                version: row.version ?? "—",
              }),
            }))}
          />
        </div>
        <p className="mt-3 text-h1 font-bold tabular-nums">
          {label(latest.value)} <span className="text-title">/ {label(latest.max)}</span>
        </p>
        <p className="text-field-label">
          {previous
            ? t(latest.value > previous.value ? "up" : latest.value < previous.value ? "down" : "equal", {
                delta: label(Math.abs(latest.value - previous.value)),
              })
            : t("first")}
        </p>
      </div>
      <figure className="min-w-0">
        <svg aria-hidden viewBox="0 0 312 110" className="mx-auto h-28 w-full">
          {[22, 58, 94].map((y) => (
            <path key={y} d={`M12 ${y}H300`} stroke="currentColor" strokeOpacity=".3" strokeDasharray="3 4" />
          ))}
          <polyline
            points={plot.map((p) => `${p.x},${p.y}`).join(" ")}
            fill="none"
            stroke="currentColor"
            strokeWidth="2.5"
          />
          {plot.map((p) => (
            <circle key={p.id} cx={p.x} cy={p.y} r="4" fill="currentColor">
              <title>{label(p.value)}</title>
            </circle>
          ))}
        </svg>
        <figcaption className="text-center text-caption">{t("scope", { count: plot.length })}</figcaption>
        <ol className="sr-only">
          {plot.map((p) => (
            <li key={p.id}>
              {t("point", { attempt: p.attempt ?? "—", score: label(p.value), max: label(p.max) })}
            </li>
          ))}
        </ol>
      </figure>
    </section>
  );
}
