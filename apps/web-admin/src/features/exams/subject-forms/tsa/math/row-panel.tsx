"use client";

import { Button, Input, Label } from "@thi360/ui";
import { useFormatter, useTranslations } from "next-intl";
import { useId, useMemo, useState } from "react";
import { KnowledgePickerDialog } from "@/features/content/components/knowledge-picker-dialog";
import type { KnowledgeNode } from "@/features/content/types";
import { configuredCount } from "../../../row-counts";
import type { ExamSection, MapidRule } from "../../../types";
import type { KindRowPanelProps } from "../../kind-panel-types";
import { parseTenthPercent } from "../../percent";
import { MatrixUnitEditor } from "../matrix-unit/matrix-unit-editor";
import { isConvertibleRow, layoutOf, rowUnitOf } from "./layout";
import { ROW_PERCENT_FIELD, rowFormMixedRule, rowZeroRule } from "./rules";

const PERCENT_RAW_CODE = "PERCENT_INPUT";

/** Nút cấp môn của cây kiến thức thuộc `subjectCode`: cây chọn nút thay chỉ có nút của môn (TSA AC 29). */
function subjectRoots(nodes: readonly KnowledgeNode[], subjectCode: string): string[] {
  const found: string[] = [];
  const walk = (items: readonly KnowledgeNode[]) => {
    for (const node of items) {
      if (node.level === "SUBJECT" && node.subjectCode === subjectCode) found.push(node.id);
      else walk(node.children ?? []);
    }
  };
  walk(nodes);
  return found;
}

/** Chọn nút thay cho một mã chưa giải: bỏ mã khỏi quy tắc, thêm nút đã chọn (R-6). */
export function replaceCode(section: ExamSection, ruleId: string, code: string, nodeIds: readonly string[]): ExamSection {
  return {
    ...section,
    mapidRules: (section.mapidRules ?? []).map((rule) =>
      rule.id === ruleId
        ? { ...rule, nodeIds: [...rule.nodeIds, ...nodeIds.filter((id) => !rule.nodeIds.includes(id))], unresolved: (rule.unresolved ?? []).filter((item) => item.code !== code) }
        : rule,
    ),
  };
}

/** Xóa một mã chưa giải khỏi quy tắc của dòng; mã cuối cùng thì bỏ cả quy tắc, dòng chỉ còn chịu quy tắc môn (R-6). */
export function removeCode(section: ExamSection, ruleId: string, code: string): ExamSection {
  const rules = (section.mapidRules ?? []).flatMap((rule): MapidRule[] => {
    if (rule.id !== ruleId) return [rule];
    const unresolved = (rule.unresolved ?? []).filter((item) => item.code !== code);
    return unresolved.length === 0 && rule.nodeIds.length === 0 ? [] : [{ ...rule, unresolved }];
  });
  return { ...section, mapidRules: rules };
}

/** Phần riêng của màn sửa dòng Toán: ô tỷ lệ của dòng, đơn vị ma trận dòng, mã MAPID chờ mapping. */
export function MathRowPanel(props: KindRowPanelProps) {
  const { section, block, reference, onChange } = props;
  const custom = layoutOf(section) === "CUSTOM";
  const single = isConvertibleRow(block);
  const percentRow = custom && single && rowUnitOf(section) === "PERCENT";
  const pendingRules = (section.mapidRules ?? []).filter((rule) => rule.groupId === block.id && (rule.unresolved?.length ?? 0) > 0);
  return (
    <div className="flex min-w-0 flex-col gap-4" data-math-row-panel>
      {percentRow && <RowPercentField {...props} />}
      {custom && <MatrixUnitEditor {...props} target={{ kind: "ROW", blockId: block.id }} />}
      {pendingRules.length > 0 && <PendingMapping section={section} rules={pendingRules} reference={reference} onChange={onChange} />}
    </div>
  );
}

