"use client";

import { useTranslations } from "next-intl";
import type { ContentReference } from "@/features/content/types";
import { KnowledgeScopeField } from "../components/knowledge-scope-field";
import { useMapidRuleText } from "../components/mapid-rules-table";
import { MapidLegacyNotice, MapidSection } from "../components/mapid-section";
import { StructureSectionCard } from "../components/structure-section-card";
import { TopicQuotaTable } from "../components/topic-quota-table";
import { groupEffectiveRules, mapidViewMode } from "../mapid-rules";
import type { ExamSection, KnowledgeScope, QuestionBlock } from "../types";
import type { MatrixBlockProps } from "./matrix-block-props";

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

export function MatrixFormHsa({ section, entry, subjectName, total, axes, labels, reference, onChange, topicError = null, step = 2 }: MatrixBlockProps) {
  const tScope = useTranslations("exams.subjectForm.matrix.scope");
  const mode = mapidViewMode(section);

  if (mode !== null) {
    return <MapidSection step={step} section={section} subjectName={subjectName} reference={reference} onChange={onChange} />;
  }

  return (
    <StructureSectionCard step={step} title={tScope("title")} ariaLabel={tScope("title")} hint={tScope("hint")}>
      <div className="flex flex-col gap-4 p-4">
        <MapidLegacyNotice section={section} onChange={onChange} />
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
    </StructureSectionCard>
  );
}
