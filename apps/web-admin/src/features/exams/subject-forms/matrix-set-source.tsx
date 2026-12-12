"use client";

import { Button, DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from "@thi360/ui";
import { Plus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { BlockTagPicker } from "../components/block-tag-picker";
import type { QuestionBlock } from "../types";
import type { MatrixBlockProps } from "./matrix-block-props";
import { MATRIX_FIELDS } from "./matrix-blocking";

export function MatrixSetSource({ section, reference, onChange }: MatrixBlockProps) {
  const t = useTranslations("exams.subjectForm.matrix.setSource");
  const sets = section.blocks.filter((block) => block.questionType === "QUESTION_SET");
  const tagCodes = Array.from(new Set(sets.flatMap((block) => block.tagCodes)));
  const [shown, setShown] = useState(tagCodes.length > 0);
  const visible = shown || tagCodes.length > 0;
  if (sets.length === 0) return null;

  const setIds = new Set(sets.map((block) => block.id));
  const patchSet = (patch: Partial<QuestionBlock>) =>
    onChange((current) => ({ ...current, blocks: current.blocks.map((block) => (setIds.has(block.id) ? { ...block, ...patch } : block)) }));
  const scopeLabel = t("groupName");

  return (
    <div data-form-field={MATRIX_FIELDS.setSource} className="flex flex-col gap-3 rounded-md border border-border bg-subtle/40 p-3">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex min-w-0 flex-col gap-0.5">
          <h4 className="text-label font-semibold text-text">{t("title")}</h4>
          <p className="text-caption text-text-muted">{t("hint")}</p>
        </div>
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Button type="button" variant="secondary" size="sm">
              <Plus />
              <span>{t("add")}</span>
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent aria-label={t("menuLabel")} className="w-72 max-w-[calc(100vw-2rem)]">
            <DropdownMenuItem disabled={visible} className="h-auto min-h-10 flex-col items-start gap-0 py-1.5" onSelect={() => setShown(true)}>
              <span>{t("kind.TAGS")}</span>
              <span className="text-caption font-normal text-text-muted">{visible ? t("added") : t("kindHint.TAGS")}</span>
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
      {!visible && <p className="text-body text-text-muted">{t("empty")}</p>}
      {visible && (
        <div className="flex flex-col gap-2" data-condition="TAGS">
          <h5 className="text-label font-semibold text-text">{t("kind.TAGS")}</h5>
          <BlockTagPicker value={tagCodes} onChange={(nextTags) => patchSet({ tagCodes: nextTags })} options={reference.tags} scopeName={scopeLabel} />
          <Button
            type="button"
            variant="link"
            size="sm"
            className="self-start"
            aria-label={t("removeAria", { kind: t("kind.TAGS") })}
            onClick={() => {
              setShown(false);
              patchSet({ tagCodes: [] });
            }}
          >
            {t("remove")}
          </Button>
        </div>
      )}
    </div>
  );
}