function RowPercentField({ section, block, counts, count, rawInputs, onBlockChange }: KindRowPanelProps) {
  const t = useTranslations("exams.tsa.math.rowPercent");
  const format = useFormatter();
  const inputId = useId();
  const errorId = `${inputId}-error`;
  const shown = (value: number | null | undefined) => (value === null || value === undefined ? "" : format.number(value, { maximumFractionDigits: 1, useGrouping: false }));
  const raw = rawInputs.get(section.id, block.id, ROW_PERCENT_FIELD);
  const [text, setText] = useState(() => raw?.text ?? shown(block.questionPercent));
  const [last, setLast] = useState(block.questionPercent);
  if (block.questionPercent !== last) {
    setLast(block.questionPercent);
    const parsed = parseTenthPercent(text);
    if (!parsed.ok || parsed.value !== block.questionPercent) setText(shown(block.questionPercent));
  }
  const parsed = parseTenthPercent(text);
  const ruleIssues = [...rowFormMixedRule(section, { kindCode: "TSA", form: "ROWS" }), ...rowZeroRule(section, { kindCode: "TSA", form: "ROWS" })].filter((issue) => issue.blockId === block.id);
  const resolved = counts.of(block.id);
  const error =
    !parsed.ok && text.trim() !== ""
      ? t(`problem.${parsed.reason}`)
      : ruleIssues[0]?.code === "ROW_FORM_MIXED"
        ? t("mixed")
        : text.trim() === ""
          ? t("problem.empty")
          : ruleIssues[0]?.code === "ROW_COUNT_NOT_POSITIVE"
            ? t("zero", { count: count ?? 0 })
            : null;

  return (
    <div className="flex flex-col gap-1.5" data-form-field={ROW_PERCENT_FIELD}>
      <Label htmlFor={inputId}>{t("label")}</Label>
      <div className="flex flex-wrap items-center gap-2">
        <span className="flex items-center gap-1">
          <Input
            id={inputId}
            type="text"
            inputMode="decimal"
            autoComplete="off"
            className="h-9 w-24 text-right tabular-nums"
            value={text}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? errorId : undefined}
            onChange={(event) => {
              const next = event.target.value;
              setText(next);
              const value = parseTenthPercent(next);
              if (value.ok) {
                rawInputs.clear(section.id, block.id, ROW_PERCENT_FIELD);
                if (value.value !== block.questionPercent || configuredCount(block) !== null) onBlockChange({ questionPercent: value.value, questionCount: null });
              } else {
                rawInputs.set({ sectionId: section.id, blockId: block.id, field: ROW_PERCENT_FIELD, text: next, code: `${PERCENT_RAW_CODE}:${value.reason}` });
              }
            }}
          />
          <span aria-hidden className="text-text-muted">%</span>
        </span>
        <span className="text-caption text-text-secondary tabular-nums" data-testid="row-percent-converted">
          {resolved === null ? t("convertedUnknown") : t("converted", { count: resolved, target: count ?? 0 })}
        </span>
      </div>
      {error && (
        <p id={errorId} role="alert" className="text-caption text-danger">
          {error}
        </p>
      )}
    </div>
  );
}

function PendingMapping({ section, rules, reference, onChange }: { section: ExamSection; rules: MapidRule[]; reference: KindRowPanelProps["reference"]; onChange: KindRowPanelProps["onChange"] }) {
  const t = useTranslations("exams.tsa.math.pending");
  const titleId = useId();
  const [picking, setPicking] = useState<{ ruleId: string; code: string } | null>(null);
  const within = useMemo(() => {
    const roots = subjectRoots(reference.knowledgeTree ?? [], section.subjectCode);
    return roots.length > 0 ? roots : null;
  }, [reference, section.subjectCode]);
  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2 rounded-md border border-warning/40 bg-warning-bg p-3" data-testid="row-pending-codes">
      <h4 id={titleId} className="text-label font-semibold text-text">
        {t("title")}
      </h4>
      <p className="text-caption text-text-secondary">{t("hint")}</p>
      <ul className="flex flex-col gap-2">
        {rules.flatMap((rule) =>
          (rule.unresolved ?? []).map((item) => (
            <li key={`${rule.id}:${item.code}`} className="flex flex-wrap items-center justify-between gap-2" data-pending-code={item.code}>
              <span className="text-body text-text">
                <span className="font-semibold">{item.code}</span>
                {item.name ? <span className="text-text-secondary"> · {item.name}</span> : null}
              </span>
              <span className="flex flex-wrap gap-2">
                <Button type="button" size="sm" variant="secondary" aria-label={t("replaceAria", { code: item.code })} onClick={() => setPicking({ ruleId: rule.id, code: item.code })}>
                  {t("replace")}
                </Button>
                <Button type="button" size="sm" variant="link" aria-label={t("removeAria", { code: item.code })} onClick={() => onChange((current) => removeCode(current, rule.id, item.code))}>
                  {t("remove")}
                </Button>
              </span>
            </li>
          )),
        )}
      </ul>
      <KnowledgePickerDialog
        open={picking !== null}
        onOpenChange={(open) => {
          if (!open) setPicking(null);
        }}
        value={[]}
        selectableLevels={["CHAPTER", "LESSON", "KNOWLEDGE"]}
        withPrimary={false}
        defaultSubjectCode={section.subjectCode}
        withinNodeIds={within}
        description={picking ? t("pickerDescription", { code: picking.code }) : undefined}
        onApply={(refs) => {
          const target = picking;
          setPicking(null);
          if (target && refs.length > 0) onChange((current) => replaceCode(current, target.ruleId, target.code, refs.map((ref) => ref.nodeId)));
        }}
      />
    </section>
  );
}
