"use client";

import { ConfirmDialog, StatusChip } from "@thi360/ui";
import { useFormatter, useTranslations } from "next-intl";
import { type ReactNode, useId, useState } from "react";
import type { QuestionType } from "@/features/content/types";
import { ChoiceCardGroup } from "../../../components/create-exam-fields";
import { useMapidRuleText } from "../../../components/mapid-rules-table";
import type { LayoutMode, MapidRule } from "../../../types";
import type { KindPanelProps } from "../../kind-panel-types";
import { type LayoutPlan, layoutOf, planCustomLayout, planPositionLayout, positionTotals, type RowUnit, rowUnitOf, switchRowUnit, type Tally } from "./layout";
import { fetchPositionSource } from "./position-source";

const newId = () => globalThis.crypto.randomUUID();

type SourceState = { status: "idle" } | { status: "loading" } | { status: "error" } | { status: "missing" };

/**
 * Đầu môn Toán TSA (R-3): lựa chọn cách thiết lập với hộp xác nhận hai chiều, bảng tổng chỉ đọc của cách theo vị trí,
 * công tắc đơn vị số câu của dòng và dòng trạng thái tỷ lệ dòng của cách tùy chỉnh.
 */
export function MathSectionHeader({ section, axes, labels, counts, reference, onChange }: KindPanelProps) {
  const t = useTranslations("exams.tsa.math");
  const tContent = useTranslations("content");
  const tRows = useTranslations("exams.tsa.rows");
  const format = useFormatter();
  const ids = useId();
  const ruleText = useMapidRuleText(reference);
  const layout = layoutOf(section);
  const [plan, setPlan] = useState<LayoutPlan | null>(null);
  const [source, setSource] = useState<SourceState>({ status: "idle" });
  const [pendingUnit, setPendingUnit] = useState<RowUnit | null>(null);
  const typeLabel = (type: string) => (type === "MATCHING" ? tRows("matchingLabel") : tContent(`questionType.${type}`));
  const percentText = (value: number) => format.number(value, { maximumFractionDigits: 1 });

  const chooseLayout = async (next: LayoutMode) => {
    if (next === layout) return;
    if (next === "CUSTOM") {
      setPlan(planCustomLayout(section, { rowName: (type: QuestionType) => typeLabel(type), newId, axes }));
      return;
    }
    setSource({ status: "loading" });
    try {
      const found = await fetchPositionSource(null);
      if (!found) {
        setSource({ status: "missing" });
        return;
      }
      setSource({ status: "idle" });
      setPlan(planPositionLayout(section, found, newId));
    } catch {
      setSource({ status: "error" });
    }
  };

  const ruleLine = (rule: MapidRule) => {
    const codes = (rule.unresolved ?? []).map((item) => item.code);
    const text = ruleText.sentence(section, rule);
    return codes.length > 0 ? t("switch.ruleWithCodes", { rule: text, codes: codes.join(", ") }) : text;
  };

  const rowUnit = rowUnitOf(section);
  const percentTotal = counts.percentTotal;
  const totals = layout === "POSITION" ? positionTotals(section.blocks, axes) : null;

  return (
    <div className="flex min-w-0 flex-col gap-3" data-math-header>
      <ChoiceCardGroup
        variant="pill"
        legend={t("layout.legend")}
        name={`${ids}-layout`}
        value={layout}
        disabled={source.status === "loading"}
        onChange={(next: LayoutMode) => void chooseLayout(next)}
        options={[
          { value: "POSITION", label: t("layout.POSITION") },
          { value: "CUSTOM", label: t("layout.CUSTOM") },
        ]}
      />
      {source.status === "loading" && (
        <p role="status" className="text-caption text-text-muted">
          {t("switch.loading")}
        </p>
      )}
      {(source.status === "error" || source.status === "missing") && (
        <p role="alert" className="text-caption text-danger">
          {t(source.status === "error" ? "switch.loadError" : "switch.missing")}
        </p>
      )}

      {totals ? (
        <PositionTotals
          title={t("totals.title")}
          rows={[
            { key: "types", label: t("totals.types"), items: totals.types, name: typeLabel },
            { key: "grades", label: t("totals.grades"), items: totals.grades, name: labels.grade },
            { key: "difficulties", label: t("totals.difficulties"), items: totals.difficulties, name: labels.difficulty },
          ]}
        />
      ) : (
        <div className="flex flex-wrap items-end justify-between gap-3">
          <ChoiceCardGroup
            variant="pill"
            legend={t("rowUnit.legend")}
            name={`${ids}-row-unit`}
            value={rowUnit}
            onChange={(next: RowUnit) => {
              if (next !== rowUnit) setPendingUnit(next);
            }}
            options={[
              { value: "COUNT", label: t("rowUnit.COUNT") },
              { value: "PERCENT", label: t("rowUnit.PERCENT") },
            ]}
          />
          {rowUnit === "PERCENT" && percentTotal !== null && (
            <p role="status" className="flex flex-wrap items-center gap-2 text-body" data-testid="row-percent-status">
              <span className="text-text-secondary tabular-nums">{t("rowPercent.total", { total: percentText(percentTotal) })}</span>
              {percentTotal !== 100 && (
                <StatusChip tone="danger">
                  {t(percentTotal < 100 ? "rowPercent.under" : "rowPercent.over", { gap: percentText(Math.abs(Math.round((100 - percentTotal) * 10) / 10)) })}
                </StatusChip>
              )}
            </p>
          )}
        </div>
      )}

      <ConfirmDialog
        open={plan !== null}
        onOpenChange={(open) => {
          if (!open) setPlan(null);
        }}
        tone="primary"
        title={t(plan?.kind === "TO_POSITION" ? "switch.toPositionTitle" : "switch.toCustomTitle")}
        description={
          plan ? (
            <SwitchSummary
              lead={
                plan.kind === "TO_CUSTOM"
                  ? t("switch.toCustomLead", { positions: section.blocks.length, rows: plan.rows.length })
                  : t("switch.toPositionLead", { rows: plan.replacedRows.length, positions: plan.section.blocks.length })
              }
              rulesTitle={plan.droppedRules.length > 0 ? t("switch.droppedRules", { count: plan.droppedRules.length }) : t("switch.noDroppedRules")}
              rules={plan.droppedRules.map((rule) => ({ id: rule.id, text: ruleLine(rule) }))}
              rows={plan.kind === "TO_POSITION" && plan.replacedRows.length > 0 ? plan.replacedRows.map((row) => row.name) : []}
              rowsTitle={t("switch.replacedRows")}
            />
          ) : (
            ""
          )
        }
        confirmLabel={t("switch.confirm")}
        cancelLabel={t("switch.cancel")}
        onConfirm={() => {
          if (plan) onChange(() => plan.section);
          setPlan(null);
        }}
      />
      <ConfirmDialog
        open={pendingUnit !== null}
        onOpenChange={(open) => {
          if (!open) setPendingUnit(null);
        }}
        tone="primary"
        title={t("rowUnit.confirmTitle", { unit: pendingUnit ? t(`rowUnit.${pendingUnit}`) : "" })}
        description={t("rowUnit.confirmDescription")}
        confirmLabel={t("rowUnit.confirm")}
        cancelLabel={t("switch.cancel")}
        onConfirm={() => {
          const unit = pendingUnit;
          setPendingUnit(null);
          if (unit) onChange((current) => switchRowUnit(current, unit));
        }}
      />
    </div>
  );
}

