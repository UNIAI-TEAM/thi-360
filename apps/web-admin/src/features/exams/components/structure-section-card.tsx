"use client";

import { cn } from "@thi360/ui";
import type { ComponentPropsWithoutRef, ReactNode, Ref } from "react";

export function StepNumberBadge({ step, className }: { step: number | string; className?: string }) {
  return (
    <span
      aria-hidden="true"
      className={cn(
        "inline-flex size-6 shrink-0 items-center justify-center rounded-full bg-primary-subtle text-caption font-semibold text-primary tabular-nums",
        className,
      )}
    >
      {step}
    </span>
  );
}

interface StructureSectionCardProps extends Omit<ComponentPropsWithoutRef<"section">, "title"> {
  step: number | string;
  title: ReactNode;
  ariaLabel?: string;
  headingId?: string;
  headingLevel?: 3 | 4;
  hint?: ReactNode;
  actions?: ReactNode;
  sectionRef?: Ref<HTMLElement>;
}

/**
 * Khung thẻ chuẩn cho các khối cùng cấp ở bước 2 Cấu trúc đề (UNI-3109):
 * tiêu đề nằm trong dải đầu của thẻ và đánh số theo thứ tự hiển thị.
 */
export function StructureSectionCard({
  step,
  title,
  ariaLabel,
  headingId,
  headingLevel = 3,
  hint,
  actions,
  sectionRef,
  className,
  children,
  ...rest
}: StructureSectionCardProps) {
  const Heading = headingLevel === 3 ? "h3" : "h4";
  return (
    <section
      ref={sectionRef}
      aria-label={ariaLabel}
      aria-labelledby={!ariaLabel && headingId ? headingId : undefined}
      className={cn("flex flex-col overflow-hidden rounded-lg border border-border bg-surface", className)}
      {...rest}
    >
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-border bg-subtle/40 px-4 py-3">
        <div className="flex min-w-0 flex-col gap-0.5">
          <div className="flex items-center gap-2">
            <StepNumberBadge step={step} />
            <Heading
              id={headingId}
              className={headingLevel === 3 ? "text-title font-semibold text-text" : "text-label font-semibold text-text"}
            >
              {title}
            </Heading>
          </div>
          {hint && <p className="text-caption text-text-muted">{hint}</p>}
        </div>
        {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
      </div>
      {children}
    </section>
  );
}
