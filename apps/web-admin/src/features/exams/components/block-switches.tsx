"use client";

import { Switch } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useId } from "react";
import { isSetBlock } from "../matrix";
import type { QuestionBlock } from "../types";
import { blockFieldAnchor } from "./block-form-fields";

export interface BlockSwitchesProps {
  block: QuestionBlock;
  onChange: (patch: Partial<QuestionBlock>) => void;
}

export function BlockSwitches({ block, onChange }: BlockSwitchesProps) {
  const t = useTranslations("exams.structure.blockForm.switches");
  const shuffleId = useId();
  const omittedId = useId();
  const shuffleEditable = block.shuffleEditable === true;
  const shuffling = block.shuffleUnits !== false;

  return (
    <>
      {shuffleEditable ? (
        <div className="flex items-start justify-between gap-4 rounded-md border border-border p-4">
          <div className="flex min-w-0 flex-col gap-0.5">
            <span id={`${shuffleId}-label`} className="text-label font-semibold text-text">
              {t("shuffle.label")}
            </span>
            <span id={`${shuffleId}-description`} className="text-caption text-text-muted">
              {t("shuffle.description")}
            </span>
          </div>
          <Switch
            checked={shuffling}
            onCheckedChange={(shuffleUnits) => onChange({ shuffleUnits })}
            aria-labelledby={`${shuffleId}-label`}
            aria-describedby={`${shuffleId}-description`}
            data-field={blockFieldAnchor(block.id, "shuffle")}
          />
        </div>
      ) : (
        shuffling && <p className="text-caption text-text-muted">{t(isSetBlock(block) ? "alwaysShuffleSet" : "alwaysShuffle")}</p>
      )}
      {block.questionType === "ESSAY" && (
        <div className="flex items-start justify-between gap-4 rounded-md border border-border p-4">
          <div className="flex min-w-0 flex-col gap-0.5">
            <span id={`${omittedId}-label`} className="text-label font-semibold text-text">
              {t("omitted.label")}
            </span>
            <span id={`${omittedId}-description`} className="text-caption text-text-muted">
              {t("omitted.description")}
            </span>
          </div>
          <Switch
            checked={block.omitted === true}
            onCheckedChange={(omitted) => onChange({ omitted })}
            aria-labelledby={`${omittedId}-label`}
            aria-describedby={`${omittedId}-description`}
            data-field={blockFieldAnchor(block.id, "omitted")}
          />
        </div>
      )}
    </>
  );
}
