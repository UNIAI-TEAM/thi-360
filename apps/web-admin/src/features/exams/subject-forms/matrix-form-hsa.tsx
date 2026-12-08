"use client";

import { useTranslations } from "next-intl";
import { useMemo } from "react";
import { indexKnowledge } from "@/features/content/knowledge-tree";
import type { ContentReference } from "@/features/content/types";
import { KnowledgeScopeField } from "../components/knowledge-scope-field";
import { useMapidRuleText } from "../components/mapid-rules-table";
import { MapidLegacyNotice, MapidSection } from "../components/mapid-section";
import { TopicQuotaTable } from "../components/topic-quota-table";
import { allocatedRuleQuestions } from "../mapid-rule-form-conflicts";
import { groupEffectiveRules, mapidViewMode, subjectMapidUnits } from "../mapid-rules";
import type { ExamSection, KnowledgeScope, QuestionBlock } from "../types";
import type { MatrixBlockProps, MatrixKindSlotOptions } from "./matrix-block-props";
import { structureOf } from "./matrix-form-model";

function isHsaStrandSubject(subjectCode: string): boolean {
  return subjectCode === "SU" || subjectCode === "DIA";
}

export function hsaMatrixSlotOptions(section: ExamSection): MatrixKindSlotOptions {
  return isHsaStrandSubject(section.subjectCode)
    ? { placement: "after-structure", structureVariant: "compact" }
    : { placement: "after-structure", structureVariant: "default" };
}

export function HsaRoleScopeFooter({ section, block, reference }: { section: ExamSection; block: QuestionBlock; reference: ContentReference }) {
  const tHsa = useTranslations("exams.subjectForm.matrix.hsa");
  const tGroups = useTranslations("exams.structure.subject.groups");
  const ruleText = useMapidRuleText(reference);
  if (mapidViewMode(section) !== "MATRIX") return null;
  const effective = groupEffectiveRules(section, block.id);
  return (
    <div className="flex flex-col gap-0.5 pt-1 text-caption text-text-muted">
      <span className="font-medium text-text-secondary">{tHsa("roleScopeLabel")}</span>
      {effective.length === 0 ? (
        <span data-testid={`mapid-group-scope-${block.id}`}>{tGroups("scopeNone")}</span>
      ) : (
        <ul data-testid={`mapid-group-scope-${block.id}`} className="flex flex-col gap-0.5 text-text">
          {effective.map((item) => (
            <li key={item.rule.id}>{ruleText.short(section, item)}</li>
          ))}
        </ul>
      )}
    </div>
  );
}

export function MatrixFormHsa({ section, entry, subjectName, total, axes, labels, reference, onChange, topicError = null }: MatrixBlockProps) {
  const tHsa = useTranslations("exams.subjectForm.matrix.hsa");
  const tScope = useTranslations("exams.subjectForm.matrix.scope");
  const mode = mapidViewMode(section);
  const strand = isHsaStrandSubject(section.subjectCode);
  const knowledgeIndex = useMemo(() => indexKnowledge(reference.knowledgeTree), [reference.knowledgeTree]);
  const subjectTotal = subjectMapidUnits(section, total ?? structureOf(section).total);
  const allocated = allocatedRuleQuestions(section, section.mapidRules ?? [], knowledgeIndex);
  const over = subjectTotal !== null ? allocated - subjectTotal : 0;

  const mapidContent =
    mode !== null ? (
      <MapidSection section={section} subjectName={subjectName} reference={reference} onChange={onChange}>
        {strand && mode === "MATRIX" && (
          <div data-testid="hsa-mapid-allocation" className="flex flex-col gap-1 text-caption">
            <p className="font-medium text-text">
              {subjectTotal !== null && (subjectTotal > 0 || total !== null)
                ? tHsa("allocationCount", { allocated, total: subjectTotal, free: Math.max(0, subjectTotal - allocated) })
                : tHsa("allocationUnknown", { allocated })}
            </p>
            {subjectTotal !== null && (subjectTotal > 0 || total !== null) && over > 0 && (
              <p role="alert" className="text-danger">
                {tHsa("allocationOver", { over })}
              </p>
            )}
            <p className="text-text-muted">{tHsa("orderNote")}</p>
          </div>
        )}
      </MapidSection>
    ) : (
      <div className="flex flex-col gap-4">
        <MapidLegacyNotice section={section} onChange={onChange} />
        <div className="flex flex-col gap-0.5">
          <h3 className="text-title font-semibold text-text">{tScope("title")}</h3>
          <p className="text-caption text-text-muted">{tScope("hint")}</p>
        </div>
        <KnowledgeScopeField
          value={section.knowledgeScope}
          onChange={(knowledgeScope) => onChange((current) => ({ ...current, knowledgeScope }))}
          reference={reference}
          subjectCode={section.subjectCode}
          name={subjectName}
          everyChild={{
            checked: section.knowledgeScope?.everyChildInScope ?? false,
            onChange: (checked) =>
              onChange((current) => {
                const scope: KnowledgeScope = { ...(current.knowledgeScope ?? { nodeIds: [] }) };
                delete scope.everyChildInScope;
                return { ...current, knowledgeScope: checked ? { ...scope, everyChildInScope: true } : scope };
              }),
          }}
        />
        <TopicQuotaTable
          id={section.id}
          quotas={section.topicQuotas ?? []}
          onChange={(topicQuotas) => onChange((current) => ({ ...current, topicQuotas }))}
          total={total ?? 0}
          levelName={subjectName}
          subjectCode={section.subjectCode}
          reference={reference}
          axes={axes}
          labels={labels}
          serverError={topicError}
          hideGrade={entry.hideGrade}
        />
      </div>
    );

  return strand ? (
    <section
      aria-label={tHsa("strandTitle", { subject: subjectName })}
      data-testid="hsa-strand-section"
      className="flex flex-col gap-4"
    >
      <h3 className="text-title font-semibold text-text">{tHsa("strandTitle", { subject: subjectName })}</h3>
      {mapidContent}
    </section>
  ) : (
    mapidContent
  );
}
