"use client";

import { Button } from "@thi360/ui";
import { ChevronUp, Sparkles } from "lucide-react";
import { useTranslations } from "next-intl";
import { AiBlock, type AiBlockState, buildAiFeedbackHref } from "@/features/ai";
import { ExplanationContent } from "@/features/ai/explanation-content";

export interface ReviewAiSlotProps {
  itemId: string;
  state: AiBlockState | undefined;
  open: boolean;
  onToggle: () => void;
  onCollapse: () => void;
  onRequest: () => void;
  onOpenOutput: (outputId: string) => void;
}

export function ReviewAiSlot({
  itemId,
  state,
  open,
  onToggle,
  onCollapse,
  onRequest,
  onOpenOutput,
}: ReviewAiSlotProps) {
  const t = useTranslations("ai.explanation");

  if (
    !state ||
    state.kind === "Hidden" ||
    state.kind === "NoBenefit" ||
    state.kind === "MediaUnsupported"
  ) {
    return null;
  }

  if (state.kind === "Paused" || state.kind === "NotEnoughData") {
    return (
      <AiBlock
        state={state}
        title={t("title")}
        open
        renderContent={(output) => <ExplanationContent content={output.content} />}
      />
    );
  }

  const panelId = `ai-explanation-panel-${itemId}`;

  return (
    <div className="flex min-w-0 flex-col items-start gap-3">
      <Button
        type="button"
        variant="soft"
        size="sm"
        aria-expanded={open}
        aria-controls={panelId}
        onClick={onToggle}
      >
        <Sparkles aria-hidden />
        {t("button")}
      </Button>

      {open && (
        <div id={panelId} className="w-full min-w-0">
          <AiBlock
            state={state}
            title={t("title")}
            open
            onCreate={onRequest}
            onRetry={onRequest}
            onOpen={onOpenOutput}
            renderContent={(output) => <ExplanationContent content={output.content} />}
            reportHref={(outputId) => buildAiFeedbackHref(outputId)}
            headerAction={
              <Button type="button" variant="secondary" size="sm" onClick={onCollapse}>
                <ChevronUp aria-hidden />
                {t("collapse")}
              </Button>
            }
          />
        </div>
      )}
    </div>
  );
}