function SwitchSummary({ lead, rulesTitle, rules, rows, rowsTitle }: { lead: string; rulesTitle: string; rules: Array<{ id: string; text: string }>; rows: string[]; rowsTitle: string }) {
  return (
    <span className="flex flex-col gap-2" data-testid="layout-switch-summary">
      <span>{lead}</span>
      {rows.length > 0 && (
        <>
          <span className="font-medium text-text">{rowsTitle}</span>
          <span className="block max-h-32 overflow-y-auto text-caption" data-testid="layout-switch-rows">
            {rows.join(" · ")}
          </span>
        </>
      )}
      <span className="font-medium text-text">{rulesTitle}</span>
      {rules.length > 0 && (
        // Mô tả của hộp thoại là thẻ <p>: danh sách dựng bằng <span> mang vai trò list để đúng cấu trúc HTML.
        <span role="list" className="flex max-h-40 flex-col gap-1 overflow-y-auto text-caption" data-testid="layout-switch-rules">
          {rules.map((rule) => (
            <span role="listitem" key={rule.id} className="block">
              {rule.text}
            </span>
          ))}
        </span>
      )}
    </span>
  );
}

function PositionTotals({ title, rows }: { title: string; rows: Array<{ key: string; label: string; items: Tally[]; name: (code: string) => string }> }) {
  return (
    <section className="flex min-w-0 flex-col gap-2 rounded-md border border-border p-3" aria-label={title} data-testid="math-position-totals">
      <h4 className="text-label font-semibold text-text">{title}</h4>
      <dl className="flex flex-col gap-1.5">
        {rows.map((row): ReactNode => (
          <div key={row.key} className="flex flex-wrap items-baseline gap-x-3 gap-y-1" data-totals={row.key}>
            <dt className="min-w-20 text-caption text-text-muted">{row.label}</dt>
            <dd className="flex flex-wrap gap-x-3 gap-y-1 text-body">
              {row.items.map((item) => (
                <span key={item.code} className="whitespace-nowrap" data-total-code={item.code}>
                  <span className="text-text-secondary">{row.name(item.code)}</span> <span className="font-semibold tabular-nums text-text">{item.count}</span>
                </span>
              ))}
            </dd>
          </div>
        ))}
      </dl>
    </section>
  );
}
